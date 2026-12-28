package io.quarkusdroneshop.inventory.infrastructure;

import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.runtime.StartupEvent;
import io.quarkusdroneshop.inventory.domain.PartStock;
import io.quarkusdroneshop.inventory.domain.ProcessedEvent;
import io.smallrye.reactive.messaging.kafka.Record;
import org.apache.avro.Schema;
import org.apache.avro.generic.GenericData;
import org.apache.avro.generic.GenericRecord;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * パーツ在庫の更新と公開。
 * 公開する内容が古い順に入れ替わらないように、更新と送信は1つずつ行う (レプリカは1つの前提)。
 */
@ApplicationScoped
public class PartsStockService {

    private static final Logger LOGGER = LoggerFactory.getLogger(PartsStockService.class);
    private static final int INITIAL_QUANTITY = 999;
    private static final Duration SEND_TIMEOUT = Duration.ofSeconds(30);
    /** 起動時に公開できなかった部品を、公開し直す間隔と回数 (レジストリや Kafka が、まだ起きていないとき用)。10 秒 × 60 回 = 約 10 分 */
    static final long RETRY_SECONDS = 10;
    static final int RETRY_MAX = 60;

    private final Schema schema = schema("dataproduct-parts-stock");
    /** 公開に失敗して、まだ公開できていない部品 */
    private final Set<String> unpublished = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean retryScheduled = new AtomicBoolean();
    private final AtomicInteger retries = new AtomicInteger();
    private volatile ScheduledExecutorService retryer;

    @Inject
    @Channel("parts-stock")
    Emitter<Record<String, GenericRecord>> emitter;

    void onStart(@Observes StartupEvent event) {
        List<PartStock> all = QuarkusTransaction.requiringNew().call(() -> {
            for (String partId : initialParts()) {
                if (PartStock.findById(partId) == null) {
                    new PartStock(partId, INITIAL_QUANTITY).persist();
                }
            }
            return PartStock.<PartStock>listAll();
        });
        // 起動は Kafka を待たない。送れなくても、あとで公開し直す (下の retryPublish)
        all.forEach(stock -> emitter.send(toRecord(stock)).whenComplete((ok, error) -> {
            if (error != null) {
                LOGGER.warn("パーツ在庫を公開できません。あとで公開し直します: {}", stock.partId, error);
                unpublished.add(stock.partId);
                scheduleRetry();
            }
        }));
    }

    /** 公開できなかった部品を、間隔をあけて公開し直す。ロックは取らない (送信の完了の通知から呼ばれるため) */
    private void scheduleRetry() {
        if (!retryScheduled.compareAndSet(false, true)) {
            return;
        }
        if (retryer == null) {
            synchronized (retryScheduled) {
                if (retryer == null) {
                    retryer = Executors.newSingleThreadScheduledExecutor(r -> {
                        Thread t = new Thread(r, "parts-stock-retry");
                        t.setDaemon(true);
                        return t;
                    });
                }
            }
        }
        retryer.schedule(this::retryPublish, RETRY_SECONDS, TimeUnit.SECONDS);
    }

    /** いまの在庫を読み直して公開する (失敗した時点の値ではなく、最新の値を送る)。更新と同じく、1 つずつ行う */
    synchronized void retryPublish() {
        retryScheduled.set(false);
        for (String partId : List.copyOf(unpublished)) {
            PartStock stock = QuarkusTransaction.requiringNew().call(() -> PartStock.<PartStock>findById(partId));
            if (stock == null) {
                unpublished.remove(partId);
                continue;
            }
            try {
                publish(List.of(stock));
            } catch (IllegalStateException e) {
                LOGGER.warn("パーツ在庫を公開し直せません: {}", partId, e);
            }
        }
        if (unpublished.isEmpty()) {
            LOGGER.info("パーツ在庫を、すべて公開しました");
            retries.set(0);
        } else if (retries.incrementAndGet() < RETRY_MAX) {
            scheduleRetry();
        } else {
            LOGGER.error("パーツ在庫を公開できないまま、公開し直しをやめます ({} 件)。次の更新か、再起動で公開されます", unpublished.size());
        }
    }

    /** 公開できていない部品の一覧 (試験用) */
    Set<String> unpublishedParts() {
        return Set.copyOf(unpublished);
    }

    /** 公開できていない部品として覚える (試験用) */
    void markUnpublished(String partId) {
        unpublished.add(partId);
    }

    @PreDestroy
    void stopRetry() {
        if (retryer != null) {
            retryer.shutdownNow();
        }
    }

    public List<PartStock> list() {
        return PartStock.list("order by partId");
    }

    /** 在庫数を置き換える。知らない部品は、ここで登録する。 */
    public synchronized PartStock restock(String partId, int quantity, Integer restockSeconds) {
        PartStock stock = QuarkusTransaction.requiringNew().call(() -> {
            PartStock found = PartStock.findById(partId);
            if (found == null) {
                found = new PartStock(partId, quantity);
                found.persist();
            } else {
                found.restock(quantity);
            }
            if (restockSeconds != null) {
                found.restockSeconds = restockSeconds;
            }
            return found;
        });
        publish(List.of(stock));
        return stock;
    }

    /** 同じ eventId の指示は在庫を減らさず、今の在庫を公開し直す。 */
    public synchronized void consume(String eventId, String workOrderId, List<String> partIds) {
        List<PartStock> changed = QuarkusTransaction.requiringNew().call(() -> {
            boolean first = ProcessedEvent.findById(eventId) == null;
            if (first) {
                new ProcessedEvent(eventId).persist();
            }
            List<PartStock> stocks = new ArrayList<>();
            // 同じ部品が個数の分だけ並ぶ。部品ごとにまとめて引き、指図番号は 1 回だけ記録する
            Map<String, Integer> counts = new LinkedHashMap<>();
            partIds.forEach(id -> counts.merge(id, 1, Integer::sum));
            for (Map.Entry<String, Integer> entry : counts.entrySet()) {
                String partId = entry.getKey();
                PartStock stock = PartStock.findById(partId);
                if (stock == null) {
                    LOGGER.warn("在庫を持たない部品です: {} (指図 {})", partId, workOrderId);
                    continue;
                }
                if (first && !stock.consume(workOrderId, entry.getValue())) {
                    LOGGER.warn("在庫が足りません: {} (指図 {})", partId, workOrderId);
                }
                stocks.add(stock);
            }
            return stocks;
        });
        publish(changed);
    }

    private void publish(List<PartStock> stocks) {
        for (PartStock stock : stocks) {
            try {
                emitter.send(toRecord(stock)).toCompletableFuture()
                        .get(SEND_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
                unpublished.remove(stock.partId);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            } catch (ExecutionException | TimeoutException e) {
                throw new IllegalStateException("パーツ在庫を公開できません: " + stock.partId, e);
            }
        }
    }

    private Record<String, GenericRecord> toRecord(PartStock stock) {
        GenericData.Record record = new GenericData.Record(schema);
        record.put("eventId", UUID.nameUUIDFromBytes((stock.partId + "|" + stock.quantity + "|" + stock.updatedAt)
                .getBytes(StandardCharsets.UTF_8)).toString());
        record.put("partId", stock.partId);
        record.put("quantity", stock.quantity);
        record.put("restockSeconds", stock.restockSeconds);
        record.put("appliedWorkOrderIds", stock.appliedWorkOrderIds());
        record.put("updatedAt", stock.updatedAt.toEpochMilli());
        return Record.of(stock.partId, record);
    }

    private static Schema schema(String name) {
        try (InputStream in = resource("avro/" + name + ".avsc")) {
            return new Schema.Parser().parse(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<String> initialParts() {
        try (InputStream in = resource("parts-initial.txt")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .map(String::strip)
                    .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static InputStream resource(String path) {
        InputStream in = Thread.currentThread().getContextClassLoader().getResourceAsStream(path);
        if (in == null) {
            throw new IllegalStateException("ファイルがありません: " + path);
        }
        return in;
    }
}

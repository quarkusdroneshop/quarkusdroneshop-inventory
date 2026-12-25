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
import java.util.UUID;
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

    private final Schema schema = schema("dataproduct-parts-stock");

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
        // 起動は Kafka を待たない。送れなくても、次の更新で公開される
        all.forEach(stock -> emitter.send(toRecord(stock)).whenComplete((ok, error) -> {
            if (error != null) {
                LOGGER.warn("パーツ在庫を公開できません: {}", stock.partId, error);
            }
        }));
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

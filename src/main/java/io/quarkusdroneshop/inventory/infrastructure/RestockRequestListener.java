package io.quarkusdroneshop.inventory.infrastructure;

import io.quarkusdroneshop.inventory.domain.Item;
import io.quarkusdroneshop.inventory.domain.ProcessedEvent;
import io.quarkusdroneshop.inventory.domain.RestockItemCommand;
import io.smallrye.reactive.messaging.annotations.Blocking;
import io.quarkus.narayana.jta.QuarkusTransaction;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.apache.avro.generic.GenericRecord;
import org.eclipse.microprofile.reactive.messaging.Incoming;

/**
 * 本部の在庫の補充の依頼 (request-parts-restock, request-inventory-restock) を受ける。
 * 数量は置き換える値。同じ eventId の依頼は、後の消費を巻き戻さないように無視する。
 */
@ApplicationScoped
public class RestockRequestListener {

    @Inject
    PartsStockService partsStockService;

    @Inject
    InventoryService inventoryService;

    @Incoming("parts-restock")
    @Blocking
    public void restockPart(GenericRecord request) {
        String eventId = request.get("eventId").toString();
        if (processed(eventId)) {
            return;
        }
        Object seconds = request.get("restockSeconds");
        partsStockService.restock(request.get("partId").toString(), quantity(request),
                seconds == null ? null : ((Number) seconds).intValue());
        // 在庫を公開できた後に記録する。失敗した依頼は、もう一度処理しても同じ値になる
        QuarkusTransaction.requiringNew().run(() -> new ProcessedEvent(eventId).persist());
    }

    @Incoming("inventory-restock")
    @Blocking
    public void restockItem(GenericRecord request) {
        String eventId = request.get("eventId").toString();
        Item item = Item.valueOf(request.get("item").toString());
        int quantity = quantity(request);
        QuarkusTransaction.requiringNew().run(() -> {
            if (ProcessedEvent.findById(eventId) != null) {
                return;
            }
            new ProcessedEvent(eventId).persist();
            inventoryService.restockItem(new RestockItemCommand(item, quantity));
        });
    }

    private static boolean processed(String eventId) {
        return QuarkusTransaction.requiringNew().call(() -> ProcessedEvent.findById(eventId) != null);
    }

    private static int quantity(GenericRecord request) {
        int quantity = ((Number) request.get("quantity")).intValue();
        if (quantity < 0) {
            throw new IllegalArgumentException("quantity must be >= 0: " + quantity);
        }
        return quantity;
    }
}

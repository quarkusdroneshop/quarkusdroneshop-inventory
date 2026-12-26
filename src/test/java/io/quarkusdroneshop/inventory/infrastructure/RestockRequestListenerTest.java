package io.quarkusdroneshop.inventory.infrastructure;

import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkusdroneshop.inventory.domain.Item;
import io.quarkusdroneshop.inventory.domain.RestockItemCommand;
import jakarta.inject.Inject;
import org.apache.avro.Schema;
import org.apache.avro.generic.GenericData;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@QuarkusTest
public class RestockRequestListenerTest {

    @Inject
    RestockRequestListener listener;

    @InjectMock
    InventoryService inventoryService;

    @InjectMock
    PartsStockService partsStockService;

    private static GenericData.Record request(String name, String key, String id, int quantity) throws IOException {
        Schema schema = new Schema.Parser().parse(
                RestockRequestListenerTest.class.getResourceAsStream("/avro/" + name + ".avsc"));
        GenericData.Record record = new GenericData.Record(schema);
        record.put("eventId", UUID.randomUUID().toString());
        record.put(key, id);
        record.put("quantity", quantity);
        record.put("requestedAt", 0L);
        return record;
    }

    @Test
    void redeliveredPartRequestIsAppliedOnce() throws IOException {
        GenericData.Record request = request("request-parts-restock", "partId", "FRAME_S", 5);
        listener.restockPart(request);
        listener.restockPart(request);
        verify(partsStockService, times(1)).restock("FRAME_S", 5, null);
    }

    @Test
    void redeliveredItemRequestIsAppliedOnce() throws IOException {
        GenericData.Record request = request("request-inventory-restock", "item", "QDC_A101", 7);
        listener.restockItem(request);
        listener.restockItem(request);
        verify(inventoryService, times(1)).restockItem(any(RestockItemCommand.class));
    }

    @Test
    void badRequestsFail() throws IOException {
        GenericData.Record unknown = request("request-inventory-restock", "item", "NOPE", 1);
        assertThrows(IllegalArgumentException.class, () -> listener.restockItem(unknown));
        GenericData.Record negative = request("request-parts-restock", "partId", "FRAME_S", -1);
        assertThrows(IllegalArgumentException.class, () -> listener.restockPart(negative));
    }
}

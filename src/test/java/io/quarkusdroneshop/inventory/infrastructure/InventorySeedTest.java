package io.quarkusdroneshop.inventory.infrastructure;

import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.runtime.StartupEvent;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkusdroneshop.inventory.domain.Inventory;
import io.quarkusdroneshop.inventory.domain.Item;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@QuarkusTest
public class InventorySeedTest {

    @Inject
    InventoryRepository repository;

    @Test
    void secondStartupKeepsStockAndAddsNoRows() {
        long rows = QuarkusTransaction.requiringNew().call(() -> Inventory.count());
        QuarkusTransaction.requiringNew().run(() -> repository.findByItem(Item.QDC_A101).setInStockQuantity(7));

        repository.startup(new StartupEvent());

        assertEquals(rows, QuarkusTransaction.requiringNew().call(() -> Inventory.count()));
        assertEquals(7, QuarkusTransaction.requiringNew()
                .call(() -> repository.findByItem(Item.QDC_A101).getInStockQuantity()));
    }
}

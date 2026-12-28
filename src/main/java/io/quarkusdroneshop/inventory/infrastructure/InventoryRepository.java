package io.quarkusdroneshop.inventory.infrastructure;

import io.debezium.outbox.quarkus.ExportedEvent;
import io.quarkus.hibernate.orm.panache.PanacheRepository;
import io.quarkus.runtime.StartupEvent;
import io.quarkusdroneshop.inventory.domain.Inventory;
import io.quarkusdroneshop.inventory.domain.Item;
import io.quarkusdroneshop.inventory.domain.ProductMaster;
import io.quarkusdroneshop.inventory.domain.events.RestockCompletedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.LocalDate;
import java.util.UUID;
import java.util.stream.Stream;

@ApplicationScoped
public class InventoryRepository implements PanacheRepository<Inventory> {

    private static final Logger LOGGER = LoggerFactory.getLogger(InventoryRepository.class);

    @Inject
    Event<ExportedEvent<?, ?>> event;

    public Inventory findByItem(final Item item) {
        LOGGER.debug("findByItem: {}", item);
        Inventory result = Inventory.find("#Inventory.findByItem", item).firstResult();
        LOGGER.debug("found: {}", result);
        return result;
    }

    /** 機材の在庫の基本の数 */
    static final int INITIAL_QUANTITY = 9999;

    @Transactional
    void startup(@Observes StartupEvent event) {
        LOGGER.debug("loading inventory");
        loadInventory();
        LOGGER.debug("inventory loaded");
    }

    private void loadInventory() {

        Stream.of(Item.values()).forEach(item -> {
            // すでにある品目は、そのまま残す
            if (Inventory.find("#Inventory.findByItem", item).firstResult() != null) {
                return;
            }
            ProductMaster productMaster = new ProductMaster(UUID.randomUUID(), item);
            productMaster.persist();
            Inventory inventory = new Inventory(
                    productMaster,
                    1.99,
                    3.99,
                    1,
                    INITIAL_QUANTITY,
                    99,
                    LocalDate.of(2021, 10, 21),
                    LocalDate.now(),
                    33,
                    INITIAL_QUANTITY,
                    0);
            inventory.persistAndFlush();
            LOGGER.debug("persisted: {}", inventory);

            // 起動直後の初期在庫を drone-component-stock データプロダクト
            // (dataproduct-component-stock-quantity) へ公開する。これが無いと、補充が一度も
            // 行われていない環境では QDCA10/QDCA10pro が全品目を在庫 0 (欠品) と判断し、
            // 起動直後の注文がすべて eighty-six になる。Outbox は同一トランザクションで書かれる。
            event.fire(RestockCompletedEvent.from(inventory));
        });
    }
}

package io.quarkusdroneshop.inventory.infrastructure;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.mockito.InjectSpy;
import io.quarkusdroneshop.inventory.domain.Item;
import io.quarkusdroneshop.inventory.domain.RestockItemCommand;
import io.smallrye.reactive.messaging.memory.TestIncoming;
import io.smallrye.reactive.messaging.memory.TestingConnector;
import org.eclipse.microprofile.reactive.messaging.spi.Connector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.inject.Inject;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@QuarkusTest @QuarkusTestResource(KafkaTestResource.class)
public class TestKafkaService {

    static final Logger LOGGER = LoggerFactory.getLogger(TestKafkaService.class);

    String KAKFA_TOPIC = "inventory-in";

    @Inject
    @Connector("smallrye-testing")
    TestingConnector connector;

    @InjectSpy
    InventoryService inventoryService;

    @BeforeEach
    public void setUp() {
        doAnswer(invocationOnMock -> new CompletableFuture<RestockItemCommand>()).when(inventoryService).restockItem(any(RestockItemCommand.class));
    }

    @Test
    public void testIncoming() {

        RestockItemCommand restockInventoryCommand = new RestockItemCommand(Item.QDC_A101);
        TestIncoming<RestockItemCommand> ordersIn = connector.source(KAKFA_TOPIC);
        ordersIn.deliver(restockInventoryCommand);
        LOGGER.info("sent to Kafka: {}", restockInventoryCommand);
        await().atMost(5, TimeUnit.SECONDS)
               .untilAsserted(() -> verify(inventoryService, times(1)).restockItem(new RestockItemCommand(Item.QDC_A101)));
        LOGGER.info("verifying");
    }
}

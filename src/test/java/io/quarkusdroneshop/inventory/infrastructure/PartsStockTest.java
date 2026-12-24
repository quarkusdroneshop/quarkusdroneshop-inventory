package io.quarkusdroneshop.inventory.infrastructure;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.reactive.messaging.kafka.Record;
import io.smallrye.reactive.messaging.memory.TestOutgoing;
import io.smallrye.reactive.messaging.memory.TestingConnector;
import org.apache.avro.generic.GenericRecord;
import org.junit.jupiter.api.Test;

import org.eclipse.microprofile.reactive.messaging.spi.Connector;
import jakarta.inject.Inject;
import java.util.List;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.hasItems;
import static org.junit.jupiter.api.Assertions.assertEquals;

@QuarkusTest
@QuarkusTestResource(KafkaTestResource.class)
class PartsStockTest {

    @Inject
    PartsStockService service;

    @Inject
    @Connector("smallrye-testing")
    TestingConnector connector;

    private int quantity(String partId) {
        return service.list().stream().filter(s -> s.partId.equals(partId)).findFirst().orElseThrow().quantity;
    }

    private GenericRecord lastPublished() {
        TestOutgoing<Record<String, GenericRecord>> sink = connector.sink("parts-stock");
        var sent = sink.sent();
        return sent.get(sent.size() - 1).getPayload().value();
    }

    @Test
    void initialPartsAreListed() {
        given().get("/inventory/parts").then().statusCode(200).body("partId", hasItems("CAMERA_4K", "BATTERY_2S", "LED_STRIP", "FRAME_S"));
    }

    @Test
    void consumesOncePerEventAndPublishesAppliedWorkOrder() {
        service.restock("TEST_PART", 2, null);
        service.consume("event-1", "WO-1", List.of("TEST_PART"));
        service.consume("event-1", "WO-1", List.of("TEST_PART"));

        assertEquals(1, quantity("TEST_PART"));
        assertEquals(1, lastPublished().get("quantity"));
        assertEquals(List.of("WO-1"), lastPublished().get("appliedWorkOrderIds"));
    }

    @Test
    void quantityNeverGoesBelowZero() {
        service.restock("EMPTY_PART", 0, null);
        service.consume("event-2", "WO-2", List.of("EMPTY_PART", "UNKNOWN_PART"));

        assertEquals(0, quantity("EMPTY_PART"));
    }

    @Test
    void restockValidatesTheRequest() {
        given().contentType("application/json").body("{\"partId\":\"CAMERA_4K\",\"quantity\":-1}")
                .post("/inventory/parts/restock").then().statusCode(400);
        given().contentType("application/json").body("{\"partId\":\"CAMERA_4K\",\"quantity\":5}")
                .post("/inventory/parts/restock").then().statusCode(200);
        assertEquals(5, quantity("CAMERA_4K"));
    }
}

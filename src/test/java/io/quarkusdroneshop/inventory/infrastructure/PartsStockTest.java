package io.quarkusdroneshop.inventory.infrastructure;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import org.junit.jupiter.api.AfterEach;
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
    void retriesPartsThatFailedToPublishAtStartupWithLatestQuantity() {
        service.restock("RETRY_PART", 5, null);
        service.markUnpublished("RETRY_PART");
        service.markUnpublished("NO_SUCH_PART");   // 在庫に無い部品は、捨てる
        service.restock("RETRY_PART", 7, null);    // 公開できなかったあとの更新。公開し直す値は、最新の 7
        service.markUnpublished("RETRY_PART");

        service.retryPublish();

        assertTrue(service.unpublishedParts().isEmpty(), "残り: " + service.unpublishedParts());
        assertEquals("RETRY_PART", lastPublished().get("partId").toString());
        assertEquals(7, lastPublished().get("quantity"));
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

    // ---- データ契約の品質条件 (request.md「データ契約」)。どのテストで出たメッセージも、満たすこと ----

    @AfterEach
    void publishedDataMeetsTheContract() {
        for (var message : published()) {
            GenericRecord r = message.getPayload().value();
            assertFalse(r.get("partId").toString().isBlank(), r.toString());
            assertTrue((int) r.get("quantity") >= 0 && (int) r.get("restockSeconds") >= 0, r.toString());
        }
    }

    @Test
    void stockIsPublishedForTheContractCheck() {
        service.restock("TEST_PART", 1, null);
        assertFalse(published().isEmpty());
    }

    private List<? extends org.eclipse.microprofile.reactive.messaging.Message<Record<String, GenericRecord>>> published() {
        TestOutgoing<Record<String, GenericRecord>> sink = connector.sink("parts-stock");
        return sink.sent();
    }
}

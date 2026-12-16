package io.quarkusdroneshop.inventory.health;

import org.eclipse.microprofile.health.HealthCheckResponse;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ヘルスチェックの純粋ユニットテスト (Quarkus コンテナ不要)。
 */
public class HealthChecksTest {

    @Test
    void livenessIsUp() {
        HealthCheckResponse res = new InventoryLivenessCheck().call();
        assertEquals("inventory-live", res.getName());
        assertEquals(HealthCheckResponse.Status.UP, res.getStatus());
    }

    @Test
    void readinessIsDownWhenKafkaIsUnreachable() {
        KafkaReadinessCheck check = new KafkaReadinessCheck();
        check.bootstrapServers = "localhost:1"; // 接続できないポート (3 秒ほどで失敗する)
        HealthCheckResponse res = check.call();
        assertEquals("inventory-kafka-ready", res.getName());
        assertEquals(HealthCheckResponse.Status.DOWN, res.getStatus());
        assertTrue(res.getData().orElseThrow().containsKey("error"));
    }
}

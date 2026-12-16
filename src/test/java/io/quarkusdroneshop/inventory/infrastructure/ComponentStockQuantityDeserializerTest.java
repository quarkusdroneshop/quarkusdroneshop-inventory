package io.quarkusdroneshop.inventory.infrastructure;

import io.apicurio.registry.serde.avro.AvroKafkaDeserializer;
import io.quarkusdroneshop.inventory.domain.Item;
import io.quarkusdroneshop.inventory.domain.RestockItemCommand;
import org.apache.avro.Schema;
import org.apache.avro.SchemaBuilder;
import org.apache.avro.generic.GenericData;
import org.apache.avro.generic.GenericRecord;
import org.apache.kafka.common.header.Headers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 入力トピックのデシリアライザの純粋ユニットテスト (レジストリ・Kafka は使わない)。
 */
public class ComponentStockQuantityDeserializerTest {

    private static final Schema SCHEMA = SchemaBuilder.record("ComponentStock").fields()
            .requiredString("item").requiredLong("quantity").endRecord();

    private ComponentStockQuantityDeserializer target;
    private AvroKafkaDeserializer<GenericRecord> avro;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() throws Exception {
        target = new ComponentStockQuantityDeserializer();
        avro = mock(AvroKafkaDeserializer.class);
        Field f = ComponentStockQuantityDeserializer.class.getDeclaredField("avroDeserializer");
        f.setAccessible(true);
        f.set(target, avro); // Apicurio のデシリアライザをモックに差し替える
    }

    private GenericRecord record(String item, long quantity) {
        GenericRecord r = new GenericData.Record(SCHEMA);
        r.put("item", item);
        r.put("quantity", quantity);
        return r;
    }

    @Test
    void tombstoneIsIgnored() {
        assertNull(target.deserialize("t", null));
    }

    @Test
    void validRecordIsConverted() {
        when(avro.deserialize(anyString(), any(Headers.class), any(byte[].class)))
                .thenReturn(record("QDC_A101", 42L));
        ComponentStockQuantityUpdate u = target.deserialize("t", new byte[]{1});
        assertEquals(Item.QDC_A101, u.getItem());
        assertEquals(42L, u.getQuantity());
    }

    @Test
    void nullRecordIsIgnored() {
        when(avro.deserialize(anyString(), any(Headers.class), any(byte[].class))).thenReturn(null);
        assertNull(target.deserialize("t", new byte[]{1}));
    }

    @Test
    void unknownItemIsSkipped() {
        when(avro.deserialize(anyString(), any(Headers.class), any(byte[].class)))
                .thenReturn(record("NO_SUCH_ITEM", 1L));
        assertNull(target.deserialize("t", new byte[]{1}));
    }

    @Test
    void brokenRecordIsSkipped() {
        // quantity が null のレコード (変換に失敗する) を作る
        GenericRecord broken = new GenericData.Record(SCHEMA);
        broken.put("item", "QDC_A101");
        when(avro.deserialize(anyString(), any(Headers.class), any(byte[].class))).thenReturn(broken);
        assertNull(target.deserialize("t", new byte[]{1}));
    }

    @Test
    void configureAndCloseAreDelegated() {
        Map<String, Object> cfg = Map.of("k", "v");
        target.configure(cfg, false);
        target.close();
        verify(avro).configure(cfg, false);
        verify(avro).close();
    }

    @Test
    void restockCommandIsReadFromJson() {
        RestockItemCommand cmd = new RestockItemCommandDeserializer().deserialize("t",
                "{\"item\":\"QDC_A102\",\"quantity\":7}".getBytes(StandardCharsets.UTF_8));
        assertEquals(new RestockItemCommand(Item.QDC_A102, 7), cmd);
    }
}

package io.quarkusdroneshop.inventory.infrastructure;

import io.smallrye.reactive.messaging.annotations.Blocking;
import org.apache.avro.generic.GenericRecord;
import org.eclipse.microprofile.reactive.messaging.Incoming;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.List;

/** 生産管理の消費の指示 (request-parts-consume) を受ける。 */
@ApplicationScoped
public class PartsConsumeListener {

    @Inject
    PartsStockService partsStockService;

    @Incoming("parts-consume")
    @Blocking
    public void consume(GenericRecord command) {
        List<String> partIds = ((List<?>) command.get("partIds")).stream().map(Object::toString).toList();
        partsStockService.consume(command.get("eventId").toString(),
                command.get("workOrderId").toString(), partIds);
    }
}

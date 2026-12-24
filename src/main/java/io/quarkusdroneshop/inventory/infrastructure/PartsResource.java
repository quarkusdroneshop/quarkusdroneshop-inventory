package io.quarkusdroneshop.inventory.infrastructure;

import io.quarkusdroneshop.inventory.domain.PartStock;

import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.List;
import java.util.regex.Pattern;

@Path("/inventory/parts")
@Produces(MediaType.APPLICATION_JSON)
public class PartsResource {

    private static final Pattern PART_ID = Pattern.compile("[A-Z0-9_]{1,64}");

    @Inject
    PartsStockService partsStockService;

    public record Level(String partId, int quantity, int restockSeconds) {
        static Level from(PartStock stock) {
            return new Level(stock.partId, stock.quantity, stock.restockSeconds);
        }
    }

    public record RestockRequest(String partId, Integer quantity, Integer restockSeconds) {
    }

    @GET
    public List<Level> list() {
        return partsStockService.list().stream().map(Level::from).toList();
    }

    @POST
    @Path("/restock")
    @Consumes(MediaType.APPLICATION_JSON)
    public Level restock(RestockRequest request) {
        if (request == null || request.partId() == null || !PART_ID.matcher(request.partId()).matches()) {
            throw new BadRequestException("partId is required (A-Z, 0-9, _)");
        }
        if (request.quantity() == null || request.quantity() < 0) {
            throw new BadRequestException("quantity must be >= 0");
        }
        if (request.restockSeconds() != null && request.restockSeconds() < 0) {
            throw new BadRequestException("restockSeconds must be >= 0");
        }
        return Level.from(partsStockService.restock(request.partId(), request.quantity(), request.restockSeconds()));
    }
}

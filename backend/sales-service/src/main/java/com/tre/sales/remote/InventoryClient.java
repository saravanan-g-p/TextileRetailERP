package com.tre.sales.remote;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/** Stock reservations and roll lookup at inventory-service (contract in inventory-service/README.md). */
@FeignClient(name = "inventory-service", contextId = "inventoryClient")
public interface InventoryClient {

    /** Idempotent by refType + refId: repeating it with another quantity changes the reservation. */
    @PostMapping("/v1/reservations")
    Reservation reserve(@RequestBody ReserveRequest request);

    @PostMapping("/v1/reservations/{id}/release")
    Reservation release(@PathVariable("id") long id, @RequestBody ReleaseRequest request);

    @GetMapping("/v1/rolls/{barcode}")
    Roll roll(@PathVariable("barcode") String barcode);

    record ReserveRequest(String refType, String refId, long variantId, long locationId, String zone, String rollBarcode,
            BigDecimal quantity, Integer ttlSeconds) {
    }

    record ReleaseRequest(String reason) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Reservation(long id, String sourceRefId, long variantId, long locationId, String zone, Long rollId, String rollBarcode,
            BigDecimal quantity, String status, LocalDateTime expiresAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Roll(long id, String rollBarcode, long variantId, long locationId, String zone, BigDecimal remainingLength,
            BigDecimal availableLength, String status) {
    }
}

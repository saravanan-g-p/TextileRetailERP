package com.tre.inventory.reservation;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public final class ReservationDtos {

    private ReservationDtos() {
    }

    /**
     * Reserve stock for a document line. The source (refType, refId) is the idempotency key: calling again with the
     * same source changes the reserved quantity to the new value and renews the expiry (BR-INV-03).
     *
     * @param refType POS_BILL_LINE (sales), PURCHASE_RETURN_LINE (purchase)
     * @param rollBarcode required for roll fabric: the cut is reserved on that roll
     * @param ttlSeconds optional; default per source type, capped by tre.inventory.reservation-max-ttl
     */
    public record ReserveRequest(
            @NotBlank @Pattern(regexp = "POS_BILL_LINE|PURCHASE_RETURN_LINE") String refType,
            @NotBlank @Size(max = 60) String refId,
            @NotNull Long variantId,
            @NotNull Long locationId,
            @Pattern(regexp = "SALEABLE|REMNANT|DAMAGED|REJECTED|RETURNS") String zone,
            @Size(max = 48) String rollBarcode,
            @NotNull @DecimalMin(value = "0.001") @Digits(integer = 12, fraction = 3) BigDecimal quantity,
            @Min(60) @Max(86_400) Integer ttlSeconds) {
    }

    public record ExtendRequest(@Min(60) @Max(86_400) Integer ttlSeconds) {
    }

    public record ReleaseRequest(@Size(max = 30) String reason) {
    }

    public record ReleaseBatch(@NotNull @Size(min = 1, max = 200) List<Long> reservationIds, @Size(max = 30) String reason) {
    }

    public record Reservation(long id, String sourceService, String sourceRefType, String sourceRefId, long variantId, long locationId,
            String zone, Long rollId, String rollBarcode, BigDecimal quantity, String status, LocalDateTime expiresAt, Long consumedLedgerId,
            String releaseReason) {
    }

    public record AvailabilityRequest(@NotNull Long locationId, @NotNull @Size(min = 1, max = 500) List<Long> variantIds) {
    }

    public record Availability(long variantId, long locationId, BigDecimal saleable, BigDecimal remnant, BigDecimal reserved,
            BigDecimal available) {
    }
}

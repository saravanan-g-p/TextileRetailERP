package com.tre.sales.bill;

import com.tre.sales.customer.CustomerService.Customer;
import com.tre.sales.invoice.InvoiceCalculator.Totals;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public final class BillDtos {

    private BillDtos() {
    }

    static final String UUID_RE = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}";

    /**
     * Scan one item. The POS generates {@code lineUuid}; repeating the call with the same id is harmless. The first scan
     * on a new {@code billUuid} creates the bill on {@code terminalId} (and may attach {@code customerId}).
     */
    public record AddLineRequest(
            @NotBlank @Pattern(regexp = UUID_RE) String lineUuid,
            @NotBlank @Size(max = 48) String scannedCode,
            @NotNull @DecimalMin("0.001") @Digits(integer = 12, fraction = 3) BigDecimal quantity,
            Long terminalId,
            Long customerId) {
    }

    public record QuantityRequest(@NotNull @DecimalMin("0.001") @Digits(integer = 12, fraction = 3) BigDecimal quantity) {
    }

    /** lineUuid empty = bill discount. overrideToken is the supervisor approval when the percent is above the cashier's limit. */
    public record DiscountRequest(
            @Pattern(regexp = UUID_RE) String lineUuid,
            @NotNull @DecimalMin("0.00") @DecimalMax("100.00") @Digits(integer = 3, fraction = 2) BigDecimal percent,
            String overrideToken) {
    }

    public record CustomerRequest(Long customerId) {
    }

    public record AbandonRequest(@NotBlank @Pattern(regexp = "CUSTOMER_LEFT|CANCELLED_BY_CASHIER|PRICE_DISPUTE|OTHER") String reason) {
    }

    public record TenderInput(
            @NotBlank @Size(max = 20) String methodCode,
            @NotNull @DecimalMin("0.01") @Digits(integer = 12, fraction = 2) BigDecimal amount,
            @Size(max = 60) String referenceNo) {
    }

    /**
     * @param expectedNetTotal the total the cashier saw; when given and different, finalize fails instead of charging
     *        another amount
     * @param cashReceived cash handed over by the customer, used only to compute change in the response
     */
    public record FinalizeRequest(
            @NotNull @Size(max = 10) List<@Valid TenderInput> tenders,
            @Digits(integer = 12, fraction = 2) BigDecimal expectedNetTotal,
            @Digits(integer = 12, fraction = 2) BigDecimal cashReceived) {
    }

    public record Bill(long id, String billUuid, long terminalId, long shiftId, long locationId, Long customerId, String cashierUserId,
            long priceListId, BigDecimal billDiscountPct, Long billDiscountOverrideId, String status, LocalDateTime startedAt,
            LocalDateTime lastActivityAt, String abandonedReason, int version) {
    }

    public record BillLine(long id, long billId, int lineNo, String lineUuid, long variantId, String scannedCode, Long rollId,
            BigDecimal quantity, String uomCode, BigDecimal unitMrp, BigDecimal unitPrice, BigDecimal lineDiscountPct,
            Long discountOverrideId, Long reservationId, String catalogSnapshot, LocalDateTime addedAt) {
    }

    public record LineView(String lineUuid, int lineNo, long variantId, String skuCode, String description, String hsnCode,
            String scannedCode, String rollBarcode, boolean remnant, BigDecimal quantity, String uomCode, BigDecimal unitMrp,
            BigDecimal unitPrice, BigDecimal lineDiscountPct, boolean discountApproved, BigDecimal grossAmount,
            BigDecimal lineDiscountAmount, BigDecimal billDiscountShare, BigDecimal netAmount, Long reservationId) {
    }

    /** Draft bill with amounts. Tax heads are computed at finalize; the payable total does not depend on them. */
    public record BillView(Bill bill, Customer customer, List<LineView> lines, Totals totals, BigDecimal cashierDiscountLimitPct) {
    }
}

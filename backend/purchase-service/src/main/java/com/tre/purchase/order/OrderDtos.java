package com.tre.purchase.order;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public final class OrderDtos {

    private OrderDtos() {
    }

    public record PurchaseOrder(long id, String poNumber, String fyCode, long vendorId, long orderingLocationId,
            long shipToLocationId, LocalDate poDate, LocalDate expectedDate, String status, int revisionNo, String supplyType,
            String placeOfSupplyState, boolean pricesTaxInclusive, BigDecimal grossTotal, BigDecimal discountTotal,
            BigDecimal taxableTotal, BigDecimal cgstTotal, BigDecimal sgstTotal, BigDecimal igstTotal, BigDecimal cessTotal,
            BigDecimal freightEstimate, BigDecimal grandTotal, int paymentTermsDays, String remarks, LocalDateTime submittedAt,
            LocalDateTime approvedAt, String approvedBy, LocalDateTime cancelledAt, String cancelReasonCode, LocalDateTime closedAt,
            String createdBy, int version) {

        static final String COLUMNS = "id, po_number, fy_code, vendor_id, ordering_location_id, ship_to_location_id, po_date,"
                + " expected_date, status, revision_no, supply_type, place_of_supply_state, prices_tax_inclusive, gross_total,"
                + " discount_total, taxable_total, cgst_total, sgst_total, igst_total, cess_total, freight_estimate, grand_total,"
                + " payment_terms_days, remarks, submitted_at, approved_at, approved_by, cancelled_at, cancel_reason_code, closed_at,"
                + " created_by, version";
    }

    public record OrderLine(long id, int lineNo, long variantId, String vendorItemCode, String hsnCode, String txnUomCode,
            BigDecimal txnQty, BigDecimal conversionFactor, String stockUomCode, BigDecimal stockQty, BigDecimal unitPrice,
            BigDecimal discountPercent, BigDecimal discountAmount, BigDecimal taxableValue, BigDecimal gstRate,
            BigDecimal cgstAmount, BigDecimal sgstAmount, BigDecimal igstAmount, BigDecimal cessAmount, BigDecimal lineTotal,
            BigDecimal overReceiptTolerancePct, BigDecimal receivedStockQty, BigDecimal overReceiptApprovedQty,
            BigDecimal shortClosedStockQty, String status) {

        static final String COLUMNS = "id, line_no, variant_id, vendor_item_code, hsn_code, txn_uom_code, txn_qty, conversion_factor,"
                + " stock_uom_code, stock_qty, unit_price, discount_percent, discount_amount, taxable_value, gst_rate, cgst_amount,"
                + " sgst_amount, igst_amount, cess_amount, line_total, over_receipt_tolerance_pct, received_stock_qty,"
                + " over_receipt_approved_qty, short_closed_stock_qty, status";

        /** Most that may still be received without a further approval. */
        public BigDecimal receivableLimit() {
            return stockQty.multiply(BigDecimal.ONE.add(overReceiptTolerancePct.movePointLeft(2)))
                    .setScale(3, java.math.RoundingMode.HALF_UP).add(overReceiptApprovedQty);
        }

        public BigDecimal openQty() {
            BigDecimal open = stockQty.subtract(receivedStockQty).subtract(shortClosedStockQty);
            return open.signum() < 0 ? BigDecimal.ZERO : open;
        }
    }

    public record Approval(long id, int revisionNo, int stepNo, String ruleCode, String requiredRole, BigDecimal amount,
            String requestedBy, LocalDateTime requestedAt, String decision, String decidedBy, LocalDateTime decidedAt,
            String comment) {

        static final String COLUMNS = "id, revision_no, step_no, rule_code, required_role, amount, requested_by, requested_at,"
                + " decision, decided_by, decided_at, comment";
    }

    /** gstWarnings lists lines where the provisional slab-gap policy (BR-TAX-09) decided the rate. */
    public record OrderDetail(PurchaseOrder order, String vendorCode, String vendorName, List<OrderLine> lines,
            List<Approval> approvals, List<String> gstWarnings) {
    }

    public record LineInput(
            @NotNull Long variantId,
            @Size(max = 10) String txnUomCode,
            @NotNull @Positive @Digits(integer = 12, fraction = 3) BigDecimal txnQty,
            @NotNull @DecimalMin("0.00") @Digits(integer = 14, fraction = 4) BigDecimal unitPrice,
            @DecimalMin("0.00") @DecimalMax("100.00") @Digits(integer = 3, fraction = 2) BigDecimal discountPercent) {
    }

    /**
     * orderingLocationId defaults to the head office. unitPrice is per transaction unit and excludes GST, unless the
     * vendor is set up to quote GST-inclusive prices (BR-TAX-06).
     */
    public record OrderRequest(
            @NotNull Long vendorId,
            Long orderingLocationId,
            @NotNull Long shipToLocationId,
            LocalDate expectedDate,
            @DecimalMin("0.00") @Digits(integer = 16, fraction = 2) BigDecimal freightEstimate,
            @Size(max = 1000) String remarks,
            @NotEmpty @Size(max = 300) List<@Valid LineInput> lines,
            Integer version) {
    }

    public record DecisionRequest(@Size(max = 500) String comment, @NotNull Integer version) {
    }

    public record RejectRequest(@NotBlank @Size(max = 500) String comment, @NotNull Integer version) {
    }

    public record CancelRequest(@NotBlank @Pattern(regexp = "^[A-Z0-9_]{2,30}$") String reasonCode,
            @Size(max = 500) String comment, @NotNull Integer version) {
    }

    public record InboxItem(long approvalId, long purchaseOrderId, String poNumber, String vendorName, BigDecimal amount,
            String ruleCode, String requiredRole, String requestedBy, LocalDateTime requestedAt, boolean canApprove) {
    }
}

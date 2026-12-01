package com.tre.purchase.receipt;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public final class ReceiptDtos {

    private ReceiptDtos() {
    }

    public record Grn(long id, String grnNumber, String fyCode, long locationId, long vendorId, long purchaseOrderId,
            String vendorChallanNo, LocalDate vendorChallanDate, String vendorInvoiceNo, String vehicleNo, LocalDate receivedDate,
            String status, String stockStatus, String stockError, String qcStatus, LocalDateTime postedAt, String postedBy,
            int version) {

        static final String COLUMNS = "id, grn_number, fy_code, location_id, vendor_id, purchase_order_id, vendor_challan_no,"
                + " vendor_challan_date, vendor_invoice_no, vehicle_no, received_date, status, stock_status, stock_error, qc_status,"
                + " posted_at, posted_by, version";
    }

    public record GrnLine(long id, int lineNo, long purchaseOrderLineId, long variantId, String txnUomCode,
            BigDecimal receivedTxnQty, BigDecimal conversionFactor, String stockUomCode, BigDecimal receivedStockQty,
            BigDecimal acceptedStockQty, BigDecimal rejectedStockQty, BigDecimal unitCost, String targetZone) {

        static final String COLUMNS = "id, line_no, purchase_order_line_id, variant_id, txn_uom_code, received_txn_qty,"
                + " conversion_factor, stock_uom_code, received_stock_qty, accepted_stock_qty, rejected_stock_qty, unit_cost, target_zone";
    }

    public record Roll(long id, long goodsReceiptLineId, int rollSeq, String rollBarcode, String vendorRollRef,
            BigDecimal labelledLength, BigDecimal measuredLength, BigDecimal widthCm, String remarks) {

        static final String COLUMNS = "id, goods_receipt_line_id, roll_seq, roll_barcode, vendor_roll_ref, labelled_length,"
                + " measured_length, width_cm, remarks";
    }

    public record GrnDetail(Grn grn, String poNumber, String vendorName, List<GrnLine> lines, List<Roll> rolls) {
    }

    public record RollInput(@Size(max = 40) String vendorRollRef,
            @NotNull @Positive @Digits(integer = 7, fraction = 3) BigDecimal labelledLength,
            @NotNull @Positive @Digits(integer = 7, fraction = 3) BigDecimal measuredLength,
            @Positive @Digits(integer = 5, fraction = 1) BigDecimal widthCm,
            @Size(max = 300) String remarks) {
    }

    /** For roll fabric send the rolls; the received quantity is their measured total. Otherwise send receivedTxnQty. */
    public record LineInput(@NotNull Long purchaseOrderLineId,
            @Positive @Digits(integer = 12, fraction = 3) BigDecimal receivedTxnQty,
            @Size(max = 500) List<@Valid RollInput> rolls) {
    }

    public record GrnRequest(@NotNull Long purchaseOrderId, @NotNull Long locationId, LocalDate receivedDate,
            @Size(max = 40) String vendorChallanNo, LocalDate vendorChallanDate, @Size(max = 40) String vendorInvoiceNo,
            @Size(max = 20) @Pattern(regexp = "^[A-Za-z0-9 -]*$") String vehicleNo,
            @NotEmpty @Size(max = 300) List<@Valid LineInput> lines) {
    }

    /** One entry per GRN line under QC; for roll fabric one entry per roll, accepted or rejected whole. */
    public record QcLineInput(@NotNull Long goodsReceiptLineId, @Size(max = 48) String rollBarcode,
            @NotNull @DecimalMin("0.000") @Digits(integer = 12, fraction = 3) BigDecimal inspectedQty,
            @NotNull @DecimalMin("0.000") @Digits(integer = 12, fraction = 3) BigDecimal acceptedQty,
            @NotNull @DecimalMin("0.000") @Digits(integer = 12, fraction = 3) BigDecimal rejectedQty,
            @Size(max = 30) @Pattern(regexp = "^[A-Z0-9_]*$") String rejectReasonCode) {
    }

    public record QcRequest(@NotEmpty @Size(max = 2000) List<@Valid QcLineInput> lines, @Size(max = 1000) String remarks,
            @NotNull Integer version) {
    }

    public record QcResult(long qcInspectionId, String qcNumber, GrnDetail grn) {
    }
}

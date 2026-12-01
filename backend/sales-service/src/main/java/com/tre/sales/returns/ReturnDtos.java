package com.tre.sales.returns;

import com.tre.sales.creditnote.CreditNoteService.CreditNote;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public final class ReturnDtos {

    private ReturnDtos() {
    }

    static final String RETURN_COLUMNS = "id, return_number, fy_code, location_id, shift_id, original_invoice_id, return_type, customer_id,"
            + " reason_code, override_id, taxable_total, cgst_total, sgst_total, igst_total, cess_total, return_value, settlement_mode,"
            + " exchange_invoice_id, stock_status, status, created_at, created_by";
    static final String LINE_COLUMNS = "id, sales_return_id, line_no, original_invoice_line_id, variant_id, roll_id, quantity, item_condition,"
            + " target_zone, hsn_code, gst_rate, taxable_value, cgst_amount, sgst_amount, igst_amount, cess_amount, line_value";

    /** One invoice line coming back. condition RESALEABLE goes to RETURNS, DAMAGED to DAMAGED, VENDOR_DEFECT to REJECTED. */
    public record ReturnLineInput(@NotNull Long invoiceLineId,
            @NotNull @DecimalMin(value = "0.001") @Digits(integer = 12, fraction = 3) BigDecimal quantity,
            @NotBlank @Pattern(regexp = "RESALEABLE|DAMAGED|VENDOR_DEFECT") String condition) {
    }

    /** Money paid back (settlementMode REFUND). Cash above return.cash-refund-limit needs CASH_REFUND_ABOVE_LIMIT approval. */
    public record RefundInput(@NotBlank @Size(max = 20) String methodCode,
            @NotNull @DecimalMin(value = "0.01") @Digits(integer = 12, fraction = 2) BigDecimal amount,
            @Size(max = 60) String referenceNo) {
    }

    /**
     * A return against a posted invoice (WITH_BILL). The return is booked on the caller's open shift on terminalId.
     * expectedValue, when sent, must equal the computed value (the amount the cashier showed the customer).
     */
    public record ReturnRequest(@NotNull Long terminalId,
            @NotNull Long invoiceId,
            @NotBlank @Size(max = 30) @Pattern(regexp = "[A-Z0-9_]+") String reasonCode,
            @NotBlank @Pattern(regexp = "REFUND|CREDIT_NOTE|EXCHANGE") String settlementMode,
            @NotEmpty @Size(max = 200) List<@Valid ReturnLineInput> lines,
            List<@Valid RefundInput> refunds,
            @Digits(integer = 12, fraction = 2) BigDecimal expectedValue,
            String windowOverrideToken,
            String cashRefundOverrideToken) {
    }

    /** Preview of what a return would pay back, without posting anything. */
    public record ReturnQuote(BigDecimal returnValue, BigDecimal taxableTotal, BigDecimal cgstTotal, BigDecimal sgstTotal,
            BigDecimal igstTotal, BigDecimal cessTotal, boolean outsideWindow, int windowDays, BigDecimal cashRefundLimit,
            List<QuoteLine> lines) {
    }

    public record QuoteLine(long invoiceLineId, BigDecimal quantity, String targetZone, BigDecimal lineValue) {
    }

    /** An invoice line with what can still come back. */
    public record ReturnableLine(long invoiceLineId, int lineNo, String skuCode, String description, String uomCode, boolean cutFabric,
            BigDecimal quantity, BigDecimal returnedQty, BigDecimal returnableQty, BigDecimal unitPrice, BigDecimal netAmount) {
    }

    public record ReturnableInvoice(long invoiceId, String invoiceNumber, LocalDate invoiceDate, long locationId, String status,
            String stockStatus, Long customerId, String customerName, BigDecimal netTotal, boolean outsideWindow, int windowDays,
            List<ReturnableLine> lines) {
    }

    public record SalesReturn(long id, String returnNumber, String fyCode, long locationId, long shiftId, Long originalInvoiceId,
            String returnType, Long customerId, String reasonCode, Long overrideId, BigDecimal taxableTotal, BigDecimal cgstTotal,
            BigDecimal sgstTotal, BigDecimal igstTotal, BigDecimal cessTotal, BigDecimal returnValue, String settlementMode,
            Long exchangeInvoiceId, String stockStatus, String status, LocalDateTime createdAt, String createdBy) {
    }

    public record SalesReturnLine(long id, long salesReturnId, int lineNo, Long originalInvoiceLineId, long variantId, Long rollId,
            BigDecimal quantity, String itemCondition, String targetZone, String hsnCode, BigDecimal gstRate, BigDecimal taxableValue,
            BigDecimal cgstAmount, BigDecimal sgstAmount, BigDecimal igstAmount, BigDecimal cessAmount, BigDecimal lineValue) {
    }

    public record RefundTender(long id, String methodCode, BigDecimal amount, String referenceNo, LocalDateTime recordedAt) {
    }

    public record ReturnDetail(SalesReturn salesReturn, String originalInvoiceNumber, List<SalesReturnLine> lines,
            List<RefundTender> refunds, CreditNote creditNote) {
    }
}

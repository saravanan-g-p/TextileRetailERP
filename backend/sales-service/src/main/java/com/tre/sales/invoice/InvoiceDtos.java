package com.tre.sales.invoice;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public final class InvoiceDtos {

    private InvoiceDtos() {
    }

    static final String INVOICE_COLUMNS = "id, invoice_number, fy_code, location_id, seller_gstin, seller_state_code, terminal_id, shift_id,"
            + " bill_id, invoice_date, invoiced_at, invoice_type, customer_id, customer_name, customer_gstin, place_of_supply_state,"
            + " supply_type, gross_amount, line_discount_total, bill_discount_total, taxable_total, cgst_total, sgst_total, igst_total,"
            + " cess_total, round_off, net_total, status, stock_status, cashier_user_id, voided_at, version";
    static final String LINE_COLUMNS = "id, sales_invoice_id, line_no, bill_line_id, variant_id, sku_code, description, hsn_code, roll_id,"
            + " roll_barcode, uom_code, quantity, unit_mrp, unit_price, gross_amount, line_discount_amount, bill_discount_share, net_amount,"
            + " taxable_value, tax_rule_id, gst_rate, cgst_amount, sgst_amount, igst_amount, cess_amount, returned_qty, reservation_id,"
            + " discount_override_id";

    public record Invoice(long id, String invoiceNumber, String fyCode, long locationId, String sellerGstin, String sellerStateCode,
            long terminalId, long shiftId, long billId, LocalDate invoiceDate, LocalDateTime invoicedAt, String invoiceType, Long customerId,
            String customerName, String customerGstin, String placeOfSupplyState, String supplyType, BigDecimal grossAmount,
            BigDecimal lineDiscountTotal, BigDecimal billDiscountTotal, BigDecimal taxableTotal, BigDecimal cgstTotal, BigDecimal sgstTotal,
            BigDecimal igstTotal, BigDecimal cessTotal, BigDecimal roundOff, BigDecimal netTotal, String status, String stockStatus,
            String cashierUserId, LocalDateTime voidedAt, int version) {
    }

    public record InvoiceLine(long id, long salesInvoiceId, int lineNo, long billLineId, long variantId, String skuCode, String description,
            String hsnCode, Long rollId, String rollBarcode, String uomCode, BigDecimal quantity, BigDecimal unitMrp, BigDecimal unitPrice,
            BigDecimal grossAmount, BigDecimal lineDiscountAmount, BigDecimal billDiscountShare, BigDecimal netAmount,
            BigDecimal taxableValue, long taxRuleId, BigDecimal gstRate, BigDecimal cgstAmount, BigDecimal sgstAmount,
            BigDecimal igstAmount, BigDecimal cessAmount, BigDecimal returnedQty, Long reservationId, Long discountOverrideId) {
    }

    public record Tender(long id, String direction, String methodCode, String methodName, BigDecimal amount, String referenceNo,
            LocalDateTime recordedAt) {
    }

    /** GST summary by rate, as printed on the invoice. */
    public record TaxSummary(BigDecimal gstRate, BigDecimal taxableValue, BigDecimal cgst, BigDecimal sgst, BigDecimal igst,
            BigDecimal cess) {
    }

    /** sellerName / sellerAddress come from the location copy; warnings carry BR-TAX-09 slab-gap notices. */
    public record InvoiceDetail(Invoice invoice, String sellerName, String locationCode, List<InvoiceLine> lines, List<Tender> tenders,
            List<TaxSummary> taxSummary, List<String> warnings, BigDecimal changeDue) {
    }
}

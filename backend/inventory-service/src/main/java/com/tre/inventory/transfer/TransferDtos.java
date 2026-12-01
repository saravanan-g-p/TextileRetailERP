package com.tre.inventory.transfer;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public final class TransferDtos {

    private TransferDtos() {
    }

    // ------------------------------------------------------------------ requests (branch asks for stock)

    public record RequestLineInput(@NotNull Long variantId,
            @NotNull @DecimalMin("0.001") @Digits(integer = 12, fraction = 3) BigDecimal quantity, @Size(max = 300) String remarks) {
    }

    public record CreateRequest(@NotNull Long requestingLocationId, Long supplyingLocationId, LocalDate requiredByDate,
            @Size(max = 1000) String remarks, @NotEmpty @Size(max = 300) List<@Valid RequestLineInput> lines) {
    }

    public record VersionInput(@NotNull Integer version) {
    }

    public record ApprovalLine(@NotNull Long lineId, @NotNull @DecimalMin("0") @Digits(integer = 12, fraction = 3) BigDecimal approvedQty) {
    }

    public record ApproveRequest(@NotNull Integer version, @NotEmpty List<@Valid ApprovalLine> lines, LocalDate expectedArrivalDate) {
    }

    public record RejectRequest(@NotNull Integer version, @NotBlank @Size(max = 500) String reason) {
    }

    public record TransferRequest(long id, String requestNumber, long requestingLocationId, long supplyingLocationId,
            LocalDate requiredByDate, String status, String remarks, LocalDateTime submittedAt, String decidedBy, LocalDateTime decidedAt,
            String rejectReason, String createdBy, LocalDateTime createdAt, int version) {
        static final String COLUMNS = "id, request_number, requesting_location_id, supplying_location_id, required_by_date, status, remarks,"
                + " submitted_at, decided_by, decided_at, reject_reason, created_by, created_at, version";
    }

    public record TransferRequestLine(long id, int lineNo, long variantId, String skuCode, BigDecimal requestedQty, BigDecimal approvedQty,
            String remarks) {
    }

    public record TransferRequestDetail(TransferRequest request, List<TransferRequestLine> lines, Long transferOrderId) {
    }

    // ------------------------------------------------------------------ orders

    public record OrderLineInput(@NotNull Long variantId, @NotNull @DecimalMin("0.001") @Digits(integer = 12, fraction = 3) BigDecimal quantity) {
    }

    public record CreateOrder(@NotNull Long fromLocationId, @NotNull Long toLocationId, LocalDate expectedArrivalDate,
            @NotEmpty @Size(max = 300) List<@Valid OrderLineInput> lines) {
    }

    public record CancelRequest(@NotNull Integer version, @NotBlank @Size(max = 30) String reasonCode) {
    }

    public record TransferOrder(long id, String transferNumber, Long transferRequestId, long fromLocationId, long toLocationId,
            long transitLocationId, String status, LocalDate expectedArrivalDate, String approvedBy, LocalDateTime approvedAt,
            LocalDateTime cancelledAt, String cancelReasonCode, LocalDateTime reconciledAt, String createdBy, LocalDateTime createdAt,
            int version) {
        static final String COLUMNS = "id, transfer_number, transfer_request_id, from_location_id, to_location_id, transit_location_id, status,"
                + " expected_arrival_date, approved_by, approved_at, cancelled_at, cancel_reason_code, reconciled_at, created_by, created_at, version";
    }

    public record TransferOrderLine(long id, int lineNo, long variantId, String skuCode, String stockUomCode, String trackingType,
            BigDecimal orderedQty, BigDecimal dispatchedQty, BigDecimal shortClosedQty) {
    }

    public record TransferOrderDetail(TransferOrder order, List<TransferOrderLine> lines, List<Dispatch> dispatches) {
    }

    // ------------------------------------------------------------------ dispatch (delivery challan)

    /** Piece items: {@code quantity}. Roll fabric: {@code rollBarcodes}; rolls always travel whole. */
    public record DispatchLineInput(@NotNull Long transferOrderLineId, @DecimalMin("0.001") @Digits(integer = 12, fraction = 3) BigDecimal quantity,
            @Size(max = 200) List<@NotBlank String> rollBarcodes) {
    }

    public record DispatchRequest(@NotNull Integer version, @NotEmpty List<@Valid DispatchLineInput> lines, @Size(max = 20) String vehicleNo,
            @Size(max = 120) String carrierName, @Min(0) Integer packageCount) {
    }

    public record Dispatch(long id, String dispatchNumber, long transferOrderId, LocalDateTime dispatchedAt, String dispatchedBy,
            String vehicleNo, String carrierName, Integer packageCount, BigDecimal totalValue, String status) {
        static final String COLUMNS = "id, dispatch_number, transfer_order_id, dispatched_at, dispatched_by, vehicle_no, carrier_name,"
                + " package_count, total_value, status";
    }

    public record DispatchLine(long id, long transferOrderLineId, long variantId, String skuCode, Long rollId, String rollBarcode,
            BigDecimal quantity, BigDecimal unitCost) {
    }

    public record DispatchDetail(Dispatch dispatch, TransferOrder order, List<DispatchLine> lines, Receipt receipt) {
    }

    // ------------------------------------------------------------------ receipt and discrepancies

    /**
     * What arrived for one dispatch line. Anything dispatched and not reported as good or damaged is SHORT.
     * Roll lines: good and damaged are each 0 or the full roll length.
     */
    public record ReceiveLineInput(@NotNull Long dispatchLineId,
            @NotNull @DecimalMin("0") @Digits(integer = 12, fraction = 3) BigDecimal receivedGoodQty,
            @DecimalMin("0") @Digits(integer = 12, fraction = 3) BigDecimal receivedDamagedQty,
            @DecimalMin("0") @Digits(integer = 12, fraction = 3) BigDecimal excessQty) {
    }

    public record ReceiveRequest(@NotEmpty List<@Valid ReceiveLineInput> lines, @Size(max = 1000) String remarks) {
    }

    public record Receipt(long id, String receiptNumber, long transferDispatchId, LocalDateTime receivedAt, String receivedBy, String remarks) {
        static final String COLUMNS = "id, receipt_number, transfer_dispatch_id, received_at, received_by, remarks";
    }

    public record Discrepancy(long id, long transferReceiptLineId, String discrepancyType, BigDecimal quantity, BigDecimal valueAtCost,
            String status, String resolutionReasonCode, String resolutionNote, String recordedBy, LocalDateTime recordedAt,
            String resolvedBy, LocalDateTime resolvedAt, int version, long variantId, Long rollId, long transferOrderId, String transferNumber,
            long fromLocationId, long toLocationId) {
    }

    public record ResolveRequest(@NotNull Integer version,
            @NotBlank @Pattern(regexp = "FOUND_AT_SOURCE|FOUND_AT_DESTINATION|WRITTEN_OFF|CARRIER_CLAIM|ACCEPTED") String resolution,
            @NotBlank @Size(max = 500) String note) {
    }
}

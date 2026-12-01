package com.tre.organization.master;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public final class MasterDtos {

    private MasterDtos() {
    }

    public record CreateReasonCodeRequest(
            @NotBlank @Pattern(regexp = "^(DISCOUNT|VOID|RETURN|ADJUSTMENT|WRITE_OFF|PO_CANCEL|QC_REJECT|VENDOR_RETURN)$") String reasonGroup,
            @NotBlank @Pattern(regexp = "^[A-Z][A-Z0-9_]{1,29}$") String code,
            @NotBlank @Size(max = 200) String description,
            Boolean requiresText) {
    }

    public record UpdateReasonCodeRequest(@NotBlank @Size(max = 200) String description, @NotNull Boolean requiresText,
            @NotNull Boolean active) {
    }

    public record ApprovalBand(
            @NotBlank @Pattern(regexp = "^[A-Z0-9-]{2,40}$") String ruleCode,
            @NotNull @DecimalMin("0.00") BigDecimal minAmount,
            BigDecimal maxAmount,
            @NotBlank @Pattern(regexp = "^[A-Z][A-Z_]{1,39}$") String approverRoleCode) {
    }

    /** Replaces the whole band set of a document type from the given date (bands must be contiguous from 0). */
    public record ReplaceApprovalRulesRequest(
            @NotNull LocalDate effectiveFrom,
            @NotEmpty @Size(max = 10) List<@Valid ApprovalBand> bands,
            @NotBlank @Size(max = 300) String reason) {
    }

    public record ApprovalResolution(String documentType, BigDecimal amount, LocalDate on, ApprovalRule matched,
            List<ApprovalRule> bands) {
    }

    public record UpsertTransferRouteRequest(
            @NotNull Long fromLocationId,
            @NotNull Long toLocationId,
            @NotNull Boolean allowed,
            @NotNull Boolean requiresHoApproval,
            @NotNull @Min(0) @Max(60) Integer expectedTransitDays) {
    }
}

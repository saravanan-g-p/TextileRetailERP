package com.tre.purchase.remote;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

@FeignClient(name = "organization-service", contextId = "organizationClient")
/** Dates are sent as ISO-8601 strings: Feign would otherwise format LocalDate with the JVM locale. */
public interface OrganizationClient {

    @GetMapping("/v1/approval-rules/resolve")
    ApprovalResolution resolveApproval(@RequestParam("documentType") String documentType,
            @RequestParam("amount") BigDecimal amount, @RequestParam("on") String isoDate);

    @GetMapping("/v1/periods/status")
    PeriodStatus periodStatus(@RequestParam("date") String isoDate);

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ApprovalBand(String ruleCode, BigDecimal minAmount, BigDecimal maxAmount, String approverRoleCode, int stepNo) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ApprovalResolution(String documentType, BigDecimal amount, LocalDate on, ApprovalBand matched,
            List<ApprovalBand> bands) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record PeriodStatus(LocalDate date, String fyCode, String periodStatus, boolean open) {
    }
}

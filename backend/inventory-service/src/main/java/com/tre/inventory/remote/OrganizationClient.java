package com.tre.inventory.remote;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

@FeignClient(name = "organization-service", contextId = "organizationClient")
public interface OrganizationClient {

    /** Effective route rule: explicit route row, else the BR-TRF-01 policy. */
    @GetMapping("/v1/transfer-routes/check")
    TransferRoute checkRoute(@RequestParam("fromLocationId") long fromLocationId, @RequestParam("toLocationId") long toLocationId);

    @JsonIgnoreProperties(ignoreUnknown = true)
    record TransferRoute(long fromLocationId, String fromCode, long toLocationId, String toCode, boolean allowed,
            boolean requiresHoApproval, int expectedTransitDays) {
    }
}

package com.tre.organization.setting;

import java.time.LocalDate;
import java.time.LocalDateTime;
import tools.jackson.databind.JsonNode;

/** status: PENDING (awaiting a second person), APPROVED. Rejected requests are deleted and kept in the audit log. */
public record SettingValueRow(long id, String settingKey, String scopeType, String scopeRef, JsonNode value,
        LocalDate effectiveFrom, LocalDate effectiveTo, String changeReason, String requestedBy, String approvedBy,
        LocalDateTime approvedAt, LocalDateTime createdAt, int version) {

    public String status() {
        return approvedBy == null ? "PENDING" : "APPROVED";
    }
}

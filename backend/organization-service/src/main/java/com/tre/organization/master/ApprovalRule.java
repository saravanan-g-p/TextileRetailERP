package com.tre.organization.master;

import java.math.BigDecimal;
import java.time.LocalDate;

/** A band matches when amount > minAmount (or minAmount = 0) and amount <= maxAmount (or no maximum). */
public record ApprovalRule(long id, String documentType, String ruleCode, BigDecimal minAmount, BigDecimal maxAmount,
        String approverRoleCode, int stepNo, LocalDate effectiveFrom, LocalDate effectiveTo, String businessRuleId, int version) {

    public boolean matches(BigDecimal amount) {
        boolean aboveMin = minAmount.signum() == 0 ? amount.signum() >= 0 : amount.compareTo(minAmount) > 0;
        return aboveMin && (maxAmount == null || amount.compareTo(maxAmount) <= 0);
    }
}

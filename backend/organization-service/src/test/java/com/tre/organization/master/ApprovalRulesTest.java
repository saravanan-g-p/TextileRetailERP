package com.tre.organization.master;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tre.commons.error.BusinessException;
import com.tre.organization.master.MasterDtos.ApprovalBand;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class ApprovalRulesTest {

    private static ApprovalRule rule(String min, String max) {
        return new ApprovalRule(1, "PURCHASE_ORDER", "B", new BigDecimal(min), max == null ? null : new BigDecimal(max), "R", 1,
                LocalDate.of(2000, 1, 1), null, "BR-APR-01", 0);
    }

    @Test
    void bandBoundariesAreInclusiveAtTheTop() {
        ApprovalRule band1 = rule("0", "50000");
        ApprovalRule band2 = rule("50000", "500000");
        ApprovalRule band3 = rule("500000", null);
        assertTrue(band1.matches(new BigDecimal("0")));
        assertTrue(band1.matches(new BigDecimal("50000.00")));
        assertFalse(band2.matches(new BigDecimal("50000.00")));
        assertTrue(band2.matches(new BigDecimal("50000.01")));
        assertTrue(band2.matches(new BigDecimal("500000")));
        assertTrue(band3.matches(new BigDecimal("500000.01")));
        assertFalse(band1.matches(new BigDecimal("-1")));
    }

    private static ApprovalBand band(String code, String min, String max) {
        return new ApprovalBand(code, new BigDecimal(min), max == null ? null : new BigDecimal(max), "ROLE");
    }

    @Test
    void acceptsContiguousBands() {
        assertDoesNotThrow(() -> ApprovalRuleService.validateContiguous(List.of(
                band("B2", "50000", "500000"), band("B1", "0", "50000"), band("B3", "500000", null))));
    }

    @Test
    void rejectsGapsOverlapsAndOpenMiddle() {
        assertEquals("ORG-422-RULE-BANDS", assertThrows(BusinessException.class, () -> ApprovalRuleService.validateContiguous(
                List.of(band("B1", "0", "50000"), band("B2", "60000", null)))).getCode());
        assertThrows(BusinessException.class, () -> ApprovalRuleService.validateContiguous(
                List.of(band("B1", "100", "50000"), band("B2", "50000", null))));
        assertThrows(BusinessException.class, () -> ApprovalRuleService.validateContiguous(
                List.of(band("B1", "0", null), band("B2", "50000", null))));
        assertThrows(BusinessException.class, () -> ApprovalRuleService.validateContiguous(
                List.of(band("B1", "0", "50000"), band("B2", "50000", "90000"))));
        assertThrows(BusinessException.class, () -> ApprovalRuleService.validateContiguous(
                List.of(band("B1", "0", "50000"), band("B1", "50000", null))));
    }
}

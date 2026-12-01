package com.tre.purchase.order;

import static org.assertj.core.api.Assertions.assertThat;

import com.tre.purchase.remote.OrganizationClient.ApprovalBand;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ApprovalQualificationTest {

    private static final List<ApprovalBand> BANDS = List.of(
            new ApprovalBand("PO-BAND-1", new BigDecimal("0"), new BigDecimal("50000"), "HO_PURCHASE_EXEC", 1),
            new ApprovalBand("PO-BAND-2", new BigDecimal("50000"), new BigDecimal("500000"), "HO_PURCHASE_MANAGER", 1),
            new ApprovalBand("PO-BAND-3", new BigDecimal("500000"), null, "DIRECTOR", 1));

    @Test
    void bandRoleQualifies() {
        assertThat(OrderService.qualifies(Set.of("HO_PURCHASE_MANAGER"), "HO_PURCHASE_MANAGER", "PO-BAND-2", BANDS)).isTrue();
    }

    @Test
    void higherBandRoleQualifies() {
        assertThat(OrderService.qualifies(Set.of("DIRECTOR"), "HO_PURCHASE_EXEC", "PO-BAND-1", BANDS)).isTrue();
        assertThat(OrderService.qualifies(Set.of("DIRECTOR"), "HO_PURCHASE_MANAGER", "PO-BAND-2", BANDS)).isTrue();
    }

    @Test
    void lowerBandRoleDoesNot() {
        assertThat(OrderService.qualifies(Set.of("HO_PURCHASE_EXEC"), "HO_PURCHASE_MANAGER", "PO-BAND-2", BANDS)).isFalse();
        assertThat(OrderService.qualifies(Set.of("HO_PURCHASE_MANAGER"), "DIRECTOR", "PO-BAND-3", BANDS)).isFalse();
    }
}

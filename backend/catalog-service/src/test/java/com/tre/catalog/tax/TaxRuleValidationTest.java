package com.tre.catalog.tax;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.tre.catalog.tax.TaxDtos.SlabInput;
import com.tre.commons.error.BusinessException;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Rates below are test inputs only; real rates are entered and verified by the tax reviewer (BR-TAX-03). */
class TaxRuleValidationTest {

    private static SlabInput slab(String min, String max, String rate) {
        return new SlabInput(new BigDecimal(min), max == null ? null : new BigDecimal(max), new BigDecimal(rate), BigDecimal.ZERO);
    }

    @Test
    void continuousSlabsAreAccepted() {
        var set = TaxRuleService.validate("6205", "PER_UNIT_TAXABLE_VALUE",
                List.of(slab("0", "2500.00", "5"), slab("2500.01", null, "18")));
        assertEquals(2, set.slabs().size());
    }

    @Test
    void holeBetweenSlabsIsRejected() {
        var e = assertThrows(BusinessException.class, () -> TaxRuleService.validate("6205", "PER_UNIT_TAXABLE_VALUE",
                List.of(slab("0", "2500.00", "5"), slab("2600.00", null, "18"))));
        assertEquals("CAT-422-TAX-SLABS", e.getCode());
    }

    @Test
    void closedLastSlabIsRejected() {
        assertThrows(BusinessException.class, () -> TaxRuleService.validate("6205", "PER_UNIT_TAXABLE_VALUE",
                List.of(slab("0", "2500.00", "5"), slab("2500.01", "9999.99", "18"))));
    }

    @Test
    void flatRuleNeedsOneOpenSlab() {
        assertEquals(1, TaxRuleService.validate("5208", "NONE", List.of(slab("0", null, "5"))).slabs().size());
        assertThrows(BusinessException.class, () -> TaxRuleService.validate("5208", "NONE",
                List.of(slab("0", "100.00", "5"), slab("100.01", null, "12"))));
    }
}

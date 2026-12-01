package com.tre.catalog.product;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.tre.commons.error.BusinessException;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class TrackingRulesTest {

    private static final BigDecimal HALF = new BigDecimal("0.500");
    private static final BigDecimal TENTH = new BigDecimal("0.100");

    @Test
    void rollFabricInMetersWithCutRules() {
        assertDoesNotThrow(() -> ProductService.validateTracking("ROLL", "MTR", 3, HALF, TENTH, null, "FABRIC"));
    }

    @Test
    void rollRulesAreEnforced() {
        assertEquals("CAT-422-ROLL-UOM", code(() -> ProductService.validateTracking("ROLL", "PCS", 0, HALF, TENTH, null, "FABRIC")));
        assertEquals("CAT-422-ROLL-SETTINGS", code(() -> ProductService.validateTracking("ROLL", "MTR", 3, null, TENTH, null, "FABRIC")));
        assertEquals("CAT-422-ROLL-SETTINGS", code(() -> ProductService.validateTracking("ROLL", "MTR", 3,
                new BigDecimal("0.550"), new BigDecimal("0.250"), null, "FABRIC")));
        assertEquals("CAT-422-ROLL-SIZE", code(() -> ProductService.validateTracking("ROLL", "MTR", 3, HALF, TENTH, 1L, "FABRIC")));
        assertEquals("CAT-422-ROLL-CLASS", code(() -> ProductService.validateTracking("ROLL", "MTR", 3, HALF, TENTH, null, "SAREE")));
    }

    @Test
    void piecesNeedWholeUnitsAndNoCutRules() {
        assertDoesNotThrow(() -> ProductService.validateTracking("PIECE", "PCS", 0, null, null, 3L, "READYMADE"));
        assertEquals("CAT-422-PIECE-UOM", code(() -> ProductService.validateTracking("PIECE", "MTR", 3, null, null, null, "SAREE")));
        assertEquals("CAT-422-PIECE-CUT", code(() -> ProductService.validateTracking("PIECE", "PCS", 0, HALF, TENTH, null, "SAREE")));
    }

    private static String code(Runnable r) {
        return assertThrows(BusinessException.class, r::run).getCode();
    }
}

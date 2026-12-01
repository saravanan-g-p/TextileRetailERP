package com.tre.catalog.product;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class Ean13Test {

    @Test
    void knownGs1Example() {
        // GS1 worked example: 400638133393 -> check digit 1
        assertEquals(1, Ean13.checkDigit("400638133393"));
        assertTrue(Ean13.isValid("4006381333931"));
        assertFalse(Ean13.isValid("4006381333932"));
    }

    @Test
    void internalCodesUseRestrictedPrefixAndAreValid() {
        String code = Ean13.internal("20", 42);
        assertEquals(13, code.length());
        assertTrue(code.startsWith("200000000042"));
        assertTrue(Ean13.isValid(code));
    }
}

package com.tre.commons.gst;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class GstinTest {

    @Test
    void acceptsPublishedSampleGstin() {
        // Sample GSTIN used in GSTN documentation and e-invoice examples.
        assertTrue(Gstin.isValid("27AAPFU0939F1ZV"));
        assertEquals("27", Gstin.stateCode("27AAPFU0939F1ZV"));
        assertEquals("AAPFU0939F", Gstin.pan("27AAPFU0939F1ZV"));
    }

    @Test
    void rejectsWrongCheckCharacter() {
        assertTrue(Gstin.hasValidFormat("27AAPFU0939F1ZA"));
        assertFalse(Gstin.isValid("27AAPFU0939F1ZA"));
    }

    @Test
    void rejectsSingleTypo() {
        assertFalse(Gstin.isValid("27AAPFU0938F1ZV"));
    }

    @Test
    void rejectsBadFormat() {
        assertFalse(Gstin.isValid("27aapfu0939f1zv"));
        assertFalse(Gstin.isValid("27AAPFU0939F1YV"));
        assertFalse(Gstin.isValid("27AAPFU0939F0ZV"));
        assertFalse(Gstin.isValid(null));
    }

    @Test
    void generatedCheckCharacterRoundTrips() {
        String first14 = "33ABCDE1234F1Z";
        String gstin = first14 + Gstin.checkCharacter(first14);
        assertTrue(Gstin.isValid(gstin));
    }
}

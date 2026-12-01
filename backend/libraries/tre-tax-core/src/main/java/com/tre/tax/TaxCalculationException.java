package com.tre.tax;

/** Raised when a line cannot be taxed under the configured policy. {@code code} is a stable business error code. */
public class TaxCalculationException extends RuntimeException {

    public static final String SLAB_GAP = "TAX-422-SLAB-GAP";
    public static final String NO_SLAB = "TAX-422-NO-SLAB";

    private final String code;
    private final String lineRef;

    public TaxCalculationException(String code, String lineRef, String message) {
        super(message);
        this.code = code;
        this.lineRef = lineRef;
    }

    public String getCode() {
        return code;
    }

    public String getLineRef() {
        return lineRef;
    }
}

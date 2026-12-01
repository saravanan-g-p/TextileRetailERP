package com.tre.tax;

/** Whether the line amount given to the calculator already contains GST (BR-TAX-05, BR-TAX-06). */
public enum PriceMode {
    /** Amount includes GST; taxable value is back-calculated (POS default). */
    INCLUSIVE,
    /** Amount is the taxable value; GST is added (purchase default). */
    EXCLUSIVE
}

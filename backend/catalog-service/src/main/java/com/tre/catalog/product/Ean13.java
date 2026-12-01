package com.tre.catalog.product;

/** GS1 EAN-13 check digit; internal codes use a restricted-circulation prefix (20 to 29) so they never clash with brands. */
public final class Ean13 {

    private Ean13() {
    }

    public static int checkDigit(String first12) {
        int sum = 0;
        for (int i = 0; i < 12; i++) {
            int d = first12.charAt(i) - '0';
            sum += (i % 2 == 0) ? d : d * 3;
        }
        return (10 - sum % 10) % 10;
    }

    public static boolean isValid(String code) {
        return code != null && code.matches("^[0-9]{13}$") && checkDigit(code.substring(0, 12)) == code.charAt(12) - '0';
    }

    /** prefix (2 digits) + 10-digit zero-padded id + check digit. Ids up to 9,999,999,999 fit. */
    public static String internal(String prefix, long id) {
        String first12 = prefix + String.format("%010d", id);
        return first12 + checkDigit(first12);
    }
}

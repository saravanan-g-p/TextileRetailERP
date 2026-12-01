package com.tre.commons.gst;

import java.util.regex.Pattern;

/**
 * GSTIN structure: 2-digit state code, 10-character PAN, entity number, 'Z', check character.
 * The check character uses the published GSTN mod-36 algorithm, so a typo is caught before it reaches an invoice.
 */
public final class Gstin {

    private static final String CHARS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final Pattern FORMAT = Pattern.compile("^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$");

    private Gstin() {
    }

    public static boolean hasValidFormat(String gstin) {
        return gstin != null && FORMAT.matcher(gstin).matches();
    }

    public static char checkCharacter(String first14) {
        int sum = 0;
        for (int i = 0; i < 14; i++) {
            int value = CHARS.indexOf(first14.charAt(i));
            int product = value * (i % 2 == 0 ? 1 : 2);
            sum += product / 36 + product % 36;
        }
        return CHARS.charAt((36 - sum % 36) % 36);
    }

    public static boolean isValid(String gstin) {
        return hasValidFormat(gstin) && checkCharacter(gstin.substring(0, 14)) == gstin.charAt(14);
    }

    public static String stateCode(String gstin) {
        return gstin.substring(0, 2);
    }

    public static String pan(String gstin) {
        return gstin.substring(2, 12);
    }
}

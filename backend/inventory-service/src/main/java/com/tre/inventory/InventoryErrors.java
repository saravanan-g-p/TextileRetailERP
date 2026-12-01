package com.tre.inventory;

import com.tre.commons.error.BusinessException;

public final class InventoryErrors {

    private InventoryErrors() {
    }

    public static BusinessException stale(String what) {
        return BusinessException.conflict("GEN-409-STALE", what + " was changed by someone else. Reload it and apply your change again.");
    }

    public static void requireUpdated(int rows, String what) {
        if (rows == 0) {
            throw stale(what);
        }
    }

    public static String trim(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}

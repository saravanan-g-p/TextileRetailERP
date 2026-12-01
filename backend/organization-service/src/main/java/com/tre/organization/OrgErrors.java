package com.tre.organization;

import com.tre.commons.error.BusinessException;

/** Shared error helpers; codes follow SERVICE-HTTP-REASON (api-design conventions). */
public final class OrgErrors {

    private OrgErrors() {
    }

    public static BusinessException stale(String what) {
        return BusinessException.conflict("GEN-409-STALE",
                what + " was changed by someone else. Reload it and apply your change again.");
    }

    /** Fails with a stale-version conflict when an optimistic UPDATE touched no row. */
    public static void requireUpdated(int rows, String what) {
        if (rows == 0) {
            throw stale(what);
        }
    }
}

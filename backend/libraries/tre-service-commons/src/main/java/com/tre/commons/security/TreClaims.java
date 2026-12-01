package com.tre.commons.security;

/** JWT claim names issued by identity-service (architecture 05 section 3). */
public final class TreClaims {
    public static final String ROLES = "roles";
    public static final String PERMISSIONS = "perms";
    /** Allowed location ids, or the single value "*" for organization-wide roles. */
    public static final String LOCATIONS = "loc";
    public static final String ORGANIZATION = "org";
    public static final String NAME = "name";
    public static final String AUDIENCE = "tre-api";
    public static final String ALL_LOCATIONS = "*";

    private TreClaims() {
    }
}

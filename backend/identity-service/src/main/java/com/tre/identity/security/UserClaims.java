package com.tre.identity.security;

import java.util.List;

/**
 * What goes into the tokens for a user. {@code locations} holds location ids as strings, or the
 * single value "*" when the user has any organization-wide role (DEC-T35).
 */
public record UserClaims(long userId, String username, String displayName, List<String> roles, List<String> permissions,
        List<String> locations, Long defaultLocationId) {
}

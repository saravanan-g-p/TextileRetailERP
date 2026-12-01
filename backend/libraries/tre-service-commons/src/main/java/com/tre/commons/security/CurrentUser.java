package com.tre.commons.security;

import com.tre.commons.error.BusinessException;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * The caller, from the validated JWT. Location scope rule (architecture 05 section 4): a user may
 * act on a location only if its id is in the {@code loc} claim, or the claim is "*".
 */
public final class CurrentUser {

    public static final String SYSTEM = "system";

    private CurrentUser() {
    }

    public static String id() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            return SYSTEM;
        }
        return auth.getName();
    }

    public static boolean isUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth instanceof JwtAuthenticationToken jwt && !jwt.getToken().getClaims().containsKey("client_only");
    }

    public static String displayName() {
        Jwt jwt = jwt();
        if (jwt == null) {
            return SYSTEM;
        }
        String name = jwt.getClaimAsString(TreClaims.NAME);
        return name == null ? jwt.getSubject() : name;
    }

    public static Set<String> authorities() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) {
            return Set.of();
        }
        return auth.getAuthorities().stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
    }

    public static boolean has(String authority) {
        return authorities().contains(authority);
    }

    public static List<String> roles() {
        Jwt jwt = jwt();
        return jwt == null ? List.of() : TreJwtAuthenticationConverter.list(jwt, TreClaims.ROLES);
    }

    /** True when the token carries "*" (organization-wide scope). */
    public static boolean allLocations() {
        Jwt jwt = jwt();
        return jwt != null && TreJwtAuthenticationConverter.list(jwt, TreClaims.LOCATIONS).contains(TreClaims.ALL_LOCATIONS);
    }

    /** Allowed location ids; empty when {@link #allLocations()} is true or the token has none. */
    public static Set<Long> locationIds() {
        Jwt jwt = jwt();
        if (jwt == null) {
            return Set.of();
        }
        return TreJwtAuthenticationConverter.list(jwt, TreClaims.LOCATIONS).stream()
                .filter(s -> !TreClaims.ALL_LOCATIONS.equals(s))
                .map(String::trim)
                .map(Long::valueOf)
                .collect(Collectors.toUnmodifiableSet());
    }

    public static boolean canAccessLocation(Long locationId) {
        return locationId != null && (allLocations() || locationIds().contains(locationId));
    }

    /** Throws 403 {@code SEC-403-LOCATION} unless the caller's scope includes the location. */
    public static void requireLocation(Long locationId) {
        if (!canAccessLocation(locationId)) {
            throw BusinessException.forbidden("SEC-403-LOCATION",
                    "You are not allowed to work on location " + locationId + ".");
        }
    }

    /** For list queries: null means "all locations"; otherwise the ids to filter by (never fetch-all-then-filter). */
    public static Collection<Long> locationFilter() {
        return allLocations() ? null : locationIds();
    }

    /** BR-APR-02 separation of duties: the approver must not be the creator. */
    public static void requireDifferentFrom(String otherUserId, String code, String message) {
        if (id().equals(otherUserId)) {
            throw BusinessException.forbidden(code, message);
        }
    }

    private static Jwt jwt() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth instanceof JwtAuthenticationToken t ? t.getToken() : null;
    }
}

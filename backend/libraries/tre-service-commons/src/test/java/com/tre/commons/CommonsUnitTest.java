package com.tre.commons;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tre.commons.error.BusinessException;
import com.tre.commons.error.ConstraintMessages;
import com.tre.commons.security.CurrentUser;
import com.tre.commons.security.TreJwtAuthenticationConverter;
import com.tre.commons.time.BusinessClock;
import com.tre.commons.web.CorrelationId;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

class CommonsUnitTest {

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void login(Object loc, List<String> perms) {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("u-1").claim("perms", perms)
                .claim("roles", List.of("CASHIER")).claim("loc", loc).build();
        SecurityContextHolder.getContext().setAuthentication(new TreJwtAuthenticationConverter().convert(jwt));
    }

    @Test
    void financial_year_code_switches_on_first_april_in_ist() {
        assertThat(BusinessClock.fyCode(LocalDate.of(2026, 3, 31))).isEqualTo("2526");
        assertThat(BusinessClock.fyCode(LocalDate.of(2026, 4, 1))).isEqualTo("2627");
        assertThat(BusinessClock.fyCode(LocalDate.of(2099, 12, 31))).isEqualTo("9900");
        // 31 Mar 2027 19:00 UTC is already 1 Apr 2027 in India
        BusinessClock clock = new BusinessClock(Clock.fixed(Instant.parse("2027-03-31T19:00:00Z"), ZoneOffset.UTC));
        assertThat(clock.businessDate()).isEqualTo(LocalDate.of(2027, 4, 1));
        assertThat(clock.fyCode()).isEqualTo("2728");
    }

    @Test
    void correlation_id_rejects_malformed_input() {
        assertThat(CorrelationId.accept("abc-12345678")).isEqualTo("abc-12345678");
        assertThat(CorrelationId.accept("bad id with spaces")).hasSize(36);
        assertThat(CorrelationId.accept("x\r\nInjected: 1")).hasSize(36);
        assertThat(CorrelationId.accept(null)).hasSize(36);
    }

    @Test
    void jwt_permissions_become_authorities_and_location_scope_is_enforced() {
        login(List.of("3", "4"), List.of("SALES_BILL_CREATE"));
        assertThat(CurrentUser.id()).isEqualTo("u-1");
        assertThat(CurrentUser.has("SALES_BILL_CREATE")).isTrue();
        assertThat(CurrentUser.has("ROLE_CASHIER")).isTrue();
        assertThat(CurrentUser.canAccessLocation(3L)).isTrue();
        assertThat(CurrentUser.canAccessLocation(5L)).isFalse();
        assertThat(CurrentUser.locationFilter()).containsExactlyInAnyOrder(3L, 4L);
        assertThatThrownBy(() -> CurrentUser.requireLocation(5L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode()).isEqualTo("SEC-403-LOCATION");
    }

    @Test
    void organization_wide_scope() {
        login(List.of("*"), List.of());
        assertThat(CurrentUser.allLocations()).isTrue();
        assertThat(CurrentUser.canAccessLocation(99L)).isTrue();
        assertThat(CurrentUser.locationFilter()).isNull();
    }

    @Test
    void no_authentication_means_system_actor_and_no_locations() {
        assertThat(CurrentUser.id()).isEqualTo("system");
        assertThat(CurrentUser.canAccessLocation(1L)).isFalse();
    }

    @Test
    void separation_of_duties_check() {
        login(List.of("*"), List.of());
        assertThatThrownBy(() -> CurrentUser.requireDifferentFrom("u-1", "PUR-403-SELF-APPROVAL", "no"))
                .isInstanceOf(BusinessException.class);
        CurrentUser.requireDifferentFrom("u-2", "PUR-403-SELF-APPROVAL", "no");
    }

    @Test
    void constraint_names_map_to_codes_case_insensitively() {
        ConstraintMessages m = ConstraintMessages.of(Map.of("uk_stock_ledger_source",
                new ConstraintMessages.Entry("INV-409-DUPLICATE-POSTING", "Already posted")));
        assertThat(m.find("Duplicate entry 'x' for key 'stock_ledger.UK_STOCK_LEDGER_SOURCE'").code())
                .isEqualTo("INV-409-DUPLICATE-POSTING");
        assertThat(m.find("something else")).isNull();
    }
}

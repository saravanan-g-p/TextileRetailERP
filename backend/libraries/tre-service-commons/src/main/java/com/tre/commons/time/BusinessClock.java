package com.tre.commons.time;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

/**
 * Time rules (database-design/01 section 3): timestamps in UTC, business dates in Asia/Kolkata
 * (BR-ORG-02). Financial year code: FY 2026-27 -> "2627" (April to March).
 */
public class BusinessClock {

    public static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");

    private final Clock clock;

    public BusinessClock(Clock clock) {
        this.clock = clock;
    }

    public Instant now() {
        return clock.instant();
    }

    public LocalDateTime nowUtc() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    public LocalDate businessDate() {
        return LocalDate.ofInstant(clock.instant(), BUSINESS_ZONE);
    }

    public String fyCode() {
        return fyCode(businessDate());
    }

    public static String fyCode(LocalDate date) {
        int startYear = date.getMonthValue() >= 4 ? date.getYear() : date.getYear() - 1;
        return String.format("%02d%02d", startYear % 100, (startYear + 1) % 100);
    }
}

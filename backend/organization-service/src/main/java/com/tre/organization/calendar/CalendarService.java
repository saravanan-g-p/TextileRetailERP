package com.tre.organization.calendar;

import static com.tre.organization.OrgErrors.requireUpdated;

import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.security.CurrentUser;
import com.tre.commons.time.BusinessClock;
import com.tre.organization.calendar.CalendarDtos.FinancialYearResponse;
import com.tre.organization.calendar.CalendarDtos.PeriodStatusResponse;
import com.tre.organization.event.OrgEvents;
import com.tre.organization.organization.OrganizationService;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Financial years (1 April to 31 March, BR-ORG-04) and monthly period locks (BR-ORG-05).
 * Periods close in order and only after they end; only the latest closed period of an open year can be reopened,
 * with a reason that is audited. Posting services read the period status from their event copy.
 */
@Service
public class CalendarService {

    private static final String FY_COLUMNS = "id, organization_id, fy_code, label, start_date, end_date, status, closed_at,"
            + " closed_by, version";
    private static final String PERIOD_COLUMNS = "id, financial_year_id, period_no, start_date, end_date, status, closed_at,"
            + " closed_by, version";

    private final JdbcClient jdbc;
    private final AuditWriter audit;
    private final OrgEvents events;
    private final OrganizationService organization;
    private final BusinessClock clock;

    CalendarService(JdbcClient jdbc, AuditWriter audit, OrgEvents events, OrganizationService organization, BusinessClock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.events = events;
        this.organization = organization;
        this.clock = clock;
    }

    public List<FinancialYearResponse> list() {
        return jdbc.sql("SELECT " + FY_COLUMNS + " FROM financial_year ORDER BY start_date DESC").query(FinancialYearRow.class)
                .list().stream().map(fy -> new FinancialYearResponse(fy, periods(fy.id()))).toList();
    }

    public FinancialYearResponse get(long id) {
        FinancialYearRow fy = year(id);
        return new FinancialYearResponse(fy, periods(id));
    }

    @Transactional
    public FinancialYearResponse create(int startYear) {
        long orgId = organization.require().id();
        LocalDate start = LocalDate.of(startYear, 4, 1);
        LocalDate end = start.plusYears(1).minusDays(1);
        LocalDate lastEnd = jdbc.sql("SELECT MAX(end_date) FROM financial_year").query(LocalDate.class).optional().orElse(null);
        if (lastEnd != null && !start.equals(lastEnd.plusDays(1))) {
            throw BusinessException.unprocessable("ORG-422-FY-SEQUENCE",
                    "Financial years must follow each other without gaps. The next year must start on " + lastEnd.plusDays(1) + ".");
        }
        if (start.isAfter(clock.businessDate().plusYears(1))) {
            throw BusinessException.unprocessable("ORG-422-FY-FUTURE", "A financial year can be created at most one year ahead.");
        }
        String fyCode = BusinessClock.fyCode(start);
        String label = startYear + "-" + String.format("%02d", (startYear + 1) % 100);
        var keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO financial_year (organization_id, fy_code, label, start_date, end_date, created_by) VALUES (?,?,?,?,?,?)")
                .params(orgId, fyCode, label, start, end, CurrentUser.id()).update(keys);
        long fyId = keys.getKey().longValue();
        for (int no = 1; no <= 12; no++) {
            LocalDate ps = start.plusMonths(no - 1);
            LocalDate pe = ps.plusMonths(1).minusDays(1);
            jdbc.sql("INSERT INTO accounting_period (financial_year_id, period_no, start_date, end_date) VALUES (?,?,?,?)")
                    .params(fyId, no, ps, pe).update();
        }
        FinancialYearRow fy = year(fyId);
        periods(fyId).forEach(p -> events.periodChanged(fy.fyCode(), fy.status(), p));
        audit.record("FINANCIAL_YEAR_CREATED", "financial_year", fyId, null, null, null, Map.of("fyCode", fyCode));
        return get(fyId);
    }

    @Transactional
    public FinancialYearResponse closePeriod(long fyId, int periodNo, int version, String reason) {
        FinancialYearRow fy = year(fyId);
        PeriodRow p = period(fyId, periodNo);
        if (!"OPEN".equals(p.status())) {
            throw BusinessException.unprocessable("ORG-422-PERIOD-CLOSED", "Period " + periodNo + " of " + fy.label() + " is already closed.");
        }
        if (!p.endDate().isBefore(clock.businessDate())) {
            throw BusinessException.unprocessable("ORG-422-PERIOD-NOT-ENDED",
                    "Period " + periodNo + " ends on " + p.endDate() + " and cannot be closed before it is over.");
        }
        boolean earlierOpen = periods(fyId).stream().anyMatch(o -> o.periodNo() < periodNo && "OPEN".equals(o.status()))
                || (periodNo == 1 && previousYearHasOpenPeriods(fy));
        if (earlierOpen) {
            throw BusinessException.unprocessable("ORG-422-PERIOD-ORDER", "Close the earlier periods first.");
        }
        int rows = jdbc.sql("UPDATE accounting_period SET status='CLOSED', closed_at=?, closed_by=?, version=version+1"
                        + " WHERE id=? AND version=?")
                .params(LocalDateTime.now(java.time.ZoneOffset.UTC), CurrentUser.id(), p.id(), version).update();
        requireUpdated(rows, "Period " + periodNo);
        events.periodChanged(fy.fyCode(), fy.status(), period(fyId, periodNo));
        audit.record("PERIOD_CLOSED", "accounting_period", p.id(), null, null, reason,
                Map.of("fyCode", fy.fyCode(), "periodNo", periodNo));
        return get(fyId);
    }

    @Transactional
    public FinancialYearResponse reopenPeriod(long fyId, int periodNo, int version, String reason) {
        FinancialYearRow fy = year(fyId);
        if (!"OPEN".equals(fy.status())) {
            throw BusinessException.unprocessable("ORG-422-FY-CLOSED", "Financial year " + fy.label() + " is closed; its periods cannot be reopened.");
        }
        PeriodRow p = period(fyId, periodNo);
        if (!"CLOSED".equals(p.status())) {
            throw BusinessException.unprocessable("ORG-422-PERIOD-OPEN", "Period " + periodNo + " is already open.");
        }
        boolean laterClosed = periods(fyId).stream().anyMatch(o -> o.periodNo() > periodNo && "CLOSED".equals(o.status()));
        if (laterClosed) {
            throw BusinessException.unprocessable("ORG-422-PERIOD-ORDER", "Only the latest closed period can be reopened.");
        }
        int rows = jdbc.sql("UPDATE accounting_period SET status='OPEN', closed_at=NULL, closed_by=NULL, version=version+1"
                        + " WHERE id=? AND version=?")
                .params(p.id(), version).update();
        requireUpdated(rows, "Period " + periodNo);
        events.periodChanged(fy.fyCode(), fy.status(), period(fyId, periodNo));
        audit.record("PERIOD_REOPENED", "accounting_period", p.id(), null, null, reason,
                Map.of("fyCode", fy.fyCode(), "periodNo", periodNo));
        return get(fyId);
    }

    /** A year closes only when all twelve periods are closed; closing is final in R1. */
    @Transactional
    public FinancialYearResponse closeYear(long fyId, int version, String reason) {
        FinancialYearRow fy = year(fyId);
        if (!"OPEN".equals(fy.status())) {
            throw BusinessException.unprocessable("ORG-422-FY-CLOSED", "Financial year " + fy.label() + " is already closed.");
        }
        if (periods(fyId).stream().anyMatch(p -> "OPEN".equals(p.status()))) {
            throw BusinessException.unprocessable("ORG-422-FY-OPEN-PERIODS", "Close all twelve periods before closing the year.");
        }
        int rows = jdbc.sql("UPDATE financial_year SET status='CLOSED', closed_at=?, closed_by=?, version=version+1 WHERE id=? AND version=?")
                .params(LocalDateTime.now(java.time.ZoneOffset.UTC), CurrentUser.id(), fyId, version).update();
        requireUpdated(rows, "Financial year " + fy.label());
        FinancialYearRow closed = year(fyId);
        periods(fyId).forEach(p -> events.periodChanged(closed.fyCode(), closed.status(), p));
        audit.record("FINANCIAL_YEAR_CLOSED", "financial_year", fyId, null, null, reason, Map.of("fyCode", fy.fyCode()));
        return get(fyId);
    }

    public PeriodStatusResponse statusOn(LocalDate date) {
        FinancialYearRow fy = jdbc.sql("SELECT " + FY_COLUMNS + " FROM financial_year WHERE ? BETWEEN start_date AND end_date")
                .param(date).query(FinancialYearRow.class).optional()
                .orElseThrow(() -> BusinessException.notFound("ORG-404-NO-FY", "No financial year covers " + date + "."));
        PeriodRow p = jdbc.sql("SELECT " + PERIOD_COLUMNS + " FROM accounting_period WHERE financial_year_id=? AND ? BETWEEN"
                        + " start_date AND end_date").params(fy.id(), date).query(PeriodRow.class).single();
        return new PeriodStatusResponse(date, fy.fyCode(), fy.status(), p.periodNo(), p.status(),
                "OPEN".equals(fy.status()) && "OPEN".equals(p.status()));
    }

    @Transactional
    public int republishAll() {
        int n = 0;
        for (FinancialYearRow fy : jdbc.sql("SELECT " + FY_COLUMNS + " FROM financial_year").query(FinancialYearRow.class).list()) {
            for (PeriodRow p : periods(fy.id())) {
                events.periodChanged(fy.fyCode(), fy.status(), p);
                n++;
            }
        }
        return n;
    }

    private boolean previousYearHasOpenPeriods(FinancialYearRow fy) {
        return jdbc.sql("SELECT COUNT(*) FROM accounting_period p JOIN financial_year y ON y.id = p.financial_year_id"
                        + " WHERE y.end_date < ? AND p.status = 'OPEN'").param(fy.startDate()).query(Integer.class).single() > 0;
    }

    private FinancialYearRow year(long id) {
        return jdbc.sql("SELECT " + FY_COLUMNS + " FROM financial_year WHERE id=?").param(id).query(FinancialYearRow.class).optional()
                .orElseThrow(() -> BusinessException.notFound("ORG-404-FY", "Financial year " + id + " was not found."));
    }

    private PeriodRow period(long fyId, int no) {
        return jdbc.sql("SELECT " + PERIOD_COLUMNS + " FROM accounting_period WHERE financial_year_id=? AND period_no=?")
                .params(fyId, no).query(PeriodRow.class).optional()
                .orElseThrow(() -> BusinessException.notFound("ORG-404-PERIOD", "Period " + no + " was not found."));
    }

    private List<PeriodRow> periods(long fyId) {
        return jdbc.sql("SELECT " + PERIOD_COLUMNS + " FROM accounting_period WHERE financial_year_id=? ORDER BY period_no")
                .param(fyId).query(PeriodRow.class).list();
    }
}

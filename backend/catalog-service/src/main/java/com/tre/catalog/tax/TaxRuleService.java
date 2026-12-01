package com.tre.catalog.tax;

import com.tre.catalog.event.CatalogEvents;
import com.tre.catalog.tax.TaxDtos.CreateHsnRequest;
import com.tre.catalog.tax.TaxDtos.Hsn;
import com.tre.catalog.tax.TaxDtos.ReplaceTaxRulesRequest;
import com.tre.catalog.tax.TaxDtos.SlabInput;
import com.tre.catalog.tax.TaxDtos.TaxRuleRow;
import com.tre.catalog.tax.TaxDtos.TaxRuleSetView;
import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.security.CurrentUser;
import com.tre.commons.time.BusinessClock;
import com.tre.tax.TaxRuleSet;
import com.tre.tax.TaxSlab;
import com.tre.tax.ValueBasis;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * HSN codes and their effective-dated GST rule sets. No rate exists anywhere else in the system (BR-TAX-03):
 * a product cannot be activated or priced for sale without a rule set effective that day.
 */
@Service
public class TaxRuleService {

    private static final BigDecimal PAISA = new BigDecimal("0.01");
    private static final String RULE_COLUMNS = "r.id, h.code AS hsn_code, r.effective_from, r.effective_to, r.value_basis,"
            + " r.slab_min, r.slab_max, r.gst_rate, r.cess_rate, r.notification_ref, r.verified_by, r.version";

    private final JdbcClient jdbc;
    private final AuditWriter audit;
    private final CatalogEvents events;
    private final BusinessClock clock;

    TaxRuleService(JdbcClient jdbc, AuditWriter audit, CatalogEvents events, BusinessClock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.events = events;
        this.clock = clock;
    }

    public List<Hsn> hsnCodes(String q) {
        return jdbc.sql("SELECT id, code, description FROM hsn_code WHERE (:q IS NULL OR code LIKE CONCAT(:q, '%')"
                        + " OR description LIKE CONCAT('%', :q, '%')) ORDER BY code LIMIT 200")
                .param("q", q == null || q.isBlank() ? null : q.strip()).query(Hsn.class).list();
    }

    public Hsn hsn(String code) {
        return jdbc.sql("SELECT id, code, description FROM hsn_code WHERE code=?").param(code).query(Hsn.class).optional()
                .orElseThrow(() -> BusinessException.notFound("CAT-404-HSN", "HSN " + code + " was not found."));
    }

    public Hsn hsn(long id) {
        return jdbc.sql("SELECT id, code, description FROM hsn_code WHERE id=?").param(id).query(Hsn.class).optional()
                .orElseThrow(() -> BusinessException.notFound("CAT-404-HSN", "HSN " + id + " was not found."));
    }

    @Transactional
    public Hsn createHsn(CreateHsnRequest r) {
        var keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO hsn_code (code, description) VALUES (?,?)").params(r.code(), r.description().strip()).update(keys);
        audit.record("HSN_CREATED", "hsn_code", r.code(), null);
        return hsn(keys.getKey().longValue());
    }

    public List<TaxRuleSetView> ruleSets(String hsnCode) {
        Hsn h = hsn(hsnCode);
        List<TaxRuleRow> rows = jdbc.sql("SELECT " + RULE_COLUMNS + " FROM tax_rule r JOIN hsn_code h ON h.id = r.hsn_code_id"
                        + " WHERE r.hsn_code_id=? ORDER BY r.effective_from DESC, r.slab_min").param(h.id())
                .query(TaxRuleRow.class).list();
        List<TaxRuleSetView> sets = new ArrayList<>();
        rows.stream().map(TaxRuleRow::effectiveFrom).distinct().forEach(from -> {
            List<TaxRuleRow> slabs = rows.stream().filter(x -> x.effectiveFrom().equals(from)).toList();
            sets.add(view(slabs));
        });
        return sets;
    }

    /** Rule set in force on a date, as rows; empty when the HSN has no rule that day. */
    public List<TaxRuleRow> rowsOn(String hsnCode, LocalDate on) {
        return jdbc.sql("SELECT " + RULE_COLUMNS + " FROM tax_rule r JOIN hsn_code h ON h.id = r.hsn_code_id WHERE h.code=?"
                        + " AND r.effective_from <= ? AND (r.effective_to IS NULL OR r.effective_to >= ?) ORDER BY r.slab_min")
                .params(hsnCode, on, on).query(TaxRuleRow.class).list();
    }

    public Optional<TaxRuleSet> ruleSetOn(String hsnCode, LocalDate on) {
        List<TaxRuleRow> rows = rowsOn(hsnCode, on);
        return rows.isEmpty() ? Optional.empty() : Optional.of(toRuleSet(hsnCode, rows));
    }

    public TaxRuleSet requireRuleSetOn(String hsnCode, LocalDate on) {
        return ruleSetOn(hsnCode, on).orElseThrow(() -> BusinessException.unprocessable("CAT-422-NO-TAX-RULE",
                "HSN " + hsnCode + " has no GST rule effective on " + on + ". A tax reviewer must enter it first."));
    }

    @Transactional
    public TaxRuleSetView replace(String hsnCode, ReplaceTaxRulesRequest r) {
        Hsn h = hsn(hsnCode);
        if (r.effectiveFrom().isBefore(clock.businessDate())) {
            throw BusinessException.unprocessable("CAT-422-TAX-BACKDATE",
                    "Tax rules take effect today or later. Posted invoices keep the rule they were billed with.");
        }
        List<SlabInput> slabs = r.slabs().stream().sorted(Comparator.comparing(SlabInput::minValue)).toList();
        TaxRuleSet validated = validate(hsnCode, r.valueBasis(), slabs);
        jdbc.sql("SELECT id FROM hsn_code WHERE id=? FOR UPDATE").param(h.id()).query(Long.class).single();
        Integer later = jdbc.sql("SELECT COUNT(*) FROM tax_rule WHERE hsn_code_id=? AND effective_from >= ?")
                .params(h.id(), r.effectiveFrom()).query(Integer.class).single();
        if (later > 0) {
            throw BusinessException.conflict("CAT-409-TAX-RULE-FUTURE",
                    "A rule set for HSN " + hsnCode + " already starts on or after " + r.effectiveFrom() + ".");
        }
        List<LocalDate> closing = jdbc.sql("SELECT DISTINCT effective_from FROM tax_rule WHERE hsn_code_id=? AND effective_from < ?"
                        + " AND (effective_to IS NULL OR effective_to >= ?)")
                .params(h.id(), r.effectiveFrom(), r.effectiveFrom()).query(LocalDate.class).list();
        jdbc.sql("UPDATE tax_rule SET effective_to=?, updated_by=?, version=version+1 WHERE hsn_code_id=? AND effective_from < ?"
                        + " AND (effective_to IS NULL OR effective_to >= ?)")
                .params(r.effectiveFrom().minusDays(1), CurrentUser.id(), h.id(), r.effectiveFrom(), r.effectiveFrom()).update();
        for (SlabInput s : slabs) {
            jdbc.sql("INSERT INTO tax_rule (hsn_code_id, effective_from, value_basis, slab_min, slab_max, gst_rate, cess_rate,"
                            + " notification_ref, verified_by, created_by, updated_by) VALUES (?,?,?,?,?,?,?,?,?,?,?)")
                    .params(h.id(), r.effectiveFrom(), r.valueBasis(), s.minValue(), s.maxValue(), s.gstRate(),
                            s.cessRate() == null ? BigDecimal.ZERO : s.cessRate(), r.notificationRef().strip(),
                            r.verifiedBy() == null || r.verifiedBy().isBlank() ? null : r.verifiedBy().strip(),
                            CurrentUser.id(), CurrentUser.id())
                    .update();
        }
        for (LocalDate from : closing) {
            events.taxRuleChanged(hsnCode, ruleRowsFrom(h.id(), from));
        }
        List<TaxRuleRow> created = ruleRowsFrom(h.id(), r.effectiveFrom());
        events.taxRuleChanged(hsnCode, created);
        audit.record("TAX_RULES_REPLACED", "hsn_code", hsnCode, null, null, null, Map.of(
                "effectiveFrom", r.effectiveFrom().toString(), "valueBasis", r.valueBasis(),
                "slabs", validated.slabs().stream().map(s -> s.minValue() + "-" + (s.maxValue() == null ? "" : s.maxValue())
                        + "@" + s.gstRate()).toList(),
                "notification", r.notificationRef(), "verifiedBy", r.verifiedBy() == null ? "" : r.verifiedBy()));
        return view(created);
    }

    /** Structural rules from tre-tax-core, plus: consecutive slabs must touch at paise resolution (no value is unruled). */
    static TaxRuleSet validate(String hsnCode, String valueBasis, List<SlabInput> sorted) {
        TaxRuleSet set;
        try {
            set = new TaxRuleSet(hsnCode, ValueBasis.valueOf(valueBasis), sorted.stream()
                    .map(s -> new TaxSlab(s.minValue(), s.maxValue(), s.gstRate(), s.cessRate() == null ? BigDecimal.ZERO : s.cessRate()))
                    .toList());
        } catch (IllegalArgumentException e) {
            throw BusinessException.unprocessable("CAT-422-TAX-SLABS", e.getMessage());
        }
        for (int i = 0; i < sorted.size() - 1; i++) {
            BigDecimal expectedNext = sorted.get(i).maxValue().add(PAISA);
            if (sorted.get(i + 1).minValue().compareTo(expectedNext) != 0) {
                throw BusinessException.unprocessable("CAT-422-TAX-SLABS",
                        "Slabs must be continuous: after " + sorted.get(i).maxValue().toPlainString() + " the next slab starts at "
                                + expectedNext.toPlainString() + ".");
            }
        }
        if (sorted.getLast().maxValue() != null) {
            throw BusinessException.unprocessable("CAT-422-TAX-SLABS", "The last slab must have no upper limit.");
        }
        return set;
    }

    public static TaxRuleSet toRuleSet(String hsnCode, List<TaxRuleRow> rows) {
        return new TaxRuleSet(hsnCode, ValueBasis.valueOf(rows.getFirst().valueBasis()), rows.stream()
                .map(x -> new TaxSlab(x.slabMin(), x.slabMax(), x.gstRate(), x.cessRate())).toList());
    }

    @Transactional
    public int republishAll() {
        List<Map<String, Object>> sets = jdbc.sql("SELECT DISTINCT hsn_code_id, effective_from FROM tax_rule").query().listOfRows();
        for (Map<String, Object> s : sets) {
            long hsnId = ((Number) s.get("hsn_code_id")).longValue();
            List<TaxRuleRow> rows = ruleRowsFrom(hsnId, (LocalDate) toLocalDate(s.get("effective_from")));
            events.taxRuleChanged(rows.getFirst().hsnCode(), rows);
        }
        return sets.size();
    }

    private static LocalDate toLocalDate(Object o) {
        return o instanceof java.sql.Date d ? d.toLocalDate() : (LocalDate) o;
    }

    private List<TaxRuleRow> ruleRowsFrom(long hsnId, LocalDate from) {
        return jdbc.sql("SELECT " + RULE_COLUMNS + " FROM tax_rule r JOIN hsn_code h ON h.id = r.hsn_code_id WHERE r.hsn_code_id=?"
                + " AND r.effective_from=? ORDER BY r.slab_min").params(hsnId, from).query(TaxRuleRow.class).list();
    }

    private static TaxRuleSetView view(List<TaxRuleRow> slabs) {
        TaxRuleRow first = slabs.getFirst();
        return new TaxRuleSetView(first.hsnCode(), first.effectiveFrom(), first.effectiveTo(), first.valueBasis(), slabs,
                slabs.stream().allMatch(x -> x.verifiedBy() != null));
    }
}

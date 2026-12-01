package com.tre.organization.master;

import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.security.CurrentUser;
import com.tre.commons.time.BusinessClock;
import com.tre.organization.master.MasterDtos.ApprovalBand;
import com.tre.organization.master.MasterDtos.ApprovalResolution;
import com.tre.organization.master.MasterDtos.ReplaceApprovalRulesRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Amount-banded approval matrix (BR-APR-01). A band set is replaced as a whole from a date, so there is never a
 * gap or overlap between bands on any day. Purchase-service resolves the band when a PO is submitted.
 */
@Service
public class ApprovalRuleService {

    private static final Pattern DOC_TYPE = Pattern.compile("^[A-Z][A-Z_]{2,29}$");
    private static final String COLUMNS = "id, document_type, rule_code, min_amount, max_amount, approver_role_code, step_no,"
            + " effective_from, effective_to, business_rule_id, version";

    private final JdbcClient jdbc;
    private final AuditWriter audit;
    private final BusinessClock clock;

    ApprovalRuleService(JdbcClient jdbc, AuditWriter audit, BusinessClock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
    }

    public List<ApprovalRule> list(String documentType, LocalDate on) {
        if (on == null) {
            return jdbc.sql("SELECT " + COLUMNS + " FROM approval_rule WHERE (:t IS NULL OR document_type = :t)"
                    + " ORDER BY document_type, effective_from DESC, min_amount").param("t", documentType).query(ApprovalRule.class).list();
        }
        return bandsOn(documentType, on);
    }

    public ApprovalResolution resolve(String documentType, BigDecimal amount, LocalDate on) {
        if (amount == null || amount.signum() < 0) {
            throw BusinessException.badRequest("ORG-400-AMOUNT", "Amount must be zero or more.");
        }
        LocalDate date = on == null ? clock.businessDate() : on;
        List<ApprovalRule> bands = bandsOn(documentType, date);
        ApprovalRule matched = bands.stream().filter(b -> b.matches(amount)).findFirst()
                .orElseThrow(() -> BusinessException.unprocessable("ORG-422-NO-APPROVAL-RULE",
                        "No approval rule covers " + documentType + " of " + amount.toPlainString() + " on " + date + "."));
        return new ApprovalResolution(documentType, amount, date, matched, bands);
    }

    @Transactional
    public List<ApprovalRule> replace(String documentType, ReplaceApprovalRulesRequest r) {
        if (!DOC_TYPE.matcher(documentType).matches()) {
            throw BusinessException.badRequest("ORG-400-DOC-TYPE", "Document type must be capital letters and underscores.");
        }
        if (r.effectiveFrom().isBefore(clock.businessDate())) {
            throw BusinessException.unprocessable("ORG-422-RULE-BACKDATE", "Approval rules take effect today or later, not in the past.");
        }
        validateContiguous(r.bands());
        // Lock the document type's rows so two admins cannot interleave replacements.
        jdbc.sql("SELECT id FROM approval_rule WHERE document_type=? FOR UPDATE").param(documentType).query(Long.class).list();
        Integer later = jdbc.sql("SELECT COUNT(*) FROM approval_rule WHERE document_type=? AND effective_from >= ?")
                .params(documentType, r.effectiveFrom()).query(Integer.class).single();
        if (later > 0) {
            throw BusinessException.conflict("ORG-409-RULE-FUTURE",
                    "Rules for this document type already start on or after " + r.effectiveFrom() + ". Choose a later date.");
        }
        jdbc.sql("UPDATE approval_rule SET effective_to=?, version=version+1 WHERE document_type=? AND effective_from < ?"
                        + " AND (effective_to IS NULL OR effective_to >= ?)")
                .params(r.effectiveFrom().minusDays(1), documentType, r.effectiveFrom(), r.effectiveFrom()).update();
        for (ApprovalBand b : r.bands()) {
            jdbc.sql("INSERT INTO approval_rule (document_type, rule_code, min_amount, max_amount, approver_role_code, step_no,"
                            + " effective_from, business_rule_id, created_by) VALUES (?,?,?,?,?,1,?,?,?)")
                    .params(documentType, b.ruleCode(), b.minAmount(), b.maxAmount(), b.approverRoleCode(), r.effectiveFrom(),
                            "PURCHASE_ORDER".equals(documentType) ? "BR-APR-01" : "BR-APR-06", CurrentUser.id())
                    .update();
        }
        List<Map<String, Object>> summary = new ArrayList<>();
        r.bands().forEach(b -> summary.add(Map.of("rule", b.ruleCode(), "min", b.minAmount(),
                "max", b.maxAmount() == null ? "none" : b.maxAmount(), "role", b.approverRoleCode())));
        audit.record("APPROVAL_RULES_REPLACED", "approval_rule", documentType, null, null, r.reason(),
                Map.of("effectiveFrom", r.effectiveFrom().toString(), "bands", summary));
        return bandsOn(documentType, r.effectiveFrom());
    }

    static void validateContiguous(List<ApprovalBand> bands) {
        List<ApprovalBand> sorted = bands.stream().sorted((a, b) -> a.minAmount().compareTo(b.minAmount())).toList();
        if (sorted.getFirst().minAmount().signum() != 0) {
            throw BusinessException.unprocessable("ORG-422-RULE-BANDS", "The first band must start at 0.");
        }
        for (int i = 0; i < sorted.size(); i++) {
            ApprovalBand b = sorted.get(i);
            boolean last = i == sorted.size() - 1;
            if (b.maxAmount() == null && !last) {
                throw BusinessException.unprocessable("ORG-422-RULE-BANDS", "Only the last band may have no upper limit.");
            }
            if (b.maxAmount() != null && b.maxAmount().compareTo(b.minAmount()) <= 0) {
                throw BusinessException.unprocessable("ORG-422-RULE-BANDS", "Band " + b.ruleCode() + " must end above where it starts.");
            }
            if (last && b.maxAmount() != null) {
                throw BusinessException.unprocessable("ORG-422-RULE-BANDS", "The last band must have no upper limit, so every amount is covered.");
            }
            if (!last && b.maxAmount().compareTo(sorted.get(i + 1).minAmount()) != 0) {
                throw BusinessException.unprocessable("ORG-422-RULE-BANDS",
                        "Bands must touch: " + b.ruleCode() + " ends at " + b.maxAmount().toPlainString() + " so the next band must start there.");
            }
        }
        if (sorted.stream().map(ApprovalBand::ruleCode).distinct().count() != sorted.size()) {
            throw BusinessException.unprocessable("ORG-422-RULE-BANDS", "Rule codes must be unique within the set.");
        }
    }

    private List<ApprovalRule> bandsOn(String documentType, LocalDate on) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM approval_rule WHERE document_type=? AND effective_from <= ?"
                        + " AND (effective_to IS NULL OR effective_to >= ?) ORDER BY step_no, min_amount")
                .params(documentType, on, on).query(ApprovalRule.class).list();
    }
}

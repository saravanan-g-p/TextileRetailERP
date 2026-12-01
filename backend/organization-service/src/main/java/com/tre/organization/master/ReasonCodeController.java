package com.tre.organization.master;

import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.organization.master.MasterDtos.CreateReasonCodeRequest;
import com.tre.organization.master.MasterDtos.UpdateReasonCodeRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Mandatory reason lists (BR-APR-04). Codes are never deleted, only deactivated, because documents reference them. */
@RestController
@RequestMapping("/v1/reason-codes")
class ReasonCodeController {

    private static final String COLUMNS = "id, reason_group, code, description, requires_text, active";

    private final JdbcClient jdbc;
    private final AuditWriter audit;

    ReasonCodeController(JdbcClient jdbc, AuditWriter audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @GetMapping
    List<ReasonCode> list(@RequestParam(required = false) String group, @RequestParam(defaultValue = "true") boolean activeOnly) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM reason_code WHERE (:g IS NULL OR reason_group = :g) AND (:a = FALSE OR active)"
                        + " ORDER BY reason_group, code")
                .param("g", group).param("a", activeOnly).query(ReasonCode.class).list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('ADMIN_SETTINGS_MANAGE')")
    @Transactional
    ReasonCode create(@Valid @RequestBody CreateReasonCodeRequest r) {
        var keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO reason_code (reason_group, code, description, requires_text) VALUES (?,?,?,?)")
                .params(r.reasonGroup(), r.code(), r.description().strip(), Boolean.TRUE.equals(r.requiresText())).update(keys);
        long id = keys.getKey().longValue();
        audit.record("REASON_CODE_CREATED", "reason_code", id, null, null, null, Map.of("group", r.reasonGroup(), "code", r.code()));
        return get(id);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('ADMIN_SETTINGS_MANAGE')")
    @Transactional
    ReasonCode update(@PathVariable long id, @Valid @RequestBody UpdateReasonCodeRequest r) {
        ReasonCode current = get(id);
        if ("OTHER".equals(current.code()) && !r.requiresText()) {
            throw BusinessException.unprocessable("ORG-422-REASON-OTHER", "The OTHER reason must always require a written explanation.");
        }
        jdbc.sql("UPDATE reason_code SET description=?, requires_text=?, active=? WHERE id=?")
                .params(r.description().strip(), r.requiresText(), r.active(), id).update();
        audit.record("REASON_CODE_UPDATED", "reason_code", id, null, null, null,
                Map.of("active", r.active(), "requiresText", r.requiresText()));
        return get(id);
    }

    private ReasonCode get(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM reason_code WHERE id=?").param(id).query(ReasonCode.class).optional()
                .orElseThrow(() -> BusinessException.notFound("ORG-404-REASON-CODE", "Reason code " + id + " was not found."));
    }
}

package com.tre.sales.terminal;

import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.reference.RefLocation;
import com.tre.commons.reference.ReferenceData;
import com.tre.commons.security.CurrentUser;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** POS terminals: one row per billing counter at a branch. */
@Service
public class TerminalService {

    static final String COLUMNS = "id, code, location_id, name, receipt_profile, active";

    public record Terminal(long id, String code, long locationId, String name, String receiptProfile, boolean active) {
    }

    public record TerminalRequest(
            @NotBlank @Pattern(regexp = "[A-Za-z0-9]{2,10}") String code,
            @NotNull Long locationId,
            @NotBlank @Size(max = 60) String name,
            @Pattern(regexp = "THERMAL_80MM|THERMAL_58MM|A4") String receiptProfile) {
    }

    public record TerminalUpdate(@NotBlank @Size(max = 60) String name,
            @Pattern(regexp = "THERMAL_80MM|THERMAL_58MM|A4") String receiptProfile, boolean active) {
    }

    private final JdbcClient jdbc;
    private final ReferenceData reference;
    private final AuditWriter audit;

    TerminalService(JdbcClient jdbc, ReferenceData reference, AuditWriter audit) {
        this.jdbc = jdbc;
        this.reference = reference;
        this.audit = audit;
    }

    @Transactional
    public Terminal create(TerminalRequest r) {
        RefLocation loc = reference.requireActiveLocation(r.locationId());
        if (!"BRANCH".equals(loc.locationType())) {
            throw BusinessException.unprocessable("SAL-422-TERMINAL-LOCATION", "POS terminals belong to branches.");
        }
        CurrentUser.requireLocation(r.locationId());
        var keys = new GeneratedKeyHolder();
        try {
            jdbc.sql("INSERT INTO pos_terminal (code, location_id, name, receipt_profile) VALUES (?,?,?,?)")
                    .params(r.code().toUpperCase(Locale.ROOT), r.locationId(), r.name().strip(),
                            r.receiptProfile() == null ? "THERMAL_80MM" : r.receiptProfile())
                    .update(keys);
        } catch (DuplicateKeyException e) {
            throw BusinessException.conflict("SAL-409-TERMINAL-CODE", "A terminal with code " + r.code() + " already exists.");
        }
        long id = keys.getKey().longValue();
        audit.record("TERMINAL_CREATED", "pos_terminal", id, r.locationId(), null, null, Map.of("code", r.code()));
        return get(id);
    }

    @Transactional
    public Terminal update(long id, TerminalUpdate r) {
        Terminal t = get(id);
        CurrentUser.requireLocation(t.locationId());
        if (!r.active()) {
            Integer open = jdbc.sql("SELECT COUNT(*) FROM shift WHERE terminal_id=? AND status='OPEN'").param(id).query(Integer.class).single();
            if (open > 0) {
                throw BusinessException.conflict("SAL-409-TERMINAL-SHIFT-OPEN", "Close the open shift before deactivating the terminal.");
            }
        }
        jdbc.sql("UPDATE pos_terminal SET name=?, receipt_profile=?, active=? WHERE id=?")
                .params(r.name().strip(), r.receiptProfile() == null ? t.receiptProfile() : r.receiptProfile(), r.active(), id).update();
        audit.record("TERMINAL_UPDATED", "pos_terminal", id, t.locationId(), null, null,
                Map.of("name", r.name(), "active", r.active()));
        return get(id);
    }

    public Terminal get(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM pos_terminal WHERE id=?").param(id).query(Terminal.class).optional()
                .orElseThrow(() -> BusinessException.notFound("SAL-404-TERMINAL", "Terminal " + id + " does not exist."));
    }

    public Terminal requireActive(long id) {
        Terminal t = get(id);
        if (!t.active()) {
            throw BusinessException.unprocessable("SAL-422-TERMINAL-INACTIVE", "Terminal " + t.code() + " is not active.");
        }
        CurrentUser.requireLocation(t.locationId());
        return t;
    }

    public List<Terminal> list(Long locationId) {
        if (locationId != null) {
            CurrentUser.requireLocation(locationId);
            return jdbc.sql("SELECT " + COLUMNS + " FROM pos_terminal WHERE location_id=? ORDER BY code").param(locationId)
                    .query(Terminal.class).list();
        }
        if (CurrentUser.allLocations()) {
            return jdbc.sql("SELECT " + COLUMNS + " FROM pos_terminal ORDER BY code").query(Terminal.class).list();
        }
        if (CurrentUser.locationIds().isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT " + COLUMNS + " FROM pos_terminal WHERE location_id IN (:locs) ORDER BY code")
                .param("locs", CurrentUser.locationIds()).query(Terminal.class).list();
    }
}

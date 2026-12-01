package com.tre.organization.setting;

import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.security.CurrentUser;
import com.tre.commons.time.BusinessClock;
import com.tre.organization.OrgErrors;
import com.tre.organization.event.OrgEvents;
import com.tre.organization.location.LocationRow;
import com.tre.organization.location.LocationService;
import com.tre.organization.setting.SettingDtos.ChangeSettingRequest;
import com.tre.organization.setting.SettingDtos.EffectiveSettingResponse;
import com.tre.organization.setting.SettingDtos.SettingValueResponse;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Business-rule settings with effective dates and scopes (ORG, LOCATION, ROLE, CATEGORY).
 *
 * <ul>
 *   <li>A change is a request; a second person approves it (maker-checker, BR-APR-02). Until approved nothing is published.</li>
 *   <li>Changes cannot be back-dated: effective from today or later, so a posted bill never changes meaning.</li>
 *   <li>Documented defaults live in {@code setting_definition} and are published as baseline values effective from
 *       {@link #BASELINE_DATE}, so every consumer has a value without hardcoding one (DEC-T38).</li>
 * </ul>
 */
@Service
public class SettingService {

    public static final LocalDate BASELINE_DATE = LocalDate.of(2000, 1, 1);
    private static final Pattern ROLE_REF = Pattern.compile("^[A-Z][A-Z_]{1,39}$");
    private static final Pattern CATEGORY_REF = Pattern.compile("^[A-Z0-9][A-Z0-9_-]{0,39}$");
    private static final String VALUE_COLUMNS = "v.id, d.setting_key, v.scope_type, v.scope_ref, CAST(v.value_json AS CHAR) AS value_json,"
            + " v.effective_from, v.effective_to, v.change_reason, v.requested_by, v.approved_by, v.approved_at, v.created_at, v.version";

    private final JdbcClient jdbc;
    private final ObjectMapper mapper;
    private final AuditWriter audit;
    private final OrgEvents events;
    private final LocationService locations;
    private final BusinessClock clock;

    SettingService(JdbcClient jdbc, ObjectMapper mapper, AuditWriter audit, OrgEvents events, LocationService locations,
            BusinessClock clock) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.audit = audit;
        this.events = events;
        this.locations = locations;
        this.clock = clock;
    }

    public List<SettingDefinition> definitions() {
        return jdbc.sql("SELECT * FROM setting_definition ORDER BY setting_key").query(this::mapDefinition).list();
    }

    public SettingDefinition definition(String key) {
        return jdbc.sql("SELECT * FROM setting_definition WHERE setting_key=?").param(key).query(this::mapDefinition).optional()
                .orElseThrow(() -> BusinessException.notFound("ORG-404-SETTING", "Setting " + key + " does not exist."));
    }

    public List<SettingValueResponse> values(String key, String status, String scopeType) {
        StringBuilder sql = new StringBuilder("SELECT " + VALUE_COLUMNS + " FROM setting_value v JOIN setting_definition d"
                + " ON d.id = v.setting_definition_id WHERE 1=1");
        Map<String, Object> params = new HashMap<>();
        if (key != null && !key.isBlank()) {
            sql.append(" AND d.setting_key = :key");
            params.put("key", key);
        }
        if ("PENDING".equals(status)) {
            sql.append(" AND v.approved_by IS NULL");
        } else if ("APPROVED".equals(status)) {
            sql.append(" AND v.approved_by IS NOT NULL");
        }
        if (scopeType != null && !scopeType.isBlank()) {
            sql.append(" AND v.scope_type = :scope");
            params.put("scope", scopeType);
        }
        sql.append(" ORDER BY d.setting_key, v.scope_type, v.scope_ref, v.effective_from DESC LIMIT 1000");
        return jdbc.sql(sql.toString()).params(params).query(this::mapValue).list().stream().map(SettingValueResponse::of).toList();
    }

    public SettingValueResponse value(long id) {
        return SettingValueResponse.of(row(id));
    }

    @Transactional
    public SettingValueResponse request(ChangeSettingRequest r) {
        SettingDefinition def = definition(r.settingKey());
        if (!def.allowedScopes().contains(r.scopeType())) {
            throw BusinessException.unprocessable("ORG-422-SETTING-SCOPE",
                    "Setting " + def.settingKey() + " can only be set at scope " + String.join(", ", def.allowedScopes()) + ".");
        }
        String scopeRef = validateScopeRef(r.scopeType(), r.scopeRef());
        validateValue(def, r.value());
        LocalDate today = clock.businessDate();
        if (r.effectiveFrom().isBefore(today)) {
            throw BusinessException.unprocessable("ORG-422-SETTING-BACKDATE", "Setting changes take effect today or later, not in the past.");
        }
        Integer pending = jdbc.sql("SELECT COUNT(*) FROM setting_value WHERE setting_definition_id=? AND scope_type=? AND scope_ref=?"
                + " AND approved_by IS NULL").params(def.id(), r.scopeType(), scopeRef).query(Integer.class).single();
        if (pending > 0) {
            throw BusinessException.conflict("ORG-409-SETTING-PENDING",
                    "A change to this setting and scope is already waiting for approval. Approve or reject it first.");
        }
        var keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO setting_value (setting_definition_id, scope_type, scope_ref, value_json, effective_from, change_reason,"
                        + " requested_by) VALUES (?,?,?,?,?,?,?)")
                .params(def.id(), r.scopeType(), scopeRef, mapper.writeValueAsString(r.value()), r.effectiveFrom(),
                        r.changeReason().strip(), CurrentUser.id())
                .update(keys);
        long id = keys.getKey().longValue();
        audit.record("SETTING_CHANGE_REQUESTED", "setting_value", id, locationScope(r.scopeType(), scopeRef), null,
                r.changeReason(), changes(def.settingKey(), r.scopeType(), scopeRef, r.value(), r.effectiveFrom()));
        if (!def.requiresApproval()) {
            return approveInternal(id, row(id).version(), "auto", "No approval required by definition");
        }
        return value(id);
    }

    @Transactional
    public SettingValueResponse approve(long id, int version, String reason) {
        SettingValueRow v = row(id);
        CurrentUser.requireDifferentFrom(v.requestedBy(), "ORG-403-SELF-APPROVAL", "You cannot approve your own setting change.");
        return approveInternal(id, version, CurrentUser.id(), reason);
    }

    private SettingValueResponse approveInternal(long id, int version, String approver, String reason) {
        SettingValueRow v = row(id);
        if (v.approvedBy() != null) {
            throw BusinessException.unprocessable("ORG-422-SETTING-APPROVED", "This change is already approved.");
        }
        if (v.version() != version) {
            throw OrgErrors.stale("The setting change");
        }
        if (v.effectiveFrom().isBefore(clock.businessDate())) {
            throw BusinessException.unprocessable("ORG-422-SETTING-STALE",
                    "This change was due to start on " + v.effectiveFrom() + ", which has passed. Reject it and request it again.");
        }
        SettingDefinition def = definition(v.settingKey());
        // Serialise approvals per setting so two approvals cannot both close the same earlier value.
        jdbc.sql("SELECT id FROM setting_definition WHERE id=? FOR UPDATE").param(def.id()).query(Long.class).single();
        Integer later = jdbc.sql("SELECT COUNT(*) FROM setting_value WHERE setting_definition_id=? AND scope_type=? AND scope_ref=?"
                        + " AND approved_by IS NOT NULL AND effective_from >= ?")
                .params(def.id(), v.scopeType(), v.scopeRef(), v.effectiveFrom()).query(Integer.class).single();
        if (later > 0) {
            throw BusinessException.conflict("ORG-409-SETTING-FUTURE",
                    "An approved value with the same or a later start date exists for this scope. Reject this request and request a new date.");
        }
        List<SettingValueRow> open = jdbc.sql("SELECT " + VALUE_COLUMNS + " FROM setting_value v JOIN setting_definition d"
                        + " ON d.id = v.setting_definition_id WHERE v.setting_definition_id=? AND v.scope_type=? AND v.scope_ref=?"
                        + " AND v.approved_by IS NOT NULL AND v.effective_from < ? AND (v.effective_to IS NULL OR v.effective_to >= ?)")
                .params(def.id(), v.scopeType(), v.scopeRef(), v.effectiveFrom(), v.effectiveFrom()).query(this::mapValue).list();
        for (SettingValueRow previous : open) {
            LocalDate end = v.effectiveFrom().minusDays(1);
            jdbc.sql("UPDATE setting_value SET effective_to=?, version=version+1 WHERE id=?").params(end, previous.id()).update();
            events.settingChanged(def.settingKey(), previous.scopeType(), previous.scopeRef(), previous.effectiveFrom(), end,
                    previous.value());
        }
        int rows = jdbc.sql("UPDATE setting_value SET approved_by=?, approved_at=?, version=version+1 WHERE id=? AND version=?"
                        + " AND approved_by IS NULL")
                .params(approver, LocalDateTime.now(ZoneOffset.UTC), id, version).update();
        OrgErrors.requireUpdated(rows, "The setting change");
        events.settingChanged(def.settingKey(), v.scopeType(), v.scopeRef(), v.effectiveFrom(), null, v.value());
        audit.record("SETTING_CHANGE_APPROVED", "setting_value", id, locationScope(v.scopeType(), v.scopeRef()), null, reason,
                changes(def.settingKey(), v.scopeType(), v.scopeRef(), v.value(), v.effectiveFrom()));
        return value(id);
    }

    /** Rejecting (or the requester withdrawing) removes the pending row; the audit log keeps the history. */
    @Transactional
    public void reject(long id, int version, String reason) {
        SettingValueRow v = row(id);
        if (v.approvedBy() != null) {
            throw BusinessException.unprocessable("ORG-422-SETTING-APPROVED",
                    "An approved value cannot be rejected. Request a new value with a later start date instead.");
        }
        int rows = jdbc.sql("DELETE FROM setting_value WHERE id=? AND version=? AND approved_by IS NULL").params(id, version).update();
        OrgErrors.requireUpdated(rows, "The setting change");
        audit.record(CurrentUser.id().equals(v.requestedBy()) ? "SETTING_CHANGE_WITHDRAWN" : "SETTING_CHANGE_REJECTED",
                "setting_value", id, locationScope(v.scopeType(), v.scopeRef()), null, reason,
                changes(v.settingKey(), v.scopeType(), v.scopeRef(), v.value(), v.effectiveFrom()));
    }

    /** Resolution order matches every consumer (ReferenceData): LOCATION, CATEGORY, ROLE, ORG, then the documented default. */
    public EffectiveSettingResponse effective(String key, LocalDate on, Long locationId, String role, String category) {
        SettingDefinition def = definition(key);
        LocalDate date = on == null ? clock.businessDate() : on;
        String[][] scopes = {
                {"LOCATION", locationId == null ? null : String.valueOf(locationId)},
                {"CATEGORY", category},
                {"ROLE", role},
                {"ORG", "*"}};
        for (String[] s : scopes) {
            if (s[1] == null) {
                continue;
            }
            Optional<SettingValueRow> hit = jdbc.sql("SELECT " + VALUE_COLUMNS + " FROM setting_value v JOIN setting_definition d"
                            + " ON d.id = v.setting_definition_id WHERE d.setting_key=? AND v.scope_type=? AND v.scope_ref=?"
                            + " AND v.approved_by IS NOT NULL AND v.effective_from <= ? AND (v.effective_to IS NULL OR v.effective_to >= ?)"
                            + " ORDER BY v.effective_from DESC LIMIT 1")
                    .params(key, s[0], s[1], date, date).query(this::mapValue).optional();
            if (hit.isPresent()) {
                SettingValueRow v = hit.get();
                return new EffectiveSettingResponse(key, v.value(), "VALUE", v.scopeType(), v.scopeRef(), v.effectiveFrom(),
                        def.businessRuleId(), def.provisional());
            }
            Optional<Baseline> base = baselines(def).stream().filter(b -> b.scopeType().equals(s[0]) && b.scopeRef().equals(s[1]))
                    .findFirst();
            if (base.isPresent()) {
                return new EffectiveSettingResponse(key, base.get().value(), "DEFAULT", s[0], s[1], BASELINE_DATE,
                        def.businessRuleId(), def.provisional());
            }
        }
        throw BusinessException.notFound("ORG-404-SETTING-VALUE",
                "Setting " + key + " has no value for this context. Provide the " + String.join(" or ", def.allowedScopes()) + " scope.");
    }

    @Transactional
    public int republishAll() {
        int n = 0;
        for (SettingDefinition def : definitions()) {
            for (Baseline b : baselines(def)) {
                events.settingChanged(def.settingKey(), b.scopeType(), b.scopeRef(), BASELINE_DATE, null, b.value());
                n++;
            }
        }
        List<SettingValueRow> approved = jdbc.sql("SELECT " + VALUE_COLUMNS + " FROM setting_value v JOIN setting_definition d"
                + " ON d.id = v.setting_definition_id WHERE v.approved_by IS NOT NULL").query(this::mapValue).list();
        for (SettingValueRow v : approved) {
            events.settingChanged(v.settingKey(), v.scopeType(), v.scopeRef(), v.effectiveFrom(), v.effectiveTo(), v.value());
            n++;
        }
        return n;
    }

    record Baseline(String scopeType, String scopeRef, JsonNode value) {
    }

    /**
     * A scalar default is the ORG-wide value. An object default on a scalar setting (e.g. discount % per role) is a
     * value per ROLE (or CATEGORY) key, because such settings are not allowed at ORG scope.
     */
    static List<Baseline> baselines(SettingDefinition def) {
        JsonNode d = def.defaultValue();
        if (d.isObject() && !"JSON".equals(def.dataType())) {
            String scope = def.allowedScopes().contains("ROLE") ? "ROLE" : "CATEGORY";
            List<Baseline> list = new ArrayList<>();
            d.properties().forEach(e -> list.add(new Baseline(scope, e.getKey(), e.getValue())));
            return list;
        }
        return List.of(new Baseline("ORG", "*", d));
    }

    void validateValue(SettingDefinition def, JsonNode value) {
        switch (def.dataType()) {
            case "DECIMAL" -> requireRange(def, requireNumber(def, value, false));
            case "INTEGER" -> requireRange(def, requireNumber(def, value, true));
            case "BOOLEAN" -> {
                if (!value.isBoolean()) {
                    throw invalid(def, "true or false");
                }
            }
            case "STRING" -> {
                if (!value.isString() || value.asString().isBlank()) {
                    throw invalid(def, "a text value");
                }
                if (def.allowedValues() != null && !def.allowedValues().contains(value.asString())) {
                    throw invalid(def, "one of " + String.join(", ", def.allowedValues()));
                }
            }
            case "JSON" -> {
                if (!value.isObject() && !value.isArray()) {
                    throw invalid(def, "a JSON object or array");
                }
            }
            default -> throw new IllegalStateException("Unknown data type " + def.dataType());
        }
    }

    private static BigDecimal requireNumber(SettingDefinition def, JsonNode value, boolean integral) {
        if (!value.isNumber()) {
            throw invalid(def, integral ? "a whole number" : "a number");
        }
        BigDecimal n = value.decimalValue();
        if (integral && n.stripTrailingZeros().scale() > 0) {
            throw invalid(def, "a whole number");
        }
        if (!integral && n.stripTrailingZeros().scale() > 4) {
            throw invalid(def, "a number with at most 4 decimals");
        }
        return n;
    }

    private static void requireRange(SettingDefinition def, BigDecimal n) {
        if (def.minValue() != null && n.compareTo(def.minValue()) < 0) {
            throw invalid(def, "at least " + def.minValue().stripTrailingZeros().toPlainString());
        }
        if (def.maxValue() != null && n.compareTo(def.maxValue()) > 0) {
            throw invalid(def, "at most " + def.maxValue().stripTrailingZeros().toPlainString());
        }
    }

    private static BusinessException invalid(SettingDefinition def, String expected) {
        return BusinessException.unprocessable("ORG-422-SETTING-VALUE", "Setting " + def.settingKey() + " must be " + expected + ".");
    }

    private String validateScopeRef(String scopeType, String ref) {
        String r = ref == null ? null : ref.strip();
        switch (scopeType) {
            case "ORG" -> {
                if (r != null && !r.isEmpty() && !"*".equals(r)) {
                    throw BusinessException.unprocessable("ORG-422-SETTING-SCOPE-REF", "ORG scope does not take a reference.");
                }
                return "*";
            }
            case "LOCATION" -> {
                if (r == null || !r.matches("^[1-9][0-9]{0,18}$")) {
                    throw BusinessException.unprocessable("ORG-422-SETTING-SCOPE-REF", "LOCATION scope needs a location id.");
                }
                LocationRow l = locations.find(Long.parseLong(r)).orElseThrow(() -> BusinessException.unprocessable(
                        "ORG-422-SETTING-SCOPE-REF", "Location " + r + " does not exist."));
                if (l.virtual()) {
                    throw BusinessException.unprocessable("ORG-422-SETTING-SCOPE-REF", "Settings cannot be scoped to system locations.");
                }
                return r;
            }
            case "ROLE" -> {
                // Role codes live in identity-service; the format is checked here and the code is shown in the approval inbox.
                if (r == null || !ROLE_REF.matcher(r).matches()) {
                    throw BusinessException.unprocessable("ORG-422-SETTING-SCOPE-REF", "ROLE scope needs a role code such as CASHIER.");
                }
                return r;
            }
            case "CATEGORY" -> {
                if (r == null || !CATEGORY_REF.matcher(r).matches()) {
                    throw BusinessException.unprocessable("ORG-422-SETTING-SCOPE-REF", "CATEGORY scope needs a category code.");
                }
                return r;
            }
            default -> throw new IllegalStateException(scopeType);
        }
    }

    private static Long locationScope(String scopeType, String ref) {
        return "LOCATION".equals(scopeType) ? Long.valueOf(ref) : null;
    }

    private static Map<String, Object> changes(String key, String scopeType, String scopeRef, JsonNode value, LocalDate from) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("settingKey", key);
        m.put("scope", scopeType + ":" + scopeRef);
        m.put("value", value);
        m.put("effectiveFrom", from.toString());
        return m;
    }

    private SettingValueRow row(long id) {
        return jdbc.sql("SELECT " + VALUE_COLUMNS + " FROM setting_value v JOIN setting_definition d ON d.id = v.setting_definition_id"
                        + " WHERE v.id=?").param(id).query(this::mapValue).optional()
                .orElseThrow(() -> BusinessException.notFound("ORG-404-SETTING-CHANGE", "Setting change " + id + " was not found."));
    }

    private SettingValueRow mapValue(ResultSet rs, int i) throws SQLException {
        return new SettingValueRow(rs.getLong("id"), rs.getString("setting_key"), rs.getString("scope_type"),
                rs.getString("scope_ref"), mapper.readTree(rs.getString("value_json")),
                rs.getObject("effective_from", LocalDate.class), rs.getObject("effective_to", LocalDate.class),
                rs.getString("change_reason"), rs.getString("requested_by"), rs.getString("approved_by"),
                rs.getObject("approved_at", LocalDateTime.class), rs.getObject("created_at", LocalDateTime.class), rs.getInt("version"));
    }

    private SettingDefinition mapDefinition(ResultSet rs, int i) throws SQLException {
        String allowed = rs.getString("allowed_values");
        List<String> allowedValues = null;
        if (allowed != null) {
            allowedValues = new ArrayList<>();
            for (JsonNode n : mapper.readTree(allowed)) {
                allowedValues.add(n.asString());
            }
        }
        return new SettingDefinition(rs.getLong("id"), rs.getString("setting_key"), rs.getString("data_type"),
                SettingDefinition.scopes(rs.getString("allowed_scopes")), mapper.readTree(rs.getString("default_value")),
                rs.getBigDecimal("min_value"), rs.getBigDecimal("max_value"), allowedValues, rs.getString("business_rule_id"),
                rs.getString("description"), rs.getString("owning_service"), rs.getBoolean("requires_approval"),
                rs.getBoolean("provisional"));
    }
}

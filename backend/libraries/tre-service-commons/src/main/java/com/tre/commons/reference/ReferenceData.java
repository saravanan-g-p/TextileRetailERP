package com.tre.commons.reference;

import com.tre.commons.error.BusinessException;
import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Reads the local copies of organization data ({@code ref_location}, {@code ref_setting}), so the
 * service keeps working while organization-service is down (architecture 02 section 4).
 *
 * <p>Setting resolution order: LOCATION, then CATEGORY, then ROLE, then ORG; effective on the given date.
 */
public class ReferenceData {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public ReferenceData(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    public Optional<RefLocation> location(long id) {
        List<RefLocation> rows = jdbc.query("SELECT location_id, code, name, location_type, state_code, gstin, stock_holding,"
                + " active FROM ref_location WHERE location_id=?", (rs, i) -> new RefLocation(rs.getLong(1), rs.getString(2),
                rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getBoolean(7), rs.getBoolean(8)), id);
        return rows.stream().findFirst();
    }

    public RefLocation requireActiveLocation(long id) {
        RefLocation loc = location(id).orElseThrow(() -> BusinessException.unprocessable("REF-422-LOCATION",
                "Location " + id + " is unknown here. Ask an admin to republish organization data."));
        if (!loc.active()) {
            throw BusinessException.unprocessable("REF-422-LOCATION-INACTIVE", "Location " + loc.code() + " is not active.");
        }
        return loc;
    }

    public Optional<RefLocation> locationByType(String type) {
        List<RefLocation> rows = jdbc.query("SELECT location_id, code, name, location_type, state_code, gstin, stock_holding,"
                + " active FROM ref_location WHERE location_type=? AND active ORDER BY location_id LIMIT 1",
                (rs, i) -> new RefLocation(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getString(6), rs.getBoolean(7), rs.getBoolean(8)), type);
        return rows.stream().findFirst();
    }

    /** Raw JSON value of the most specific effective setting, if any copy exists. */
    public Optional<JsonNode> setting(String key, LocalDate on, Long locationId, String categoryCode, String roleCode) {
        Date d = Date.valueOf(on);
        String[][] scopes = {
                {"LOCATION", locationId == null ? null : String.valueOf(locationId)},
                {"CATEGORY", categoryCode},
                {"ROLE", roleCode},
                {"ORG", "*"}};
        for (String[] scope : scopes) {
            if (scope[1] == null) {
                continue;
            }
            List<String> rows = jdbc.queryForList("SELECT CAST(value_json AS CHAR) FROM ref_setting WHERE setting_key=? AND scope_type=?"
                    + " AND scope_ref=? AND effective_from<=? AND (effective_to IS NULL OR effective_to>=?)"
                    + " ORDER BY effective_from DESC LIMIT 1", String.class, key, scope[0], scope[1], d, d);
            if (!rows.isEmpty()) {
                return Optional.of(mapper.readTree(rows.getFirst()));
            }
        }
        return Optional.empty();
    }

    /** Required setting: a missing copy is a configuration error, never silently defaulted in code. */
    public JsonNode requireSetting(String key, LocalDate on, Long locationId) {
        return setting(key, on, locationId, null, null).orElseThrow(() -> BusinessException.unprocessable(
                "REF-422-SETTING", "Setting " + key + " is not available here. Ask an admin to republish organization settings."));
    }

    public BigDecimal decimalSetting(String key, LocalDate on, Long locationId) {
        return requireSetting(key, on, locationId).decimalValue();
    }

    public boolean booleanSetting(String key, LocalDate on, Long locationId) {
        return requireSetting(key, on, locationId).asBoolean();
    }

    public int intSetting(String key, LocalDate on, Long locationId) {
        return requireSetting(key, on, locationId).asInt();
    }

    public String stringSetting(String key, LocalDate on, Long locationId) {
        return requireSetting(key, on, locationId).asString();
    }
}

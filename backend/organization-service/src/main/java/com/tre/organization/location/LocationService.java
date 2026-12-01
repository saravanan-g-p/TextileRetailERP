package com.tre.organization.location;

import static com.tre.organization.OrgErrors.requireUpdated;

import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.security.CurrentUser;
import com.tre.commons.time.BusinessClock;
import com.tre.organization.event.OrgEvents;
import com.tre.organization.location.LocationDtos.ChangeStatusRequest;
import com.tre.organization.location.LocationDtos.CreateLocationRequest;
import com.tre.organization.location.LocationDtos.LocationResponse;
import com.tre.organization.location.LocationDtos.UpdateLocationRequest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Locations: HO, CW, CMU, branches, plus the two virtual stock locations created with the organization.
 * Code and type are immutable because document numbers and stock history carry them.
 */
@Service
public class LocationService {

    public static final String IN_TRANSIT_CODE = "TRN";
    public static final String DISCREPANCY_CODE = "DSC";
    private static final String COLUMNS = "l.id, l.organization_id, l.code, l.name, l.location_type, l.stock_holding,"
            + " l.gst_registration_id, l.state_code, l.address_line1, l.address_line2, l.city, l.district, l.pincode, l.phone,"
            + " l.email, l.opened_on, l.closed_on, l.status, l.version";

    private final JdbcClient jdbc;
    private final AuditWriter audit;
    private final OrgEvents events;
    private final BusinessClock clock;

    LocationService(JdbcClient jdbc, AuditWriter audit, OrgEvents events, BusinessClock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.events = events;
        this.clock = clock;
    }

    public List<LocationResponse> list(String type, String status, String q) {
        StringBuilder sql = new StringBuilder("SELECT " + COLUMNS + ", g.gstin FROM location l LEFT JOIN gst_registration g"
                + " ON g.id = l.gst_registration_id WHERE 1=1");
        Map<String, Object> params = new HashMap<>();
        if (type != null && !type.isBlank()) {
            sql.append(" AND l.location_type = :type");
            params.put("type", type);
        }
        if (status != null && !status.isBlank()) {
            sql.append(" AND l.status = :status");
            params.put("status", status);
        }
        if (q != null && !q.isBlank()) {
            sql.append(" AND (l.code LIKE :q OR l.name LIKE :q OR l.city LIKE :q)");
            params.put("q", "%" + q.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        }
        sql.append(" ORDER BY FIELD(l.location_type,'HEAD_OFFICE','CENTRAL_WAREHOUSE','MANUFACTURING_UNIT','BRANCH',"
                + "'VIRTUAL_IN_TRANSIT','VIRTUAL_DISCREPANCY'), l.code LIMIT 500");
        return jdbc.sql(sql.toString()).params(params)
                .query((rs, i) -> LocationResponse.of(mapRow(rs), rs.getString("gstin"))).list();
    }

    public LocationResponse get(long id) {
        LocationRow l = row(id);
        return LocationResponse.of(l, gstin(l));
    }

    public LocationRow row(long id) {
        return find(id).orElseThrow(() -> BusinessException.notFound("ORG-404-LOCATION", "Location " + id + " was not found."));
    }

    public Optional<LocationRow> find(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM location l WHERE l.id=?").param(id).query(LocationRow.class).optional();
    }

    public List<LocationRow> all() {
        return jdbc.sql("SELECT " + COLUMNS + " FROM location l ORDER BY l.id").query(LocationRow.class).list();
    }

    /** In-transit and discrepancy locations used by the transfer flow (DEC-T32 ledger shape). */
    @Transactional
    public void createVirtualLocations(long organizationId) {
        insertVirtual(organizationId, IN_TRANSIT_CODE, "Goods in transit", "VIRTUAL_IN_TRANSIT");
        insertVirtual(organizationId, DISCREPANCY_CODE, "Transfer discrepancies", "VIRTUAL_DISCREPANCY");
    }

    private void insertVirtual(long organizationId, String code, String name, String type) {
        var keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO location (organization_id, code, name, location_type, stock_holding, created_by, updated_by)"
                        + " VALUES (?,?,?,?,TRUE,?,?)")
                .params(organizationId, code, name, type, CurrentUser.id(), CurrentUser.id()).update(keys);
        LocationRow l = row(keys.getKey().longValue());
        events.locationChanged(l, null);
    }

    @Transactional
    public LocationResponse create(long organizationId, long gstRegistrationId, String gstStateCode, CreateLocationRequest r) {
        if ("HEAD_OFFICE".equals(r.locationType()) && countActive("HEAD_OFFICE") > 0) {
            throw BusinessException.unprocessable("ORG-422-SINGLE-HO", "An active head office already exists.");
        }
        if (r.code().equals(IN_TRANSIT_CODE) || r.code().equals(DISCREPANCY_CODE)) {
            throw BusinessException.unprocessable("ORG-422-LOCATION-CODE-RESERVED", "Codes TRN and DSC are reserved for system locations.");
        }
        boolean stockHolding = !"HEAD_OFFICE".equals(r.locationType());
        String user = CurrentUser.id();
        var keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO location (organization_id, code, name, location_type, stock_holding, gst_registration_id, state_code,"
                        + " address_line1, address_line2, city, district, pincode, phone, email, opened_on, created_by, updated_by)"
                        + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")
                .params(organizationId, r.code(), r.name().strip(), r.locationType(), stockHolding, gstRegistrationId,
                        gstStateCode, r.addressLine1().strip(), trim(r.addressLine2()), r.city().strip(), trim(r.district()),
                        r.pincode(), trim(r.phone()), trim(r.email()), r.openedOn(), user, user)
                .update(keys);
        LocationRow l = row(keys.getKey().longValue());
        String gstin = gstin(l);
        events.locationChanged(l, gstin);
        audit.record("LOCATION_CREATED", "location", l.id(), l.id(), null, null,
                Map.of("code", l.code(), "type", l.locationType()));
        return LocationResponse.of(l, gstin);
    }

    @Transactional
    public LocationResponse update(long id, UpdateLocationRequest r) {
        LocationRow current = row(id);
        if (current.virtual()) {
            throw BusinessException.unprocessable("ORG-422-VIRTUAL-LOCATION", "System locations cannot be edited.");
        }
        int rows = jdbc.sql("UPDATE location SET name=?, address_line1=?, address_line2=?, city=?, district=?, pincode=?, phone=?,"
                        + " email=?, opened_on=?, updated_by=?, version=version+1 WHERE id=? AND version=?")
                .params(r.name().strip(), r.addressLine1().strip(), trim(r.addressLine2()), r.city().strip(), trim(r.district()),
                        r.pincode(), trim(r.phone()), trim(r.email()), r.openedOn(), CurrentUser.id(), id, r.version())
                .update();
        requireUpdated(rows, "Location " + current.code());
        LocationRow l = row(id);
        String gstin = gstin(l);
        events.locationChanged(l, gstin);
        audit.record("LOCATION_UPDATED", "location", id, id, null, null, Map.of("name", l.name()));
        return LocationResponse.of(l, gstin);
    }

    /**
     * ACTIVE and INACTIVE switch freely; CLOSED is final. Stock-holding locations are expected to be emptied first:
     * inventory-service rejects postings to inactive or closed locations from its reference copy.
     */
    @Transactional
    public LocationResponse changeStatus(long id, ChangeStatusRequest r) {
        LocationRow current = row(id);
        if (current.virtual()) {
            throw BusinessException.unprocessable("ORG-422-VIRTUAL-LOCATION", "System locations cannot change status.");
        }
        if ("CLOSED".equals(current.status())) {
            throw BusinessException.unprocessable("ORG-422-LOCATION-CLOSED", "A closed location cannot be reopened. Create a new location.");
        }
        if (r.status().equals(current.status())) {
            throw BusinessException.unprocessable("ORG-422-STATUS-UNCHANGED", "The location is already " + current.status() + ".");
        }
        if ("HEAD_OFFICE".equals(current.locationType()) && !"ACTIVE".equals(r.status())) {
            throw BusinessException.unprocessable("ORG-422-HO-REQUIRED", "The head office must stay active.");
        }
        if ("ACTIVE".equals(r.status()) && "HEAD_OFFICE".equals(current.locationType()) && countActive("HEAD_OFFICE") > 0) {
            throw BusinessException.unprocessable("ORG-422-SINGLE-HO", "An active head office already exists.");
        }
        var closedOn = "CLOSED".equals(r.status()) ? (r.closedOn() == null ? clock.businessDate() : r.closedOn()) : null;
        int rows = jdbc.sql("UPDATE location SET status=?, closed_on=?, updated_by=?, version=version+1 WHERE id=? AND version=?")
                .params(r.status(), closedOn, CurrentUser.id(), id, r.version()).update();
        requireUpdated(rows, "Location " + current.code());
        LocationRow l = row(id);
        String gstin = gstin(l);
        events.locationChanged(l, gstin);
        audit.record("LOCATION_STATUS_CHANGED", "location", id, id, null, r.reason(),
                Map.of("from", current.status(), "to", r.status()));
        return LocationResponse.of(l, gstin);
    }

    /** A registration change (e.g. end date) is re-sent with every location that uses it. */
    @Transactional
    public void republishForRegistration(long gstRegistrationId) {
        String gstin = jdbc.sql("SELECT gstin FROM gst_registration WHERE id=?").param(gstRegistrationId).query(String.class).single();
        jdbc.sql("SELECT " + COLUMNS + " FROM location l WHERE l.gst_registration_id=?").param(gstRegistrationId)
                .query(LocationRow.class).list()
                .forEach(l -> events.locationChanged(l, gstin));
    }

    @Transactional
    public int republishAll() {
        List<LocationRow> rows = all();
        rows.forEach(l -> events.locationChanged(l, gstin(l)));
        return rows.size();
    }

    String gstin(LocationRow l) {
        if (l.gstRegistrationId() == null) {
            return null;
        }
        return jdbc.sql("SELECT gstin FROM gst_registration WHERE id=?").param(l.gstRegistrationId()).query(String.class).single();
    }

    private int countActive(String type) {
        return jdbc.sql("SELECT COUNT(*) FROM location WHERE location_type=? AND status='ACTIVE'").param(type)
                .query(Integer.class).single();
    }

    private static LocationRow mapRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        long gst = rs.getLong("gst_registration_id");
        Long gstId = rs.wasNull() ? null : gst;
        return new LocationRow(rs.getLong("id"), rs.getLong("organization_id"), rs.getString("code"), rs.getString("name"),
                rs.getString("location_type"), rs.getBoolean("stock_holding"), gstId, rs.getString("state_code"),
                rs.getString("address_line1"), rs.getString("address_line2"), rs.getString("city"), rs.getString("district"),
                rs.getString("pincode"), rs.getString("phone"), rs.getString("email"),
                rs.getObject("opened_on", java.time.LocalDate.class), rs.getObject("closed_on", java.time.LocalDate.class),
                rs.getString("status"), rs.getInt("version"));
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}

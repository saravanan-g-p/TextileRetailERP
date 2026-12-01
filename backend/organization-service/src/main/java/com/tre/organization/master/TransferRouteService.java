package com.tre.organization.master;

import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.security.CurrentUser;
import com.tre.organization.location.LocationRow;
import com.tre.organization.location.LocationService;
import com.tre.organization.master.MasterDtos.UpsertTransferRouteRequest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transfer route matrix (BR-TRF-01). Explicit rows win; otherwise the default policy by location type applies:
 * CW to branch, branch to CW and CMU to CW are allowed; branch to branch needs HO approval; anything else is blocked.
 */
@Service
public class TransferRouteService {

    static final int DEFAULT_TRANSIT_DAYS = 3;

    private final JdbcClient jdbc;
    private final LocationService locations;
    private final AuditWriter audit;

    TransferRouteService(JdbcClient jdbc, LocationService locations, AuditWriter audit) {
        this.jdbc = jdbc;
        this.locations = locations;
        this.audit = audit;
    }

    public List<TransferRoute> list() {
        return jdbc.sql("SELECT r.id, r.from_location_id, f.code AS from_code, f.location_type AS from_type, r.to_location_id,"
                        + " t.code AS to_code, t.location_type AS to_type, r.allowed, r.requires_ho_approval, r.expected_transit_days,"
                        + " 'ROUTE' AS source, r.version FROM transfer_route r JOIN location f ON f.id = r.from_location_id"
                        + " JOIN location t ON t.id = r.to_location_id ORDER BY f.code, t.code")
                .query(TransferRoute.class).list();
    }

    public TransferRoute check(long fromId, long toId) {
        LocationRow from = locations.row(fromId);
        LocationRow to = locations.row(toId);
        if (fromId == toId) {
            return new TransferRoute(null, fromId, from.code(), from.locationType(), toId, to.code(), to.locationType(), false,
                    false, 0, "POLICY", null);
        }
        Optional<TransferRoute> explicit = jdbc.sql("SELECT r.id, r.from_location_id, f.code AS from_code, f.location_type AS from_type,"
                        + " r.to_location_id, t.code AS to_code, t.location_type AS to_type, r.allowed, r.requires_ho_approval,"
                        + " r.expected_transit_days, 'ROUTE' AS source, r.version FROM transfer_route r"
                        + " JOIN location f ON f.id = r.from_location_id JOIN location t ON t.id = r.to_location_id"
                        + " WHERE r.from_location_id=? AND r.to_location_id=?")
                .params(fromId, toId).query(TransferRoute.class).optional();
        boolean active = "ACTIVE".equals(from.status()) && "ACTIVE".equals(to.status()) && !from.virtual() && !to.virtual()
                && from.stockHolding() && to.stockHolding();
        if (explicit.isPresent()) {
            TransferRoute e = explicit.get();
            return new TransferRoute(e.id(), fromId, e.fromCode(), e.fromType(), toId, e.toCode(), e.toType(),
                    e.allowed() && active, e.requiresHoApproval(), e.expectedTransitDays(), "ROUTE", e.version());
        }
        String pair = from.locationType() + ">" + to.locationType();
        boolean allowed = switch (pair) {
            case "CENTRAL_WAREHOUSE>BRANCH", "BRANCH>CENTRAL_WAREHOUSE", "MANUFACTURING_UNIT>CENTRAL_WAREHOUSE",
                 "BRANCH>BRANCH" -> true;
            default -> false;
        };
        return new TransferRoute(null, fromId, from.code(), from.locationType(), toId, to.code(), to.locationType(),
                allowed && active, "BRANCH>BRANCH".equals(pair), DEFAULT_TRANSIT_DAYS, "POLICY", null);
    }

    @Transactional
    public TransferRoute upsert(UpsertTransferRouteRequest r) {
        LocationRow from = locations.row(r.fromLocationId());
        LocationRow to = locations.row(r.toLocationId());
        if (from.virtual() || to.virtual() || !from.stockHolding() || !to.stockHolding()) {
            throw BusinessException.unprocessable("ORG-422-ROUTE-LOCATION", "Routes connect stock-holding physical locations only.");
        }
        jdbc.sql("INSERT INTO transfer_route (from_location_id, to_location_id, allowed, requires_ho_approval, expected_transit_days,"
                        + " created_by) VALUES (?,?,?,?,?,?) ON DUPLICATE KEY UPDATE allowed=VALUES(allowed),"
                        + " requires_ho_approval=VALUES(requires_ho_approval), expected_transit_days=VALUES(expected_transit_days),"
                        + " version=version+1")
                .params(r.fromLocationId(), r.toLocationId(), r.allowed(), r.requiresHoApproval(), r.expectedTransitDays(),
                        CurrentUser.id())
                .update();
        audit.record("TRANSFER_ROUTE_SET", "transfer_route", from.code() + ">" + to.code(), null, null, null,
                Map.of("allowed", r.allowed(), "hoApproval", r.requiresHoApproval(), "transitDays", r.expectedTransitDays()));
        return check(r.fromLocationId(), r.toLocationId());
    }
}

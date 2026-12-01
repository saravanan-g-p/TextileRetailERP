package com.tre.sales.override;

import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.security.CurrentUser;
import com.tre.sales.override.OverrideTokens.Grant;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Objects;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Consumes a supervisor override exactly once (BR-APR-03). The token must be bound to this action, reference, location
 * and requesting cashier; the approved value must cover what is being done. The unique grant id in
 * {@code discount_override} makes a second use fail even across terminals.
 */
@Service
public class OverrideService {

    private final OverrideTokens tokens;
    private final JdbcClient jdbc;
    private final AuditWriter audit;

    OverrideService(OverrideTokens tokens, JdbcClient jdbc, AuditWriter audit) {
        this.tokens = tokens;
        this.jdbc = jdbc;
        this.audit = audit;
    }

    /** Checks the token without consuming it (used to read the supervisor's roles before the limit check). */
    public Grant check(String token, String action, String referenceType, String referenceId, long locationId, BigDecimal value) {
        Grant g = tokens.decode(token);
        if (!action.equals(g.action())) {
            throw mismatch("it was given for " + g.action() + ", not " + action);
        }
        if (!referenceType.equals(g.referenceType()) || !referenceId.equals(g.referenceId())) {
            throw mismatch("it was given for another document");
        }
        if (g.locationId() == null || g.locationId() != locationId) {
            throw mismatch("it was given at another location");
        }
        if (!Objects.equals(CurrentUser.id(), g.requestedBy())) {
            throw mismatch("it was requested by another user");
        }
        if (Objects.equals(g.approvedBy(), CurrentUser.id())) {
            throw BusinessException.forbidden("SAL-403-OVERRIDE-SELF", "A supervisor cannot approve their own request.");
        }
        if (value != null && (g.approvedValue() == null || g.approvedValue().compareTo(value) < 0)) {
            throw mismatch("it approves " + (g.approvedValue() == null ? "no value" : g.approvedValue().toPlainString())
                    + ", less than " + value.toPlainString());
        }
        return g;
    }

    /** Records the grant as used; returns the discount_override id. */
    @Transactional(propagation = Propagation.MANDATORY)
    public long consume(Grant g, Long billId, BigDecimal value) {
        var keys = new GeneratedKeyHolder();
        try {
            jdbc.sql("INSERT INTO discount_override (override_grant_id, action, bill_id, reference_id, requested_by, approved_by,"
                            + " approved_value, reason_code) VALUES (?,?,?,?,?,?,?,?)")
                    .params(g.grantId(), g.action(), billId, g.referenceId(), g.requestedBy(), g.approvedBy(), value,
                            g.reasonCode() == null ? "UNSPECIFIED" : g.reasonCode())
                    .update(keys);
        } catch (DuplicateKeyException e) {
            throw BusinessException.conflict("SAL-409-OVERRIDE-USED", "This supervisor approval was already used. Ask for a new one.");
        }
        long id = keys.getKey().longValue();
        audit.record("OVERRIDE_USED", "discount_override", id, g.locationId(), g.reasonCode(), g.action(),
                Map.of("grantId", g.grantId(), "approvedBy", g.approvedBy(), "referenceId", g.referenceId(),
                        "value", value == null ? "" : value.toPlainString()));
        return id;
    }

    private static BusinessException mismatch(String why) {
        return BusinessException.forbidden("SAL-403-OVERRIDE-MISMATCH", "The supervisor approval cannot be used here: " + why + ".");
    }
}

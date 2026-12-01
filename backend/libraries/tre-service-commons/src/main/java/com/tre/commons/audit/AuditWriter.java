package com.tre.commons.audit;

import com.tre.commons.security.CurrentUser;
import com.tre.commons.web.CorrelationId;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Writes {@code audit_log} rows in the same transaction as the change (architecture 05 section 8).
 * Called explicitly from service methods: an explicit call is easier to review and test than an
 * aspect, and the before/after values are known only inside the method (DEC-T34).
 */
public class AuditWriter {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public AuditWriter(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(String action, String entityType, Object entityId, Long locationId, String reasonCode,
            String reasonText, Map<String, ?> changes) {
        String actor = CurrentUser.id();
        String actorType = CurrentUser.SYSTEM.equals(actor) ? "SYSTEM" : (CurrentUser.isUser() ? "USER" : "SERVICE");
        jdbc.update("INSERT INTO audit_log (actor_type, actor_id, action, entity_type, entity_id, location_id, reason_code,"
                        + " reason_text, changes, correlation_id) VALUES (?,?,?,?,?,?,?,?,?,?)",
                actorType, actor, action, entityType, String.valueOf(entityId), locationId, reasonCode, reasonText,
                changes == null || changes.isEmpty() ? null : mapper.writeValueAsString(changes), CorrelationId.current());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(String action, String entityType, Object entityId, Long locationId) {
        record(action, entityType, entityId, locationId, null, null, null);
    }
}

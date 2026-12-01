package com.tre.organization.event;

import com.tre.commons.outbox.OutboxWriter;
import com.tre.organization.calendar.PeriodRow;
import com.tre.organization.location.LocationRow;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * Builds the published payloads. Every payload is a full snapshot of one keyed record, never a delta, so the
 * compacted topics always hold the current state and consumers can upsert blindly (DEC-T08 outbox).
 */
@Component
public class OrgEvents {

    public static final String LOCATION_EVENT = "organization.location-changed";
    public static final String SETTING_EVENT = "organization.setting-changed";
    public static final String PERIOD_EVENT = "organization.period-status-changed";
    public static final String LOCATION_TOPIC = "tre." + LOCATION_EVENT + ".v1";
    public static final String SETTING_TOPIC = "tre." + SETTING_EVENT + ".v1";
    public static final String PERIOD_TOPIC = "tre." + PERIOD_EVENT + ".v1";

    private final OutboxWriter outbox;

    OrgEvents(OutboxWriter outbox) {
        this.outbox = outbox;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void locationChanged(LocationRow l, String gstin) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("locationId", l.id());
        p.put("organizationId", l.organizationId());
        p.put("code", l.code());
        p.put("name", l.name());
        p.put("locationType", l.locationType());
        p.put("stockHolding", l.stockHolding());
        p.put("stateCode", l.stateCode());
        p.put("gstin", gstin);
        p.put("city", l.city());
        p.put("pincode", l.pincode());
        p.put("status", l.status());
        p.put("version", l.version());
        outbox.publish(LOCATION_EVENT, 1, "location", String.valueOf(l.id()), String.valueOf(l.id()), p);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void settingChanged(String settingKey, String scopeType, String scopeRef, LocalDate effectiveFrom,
            LocalDate effectiveTo, JsonNode value) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("settingKey", settingKey);
        p.put("scopeType", scopeType);
        p.put("scopeRef", scopeRef);
        p.put("effectiveFrom", effectiveFrom.toString());
        p.put("effectiveTo", effectiveTo == null ? null : effectiveTo.toString());
        p.put("value", value);
        String key = settingKey + "|" + scopeType + "|" + scopeRef + "|" + effectiveFrom;
        outbox.publish(SETTING_EVENT, 1, "setting", settingKey, key, p);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void periodChanged(String fyCode, String fyStatus, PeriodRow period) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("fyCode", fyCode);
        p.put("financialYearStatus", fyStatus);
        p.put("periodNo", period.periodNo());
        p.put("startDate", period.startDate().toString());
        p.put("endDate", period.endDate().toString());
        p.put("status", period.status());
        String key = fyCode + "-" + period.periodNo();
        outbox.publish(PERIOD_EVENT, 1, "accounting_period", String.valueOf(period.id()), key, p);
    }
}

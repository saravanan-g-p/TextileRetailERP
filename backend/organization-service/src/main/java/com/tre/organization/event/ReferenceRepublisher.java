package com.tre.organization.event;

import com.tre.organization.calendar.CalendarService;
import com.tre.organization.config.OrganizationProperties;
import com.tre.organization.location.LocationService;
import com.tre.organization.setting.SettingService;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Full snapshot of reference data to the compacted topics: on startup (so a migration that adds a setting reaches
 * every consumer) and on demand, for example after restoring a consumer database.
 */
@Component
public class ReferenceRepublisher {

    private static final Logger log = LoggerFactory.getLogger(ReferenceRepublisher.class);

    private final LocationService locations;
    private final SettingService settings;
    private final CalendarService calendar;
    private final OrganizationProperties props;

    ReferenceRepublisher(LocationService locations, SettingService settings, CalendarService calendar,
            OrganizationProperties props) {
        this.locations = locations;
        this.settings = settings;
        this.calendar = calendar;
        this.props = props;
    }

    @Transactional
    public Map<String, Integer> republishAll() {
        Map<String, Integer> counts = Map.of(
                "locations", locations.republishAll(),
                "settings", settings.republishAll(),
                "periods", calendar.republishAll());
        log.info("event.action=reference.republished counts={}", counts);
        return counts;
    }

    @EventListener(ApplicationReadyEvent.class)
    void onStartup() {
        if (!props.republishOnStartup()) {
            return;
        }
        try {
            republishAll();
        } catch (RuntimeException e) {
            // Never block startup: the outbox keeps working, and an admin can trigger /v1/admin/republish.
            log.error("event.action=reference.republish-failed message={}", e.getMessage(), e);
        }
    }

    @RestController
    @RequestMapping("/v1/admin")
    static class Endpoint {

        private final ReferenceRepublisher republisher;

        Endpoint(ReferenceRepublisher republisher) {
            this.republisher = republisher;
        }

        @PostMapping("/republish")
        @PreAuthorize("hasAuthority('ADMIN_SETTINGS_MANAGE')")
        ResponseEntity<Map<String, Integer>> republish() {
            return ResponseEntity.accepted().body(republisher.republishAll());
        }
    }
}

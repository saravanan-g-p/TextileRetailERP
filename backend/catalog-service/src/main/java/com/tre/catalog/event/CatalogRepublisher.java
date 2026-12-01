package com.tre.catalog.event;

import com.tre.catalog.config.CatalogProperties;
import com.tre.catalog.pricing.PriceService;
import com.tre.catalog.product.VariantService;
import com.tre.catalog.tax.TaxRuleService;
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
 * Snapshot of variants, current prices and tax rule sets. Runs at startup when enabled and on demand. With about
 * 2,00,000 SKUs a startup snapshot is roughly that many outbox rows, so production sets
 * {@code tre.catalog.republish-on-startup=false} and uses the admin endpoint after restoring a consumer.
 */
@Component
public class CatalogRepublisher {

    private static final Logger log = LoggerFactory.getLogger(CatalogRepublisher.class);

    private final VariantService variants;
    private final PriceService prices;
    private final TaxRuleService tax;
    private final CatalogProperties props;

    CatalogRepublisher(VariantService variants, PriceService prices, TaxRuleService tax, CatalogProperties props) {
        this.variants = variants;
        this.prices = prices;
        this.tax = tax;
        this.props = props;
    }

    @Transactional
    public Map<String, Integer> republishAll() {
        Map<String, Integer> counts = Map.of("taxRuleSets", tax.republishAll(), "variants", variants.republishAll(),
                "prices", prices.republishAll());
        log.info("event.action=catalog.republished counts={}", counts);
        return counts;
    }

    @EventListener(ApplicationReadyEvent.class)
    void onStartup() {
        if (props.republishOnStartup()) {
            try {
                republishAll();
            } catch (RuntimeException e) {
                log.error("event.action=catalog.republish-failed message={}", e.getMessage(), e);
            }
        }
    }

    @RestController
    @RequestMapping("/v1/admin")
    static class Endpoint {

        private final CatalogRepublisher republisher;

        Endpoint(CatalogRepublisher republisher) {
            this.republisher = republisher;
        }

        @PostMapping("/republish")
        @PreAuthorize("hasAuthority('CATALOG_PRODUCT_MANAGE')")
        ResponseEntity<Map<String, Integer>> republish() {
            return ResponseEntity.accepted().body(republisher.republishAll());
        }
    }
}

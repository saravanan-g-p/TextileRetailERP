package com.tre.catalog.config;

import com.tre.catalog.event.CatalogEvents;
import com.tre.commons.error.ConstraintMessages;
import com.tre.commons.error.ConstraintMessages.Entry;
import com.tre.tax.TaxCalculator;
import java.util.Map;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration(proxyBeanMethods = false)
class CatalogConfig {

    @Bean
    TaxCalculator taxCalculator() {
        return new TaxCalculator();
    }

    @Bean
    NewTopic variantChangedTopic(CatalogProperties p) {
        return compacted(CatalogEvents.VARIANT_TOPIC, p);
    }

    @Bean
    NewTopic priceChangedTopic(CatalogProperties p) {
        return compacted(CatalogEvents.PRICE_TOPIC, p);
    }

    @Bean
    NewTopic taxRuleChangedTopic(CatalogProperties p) {
        return compacted(CatalogEvents.TAX_RULE_TOPIC, p);
    }

    private static NewTopic compacted(String name, CatalogProperties p) {
        return TopicBuilder.name(name).partitions(p.topicPartitions()).replicas(p.topicReplicas()).compact()
                .config("min.compaction.lag.ms", "3600000").build();
    }

    @Bean
    ConstraintMessages constraintMessages() {
        return ConstraintMessages.of(Map.ofEntries(
                Map.entry("uk_hsn_code", new Entry("CAT-409-HSN", "This HSN code already exists.")),
                Map.entry("ck_hsn_code_format", new Entry("CAT-422-HSN", "HSN must have 4, 6 or 8 digits.")),
                Map.entry("uk_category_code", new Entry("CAT-409-CATEGORY", "A category with this code already exists.")),
                Map.entry("uk_category_path", new Entry("CAT-409-CATEGORY-PATH", "A category with this path already exists.")),
                Map.entry("uk_brand_code", new Entry("CAT-409-BRAND", "A brand with this code already exists.")),
                Map.entry("uk_size_scale_code", new Entry("CAT-409-SIZE-SCALE", "A size scale with this code already exists.")),
                Map.entry("uk_size", new Entry("CAT-409-SIZE", "This size already exists in the scale.")),
                Map.entry("uk_color_code", new Entry("CAT-409-COLOR", "A colour with this code already exists.")),
                Map.entry("uk_product_code", new Entry("CAT-409-PRODUCT", "A product with this code already exists.")),
                Map.entry("uk_variant_sku", new Entry("CAT-409-SKU", "This SKU code is already used.")),
                Map.entry("uk_variant_product_size_color", new Entry("CAT-409-VARIANT", "This size and colour combination already exists.")),
                Map.entry("uk_barcode_value", new Entry("CAT-409-BARCODE", "This barcode is already assigned to an item.")),
                Map.entry("uk_barcode_one_primary", new Entry("CAT-409-PRIMARY-BARCODE", "The item already has a primary barcode.")),
                Map.entry("ck_barcode_ean13", new Entry("CAT-422-EAN13", "An EAN-13 barcode has exactly 13 digits.")),
                Map.entry("uk_uom_conversion", new Entry("CAT-409-CONVERSION", "A conversion from this unit already exists.")),
                Map.entry("uk_price_list_item", new Entry("CAT-409-PRICE", "A price already starts at this time for this item and location.")),
                Map.entry("uk_tax_rule", new Entry("CAT-409-TAX-RULE", "A tax rule already starts on this date for this HSN.")),
                Map.entry("ck_product_roll_settings", new Entry("CAT-422-ROLL-SETTINGS", "Roll-tracked fabric needs a minimum cut and cut increment."))));
    }
}

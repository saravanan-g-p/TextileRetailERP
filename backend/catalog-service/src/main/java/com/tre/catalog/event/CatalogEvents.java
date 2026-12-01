package com.tre.catalog.event;

import com.tre.catalog.pricing.PricingDtos.PriceItem;
import com.tre.catalog.product.VariantView;
import com.tre.catalog.tax.TaxDtos.TaxRuleRow;
import com.tre.commons.outbox.OutboxWriter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Full-snapshot payloads on compacted topics (one key per variant, price slot and HSN rule set). */
@Component
public class CatalogEvents {

    public static final String VARIANT_EVENT = "catalog.variant-changed";
    public static final String PRICE_EVENT = "catalog.price-changed";
    public static final String TAX_RULE_EVENT = "catalog.tax-rule-changed";
    public static final String VARIANT_TOPIC = "tre." + VARIANT_EVENT + ".v1";
    public static final String PRICE_TOPIC = "tre." + PRICE_EVENT + ".v1";
    public static final String TAX_RULE_TOPIC = "tre." + TAX_RULE_EVENT + ".v1";

    private final OutboxWriter outbox;

    CatalogEvents(OutboxWriter outbox) {
        this.outbox = outbox;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void variantChanged(VariantView v, List<String> barcodes) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("variantId", v.variantId());
        p.put("skuCode", v.skuCode());
        p.put("productId", v.productId());
        p.put("productCode", v.productCode());
        p.put("productName", v.productName());
        p.put("categoryCode", v.categoryCode());
        p.put("productClass", v.productClass());
        p.put("qcRequired", v.qcRequired());
        p.put("hsnCode", v.hsnCode());
        p.put("stockUom", v.stockUom());
        p.put("uomDecimals", v.uomDecimals());
        p.put("trackingType", v.trackingType());
        p.put("minCutLength", v.minCutLength());
        p.put("cutIncrement", v.cutIncrement());
        p.put("mrp", v.mrp());
        p.put("mrpApplicable", v.mrpApplicable());
        p.put("sizeCode", v.sizeCode());
        p.put("colorCode", v.colorCode());
        p.put("active", v.active());
        p.put("variantStatus", v.variantStatus());
        p.put("productStatus", v.productStatus());
        p.put("barcodes", barcodes);
        p.put("version", v.version());
        String id = String.valueOf(v.variantId());
        outbox.publish(VARIANT_EVENT, 1, "variant", id, id, p);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void priceChanged(PriceItem i, String skuCode) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("priceItemId", i.id());
        p.put("variantId", i.variantId());
        p.put("skuCode", skuCode);
        p.put("locationId", i.locationId());
        p.put("sellingPrice", i.sellingPrice());
        p.put("remnantPrice", i.remnantPrice());
        p.put("taxInclusive", true);
        p.put("effectiveFrom", i.effectiveFrom().toString());
        p.put("effectiveTo", i.effectiveTo() == null ? null : i.effectiveTo().toString());
        String key = i.variantId() + "|" + i.locationId() + "|" + i.effectiveFrom();
        outbox.publish(PRICE_EVENT, 1, "price_list_item", String.valueOf(i.id()), key, p);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void taxRuleChanged(String hsnCode, List<TaxRuleRow> slabs) {
        TaxRuleRow first = slabs.getFirst();
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("hsnCode", hsnCode);
        p.put("effectiveFrom", first.effectiveFrom().toString());
        p.put("effectiveTo", first.effectiveTo() == null ? null : first.effectiveTo().toString());
        p.put("valueBasis", first.valueBasis());
        p.put("slabs", slabs.stream().map(s -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("minValue", s.slabMin());
            m.put("maxValue", s.slabMax());
            m.put("gstRate", s.gstRate());
            m.put("cessRate", s.cessRate());
            return m;
        }).toList());
        p.put("notificationRef", first.notificationRef());
        p.put("verified", slabs.stream().allMatch(s -> s.verifiedBy() != null));
        String key = hsnCode + "|" + first.effectiveFrom();
        outbox.publish(TAX_RULE_EVENT, 1, "tax_rule", key, key, p);
    }
}

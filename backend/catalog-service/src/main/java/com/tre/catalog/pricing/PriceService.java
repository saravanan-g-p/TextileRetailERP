package com.tre.catalog.pricing;

import com.tre.catalog.event.CatalogEvents;
import com.tre.catalog.pricing.PricingDtos.EffectivePrice;
import com.tre.catalog.pricing.PricingDtos.EffectivePricesResponse;
import com.tre.catalog.pricing.PricingDtos.PriceItem;
import com.tre.catalog.pricing.PricingDtos.SetPriceRequest;
import com.tre.catalog.pricing.PricingDtos.SetPriceResponse;
import com.tre.catalog.product.VariantService;
import com.tre.catalog.product.VariantView;
import com.tre.catalog.tax.TaxRuleService;
import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.reference.RefLocation;
import com.tre.commons.reference.ReferenceData;
import com.tre.commons.security.CurrentUser;
import com.tre.commons.time.BusinessClock;
import com.tre.tax.TaxCalculator;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Effective-dated, tax-inclusive selling prices on the RETAIL list, with optional branch overrides (location id;
 * 0 = all branches). Selling price never exceeds MRP (BR-PRC-02). A price in a GST slab gap is accepted with a
 * warning; the POS applies the configured gap policy (BR-TAX-09, provisional).
 */
@Service
public class PriceService {

    static final String LIST_CODE = "RETAIL";
    private static final String ITEM_COLUMNS = "id, variant_id, location_id, selling_price, remnant_price, effective_from,"
            + " effective_to, change_reason, created_by, version";

    private final JdbcClient jdbc;
    private final AuditWriter audit;
    private final CatalogEvents events;
    private final VariantService variants;
    private final TaxRuleService tax;
    private final TaxCalculator calculator;
    private final ReferenceData reference;
    private final Clock clock;

    PriceService(JdbcClient jdbc, AuditWriter audit, CatalogEvents events, VariantService variants, TaxRuleService tax,
            TaxCalculator calculator, ReferenceData reference, Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.events = events;
        this.variants = variants;
        this.tax = tax;
        this.calculator = calculator;
        this.reference = reference;
        this.clock = clock;
    }

    @Transactional
    public SetPriceResponse set(SetPriceRequest r) {
        VariantView v = variants.view(r.variantId());
        long locationId = r.locationId() == null ? 0 : r.locationId();
        if (locationId != 0) {
            RefLocation loc = reference.requireActiveLocation(locationId);
            if (!"BRANCH".equals(loc.locationType())) {
                throw BusinessException.unprocessable("CAT-422-PRICE-LOCATION", "Price overrides are set per branch.");
            }
        }
        if (v.mrpApplicable() && v.mrp() != null && r.sellingPrice().compareTo(v.mrp()) > 0) {
            throw BusinessException.unprocessable("CAT-422-PRICE-ABOVE-MRP",
                    "Selling price " + r.sellingPrice().toPlainString() + " is above the MRP " + v.mrp().toPlainString() + " (BR-PRC-02).");
        }
        if (r.remnantPrice() != null) {
            if (!"ROLL".equals(v.trackingType())) {
                throw BusinessException.unprocessable("CAT-422-REMNANT", "Remnant prices apply only to roll-tracked fabric.");
            }
            if (r.remnantPrice().compareTo(r.sellingPrice()) > 0) {
                throw BusinessException.unprocessable("CAT-422-REMNANT", "The remnant price cannot be above the normal price.");
            }
        }
        LocalDateTime now = LocalDateTime.now(clock.withZone(ZoneOffset.UTC)).truncatedTo(ChronoUnit.MICROS);
        LocalDateTime from = r.effectiveFrom() == null ? now : r.effectiveFrom().truncatedTo(ChronoUnit.MICROS);
        if (from.isBefore(now.minusMinutes(1))) {
            throw BusinessException.unprocessable("CAT-422-PRICE-BACKDATE", "Prices take effect now or later, not in the past.");
        }
        long listId = jdbc.sql("SELECT id FROM price_list WHERE code=? FOR UPDATE").param(LIST_CODE).query(Long.class).single();
        Integer later = jdbc.sql("SELECT COUNT(*) FROM price_list_item WHERE price_list_id=? AND variant_id=? AND location_id=?"
                        + " AND effective_from >= ?").params(listId, v.variantId(), locationId, from).query(Integer.class).single();
        if (later > 0) {
            throw BusinessException.conflict("CAT-409-PRICE-FUTURE",
                    "A price for this item and location already starts at or after that time.");
        }
        List<PriceItem> closing = jdbc.sql("SELECT " + ITEM_COLUMNS + " FROM price_list_item WHERE price_list_id=? AND variant_id=?"
                        + " AND location_id=? AND effective_from < ? AND (effective_to IS NULL OR effective_to > ?)")
                .params(listId, v.variantId(), locationId, from, from).query(PriceItem.class).list();
        for (PriceItem c : closing) {
            jdbc.sql("UPDATE price_list_item SET effective_to=?, version=version+1 WHERE id=?").params(from, c.id()).update();
            events.priceChanged(item(c.id()), v.skuCode());
        }
        var keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO price_list_item (price_list_id, variant_id, location_id, selling_price, remnant_price, effective_from,"
                        + " change_reason, created_by) VALUES (?,?,?,?,?,?,?,?)")
                .params(listId, v.variantId(), locationId, r.sellingPrice(), r.remnantPrice(), from,
                        r.changeReason() == null || r.changeReason().isBlank() ? null : r.changeReason().strip(), CurrentUser.id())
                .update(keys);
        PriceItem created = item(keys.getKey().longValue());
        events.priceChanged(created, v.skuCode());
        Map<String, Object> changes = new HashMap<>();
        changes.put("sku", v.skuCode());
        changes.put("locationId", locationId);
        changes.put("from", closing.isEmpty() ? null : closing.getFirst().sellingPrice());
        changes.put("to", r.sellingPrice());
        audit.record("PRICE_SET", "variant", v.variantId(), locationId == 0 ? null : locationId, null, r.changeReason(), changes);
        return new SetPriceResponse(created, gapWarning(v, created));
    }

    String gapWarning(VariantView v, PriceItem p) {
        var date = p.effectiveFrom().atOffset(ZoneOffset.UTC).atZoneSameInstant(BusinessClock.BUSINESS_ZONE).toLocalDate();
        return tax.ruleSetOn(v.hsnCode(), date)
                .filter(rules -> calculator.isInSlabGap(p.sellingPrice(), rules))
                .map(rules -> "Price " + p.sellingPrice().toPlainString() + " falls in a GST slab gap for HSN " + v.hsnCode()
                        + ". The POS will apply the configured gap policy (BR-TAX-09, provisional until the CA confirms).")
                .orElse(null);
    }

    public List<PriceItem> history(long variantId) {
        return jdbc.sql("SELECT " + ITEM_COLUMNS + " FROM price_list_item WHERE variant_id=? ORDER BY location_id, effective_from DESC"
                + " LIMIT 500").param(variantId).query(PriceItem.class).list();
    }

    public EffectivePricesResponse effective(List<Long> variantIds, long locationId, LocalDateTime at) {
        if (variantIds.isEmpty() || variantIds.size() > 500) {
            throw BusinessException.badRequest("CAT-400-BATCH", "Ask for 1 to 500 items.");
        }
        LocalDateTime t = at == null ? LocalDateTime.now(clock.withZone(ZoneOffset.UTC)) : at;
        Map<Long, PriceItem> branch = new HashMap<>();
        Map<Long, PriceItem> org = new HashMap<>();
        jdbc.sql("SELECT i.id, i.variant_id, i.location_id, i.selling_price, i.remnant_price, i.effective_from, i.effective_to,"
                        + " i.change_reason, i.created_by, i.version FROM price_list_item i JOIN price_list l ON l.id = i.price_list_id"
                        + " WHERE l.code = :list AND i.variant_id IN (:ids) AND i.location_id IN (0, :loc) AND i.effective_from <= :t"
                        + " AND (i.effective_to IS NULL OR i.effective_to > :t)")
                .param("list", LIST_CODE).param("ids", variantIds).param("loc", locationId).param("t", t)
                .query(PriceItem.class).list()
                .forEach(p -> (p.locationId() == 0 ? org : branch).put(p.variantId(), p));
        List<EffectivePrice> out = new ArrayList<>();
        for (VariantView v : variants.batch(variantIds)) {
            PriceItem p = branch.getOrDefault(v.variantId(), org.get(v.variantId()));
            String status = !v.active() ? "NOT_SELLABLE" : p == null ? "NO_PRICE" : "OK";
            out.add(new EffectivePrice(v.variantId(), v.skuCode(), v.mrp(), p == null ? null : p.sellingPrice(),
                    p == null ? null : p.remnantPrice(), p == null ? null : p.id(), p != null && p.locationId() != 0,
                    p == null ? null : p.effectiveFrom(), status));
        }
        long listId = jdbc.sql("SELECT id FROM price_list WHERE code=?").param(LIST_CODE).query(Long.class).single();
        return new EffectivePricesResponse(locationId, t, true, listId, LIST_CODE, out);
    }

    @Transactional
    public int republishAll() {
        List<PriceItem> current = jdbc.sql("SELECT " + ITEM_COLUMNS + " FROM price_list_item WHERE effective_to IS NULL"
                + " OR effective_to > UTC_TIMESTAMP(6)").query(PriceItem.class).list();
        Map<Long, String> skus = new HashMap<>();
        for (PriceItem p : current) {
            String sku = skus.computeIfAbsent(p.variantId(), id -> variants.view(id).skuCode());
            events.priceChanged(p, sku);
        }
        return current.size();
    }

    private PriceItem item(long id) {
        return jdbc.sql("SELECT " + ITEM_COLUMNS + " FROM price_list_item WHERE id=?").param(id).query(PriceItem.class).single();
    }
}

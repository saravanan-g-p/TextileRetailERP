package com.tre.catalog.tax;

import com.tre.catalog.product.VariantService;
import com.tre.catalog.product.VariantView;
import com.tre.catalog.tax.TaxDtos.QuoteLine;
import com.tre.catalog.tax.TaxDtos.QuoteLineResult;
import com.tre.catalog.tax.TaxDtos.QuoteRequest;
import com.tre.catalog.tax.TaxDtos.QuoteResponse;
import com.tre.commons.error.BusinessException;
import com.tre.commons.reference.RefLocation;
import com.tre.commons.reference.ReferenceData;
import com.tre.commons.time.BusinessClock;
import com.tre.tax.GapPolicy;
import com.tre.tax.PriceMode;
import com.tre.tax.SupplyType;
import com.tre.tax.TaxCalculationException;
import com.tre.tax.TaxCalculator;
import com.tre.tax.TaxLineRequest;
import com.tre.tax.TaxLineResult;
import com.tre.tax.TaxPolicy;
import com.tre.tax.TaxRuleSet;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * Preview of GST for tax-inclusive lines (pricing screens, POS line preview). Uses the same tre-tax-core engine and
 * the same gap-policy setting as the sales finalisation, so a preview and the final invoice agree.
 */
@Service
public class TaxQuoteService {

    public static final String GAP_POLICY_SETTING = "tax.inclusive-slab-gap.policy";

    private final TaxRuleService rules;
    private final VariantService variants;
    private final ReferenceData reference;
    private final TaxCalculator calculator;
    private final BusinessClock clock;

    TaxQuoteService(TaxRuleService rules, VariantService variants, ReferenceData reference, TaxCalculator calculator,
            BusinessClock clock) {
        this.rules = rules;
        this.variants = variants;
        this.reference = reference;
        this.calculator = calculator;
        this.clock = clock;
    }

    public QuoteResponse quote(QuoteRequest r) {
        LocalDate date = r.date() == null ? clock.businessDate() : r.date();
        RefLocation location = reference.requireActiveLocation(r.locationId());
        if (location.stateCode() == null) {
            throw BusinessException.unprocessable("CAT-422-LOCATION-STATE", "Location " + location.code() + " has no GST state.");
        }
        SupplyType supply = SupplyType.of(location.stateCode(),
                r.placeOfSupplyStateCode() == null ? location.stateCode() : r.placeOfSupplyStateCode());
        GapPolicy gapPolicy = gapPolicy(date, r.locationId());
        Map<Long, VariantView> items = variants.batch(r.lines().stream().map(QuoteLine::variantId).distinct().toList()).stream()
                .collect(Collectors.toMap(VariantView::variantId, Function.identity()));
        Map<String, TaxRuleSet> ruleCache = new HashMap<>();
        List<QuoteLineResult> out = new ArrayList<>();
        BigDecimal taxable = BigDecimal.ZERO;
        BigDecimal taxTotal = BigDecimal.ZERO;
        BigDecimal grand = BigDecimal.ZERO;
        for (QuoteLine line : r.lines()) {
            VariantView v = items.get(line.variantId());
            if (v == null) {
                throw BusinessException.unprocessable("CAT-422-VARIANT", "Item " + line.variantId() + " does not exist.");
            }
            TaxRuleSet set = ruleCache.computeIfAbsent(v.hsnCode(), hsn -> rules.requireRuleSetOn(hsn, date));
            TaxLineResult t;
            try {
                t = calculator.calculate(new TaxLineRequest(line.lineRef(), line.quantity(), line.amount(), set),
                        new TaxPolicy(PriceMode.INCLUSIVE, supply, gapPolicy));
            } catch (TaxCalculationException e) {
                throw BusinessException.unprocessable(e.getCode(), "Line " + e.getLineRef() + ": " + e.getMessage());
            }
            out.add(new QuoteLineResult(line.lineRef(), v.variantId(), v.hsnCode(), line.quantity(), line.amount(), t.taxableValue(),
                    t.gstRate(), t.cgstAmount(), t.sgstAmount(), t.igstAmount(), t.cessAmount(), t.lineTotal(), t.slabGapApplied(),
                    t.warning()));
            taxable = taxable.add(t.taxableValue());
            taxTotal = taxTotal.add(t.totalTax());
            grand = grand.add(t.lineTotal());
        }
        return new QuoteResponse(date, supply.name(), gapPolicy.name(), true, out, taxable, taxTotal, grand);
    }

    /** BR-TAX-09: read from the organisation setting copy, never assumed in code. */
    GapPolicy gapPolicy(LocalDate date, Long locationId) {
        String value = reference.stringSetting(GAP_POLICY_SETTING, date, locationId);
        try {
            return GapPolicy.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw BusinessException.unprocessable("CAT-422-GAP-POLICY", "Setting " + GAP_POLICY_SETTING + " has unknown value " + value + ".");
        }
    }
}

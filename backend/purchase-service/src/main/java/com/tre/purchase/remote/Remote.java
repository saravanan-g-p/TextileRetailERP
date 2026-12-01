package com.tre.purchase.remote;

import com.tre.commons.error.BusinessException;
import com.tre.commons.feign.RemoteCalls;
import com.tre.purchase.remote.CatalogClient.Conversion;
import com.tre.purchase.remote.CatalogClient.TaxRuleRow;
import com.tre.purchase.remote.CatalogClient.Variant;
import com.tre.purchase.remote.OrganizationClient.ApprovalBand;
import com.tre.purchase.remote.OrganizationClient.ApprovalResolution;
import com.tre.tax.TaxRuleSet;
import com.tre.tax.TaxSlab;
import com.tre.tax.ValueBasis;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * All synchronous calls purchase makes, wrapped in {@link RemoteCalls} (circuit breaker, retries for reads, upstream
 * business errors passed through). Every call here is a read, so all are marked repeatable.
 */
@Component
public class Remote {

    public static final String PO_DOCUMENT_TYPE = "PURCHASE_ORDER";
    private static final int BATCH = 500;

    private final CatalogClient catalog;
    private final OrganizationClient organization;
    private final RemoteCalls calls;

    Remote(CatalogClient catalog, OrganizationClient organization, RemoteCalls calls) {
        this.catalog = catalog;
        this.organization = organization;
        this.calls = calls;
    }

    /** Variants by id; fails with PUR-422-VARIANT when one does not exist. */
    public Map<Long, Variant> variants(Collection<Long> ids) {
        List<Long> distinct = ids.stream().distinct().toList();
        List<Variant> found = new ArrayList<>();
        for (int i = 0; i < distinct.size(); i += BATCH) {
            List<Long> chunk = distinct.subList(i, Math.min(distinct.size(), i + BATCH));
            found.addAll(calls.call("catalog", true, () -> catalog.variants(new CatalogClient.BatchRequest(chunk))));
        }
        Map<Long, Variant> map = found.stream().collect(Collectors.toMap(Variant::variantId, Function.identity(), (a, b) -> a,
                LinkedHashMap::new));
        for (Long id : distinct) {
            if (!map.containsKey(id)) {
                throw BusinessException.unprocessable("PUR-422-VARIANT", "Item " + id + " does not exist in the catalog.");
            }
        }
        return map;
    }

    public TaxRuleSet taxRules(String hsnCode, LocalDate on) {
        List<TaxRuleRow> rows = calls.call("catalog", true, () -> catalog.taxRules(hsnCode, on.toString()));
        if (rows == null || rows.isEmpty()) {
            throw BusinessException.unprocessable("PUR-422-NO-TAX-RULE",
                    "HSN " + hsnCode + " has no GST rule effective on " + on + ". A tax reviewer must enter it in the catalog first.");
        }
        return new TaxRuleSet(hsnCode, ValueBasis.valueOf(rows.getFirst().valueBasis()), rows.stream()
                .map(r -> new TaxSlab(r.slabMin(), r.slabMax(), r.gstRate(), r.cessRate())).toList());
    }

    /** Factor from {@code fromUom} to the product's stock unit, for purchase use. */
    public BigDecimal purchaseConversion(long productId, String fromUom, String stockUom) {
        if (fromUom.equals(stockUom)) {
            return BigDecimal.ONE;
        }
        List<Conversion> rows = calls.call("catalog", true, () -> catalog.conversions(productId));
        return rows.stream()
                .filter(c -> c.active() && fromUom.equals(c.fromUom()) && stockUom.equals(c.toUom())
                        && ("PURCHASE".equals(c.usageType()) || "BOTH".equals(c.usageType())))
                .map(Conversion::factor)
                .findFirst()
                .orElseThrow(() -> BusinessException.unprocessable("PUR-422-UOM",
                        "No purchase conversion from " + fromUom + " to " + stockUom + " is set up for this product."));
    }

    public Approval resolvePoApproval(BigDecimal amount, LocalDate on) {
        ApprovalResolution r = calls.call("organization", true, () -> organization.resolveApproval(PO_DOCUMENT_TYPE, amount, on.toString()));
        if (r == null || r.matched() == null) {
            throw BusinessException.unprocessable("PUR-422-NO-APPROVAL-BAND",
                    "No purchase-order approval band covers " + amount.toPlainString() + ". An administrator must complete the bands.");
        }
        return new Approval(r.matched(), r.bands() == null ? List.of(r.matched()) : r.bands());
    }

    public void requireOpenPeriod(LocalDate date) {
        OrganizationClient.PeriodStatus s = calls.call("organization", true, () -> organization.periodStatus(date.toString()));
        if (s == null || !s.open()) {
            throw BusinessException.unprocessable("PUR-422-PERIOD-CLOSED",
                    "The accounting period for " + date + " is not open, so stock cannot be received on that date.");
        }
    }

    /**
     * The band that applies and the full band list. An approver qualifies when they hold the matched band's role or the
     * role of any higher band (a director can approve what a manager can).
     */
    public record Approval(ApprovalBand matched, List<ApprovalBand> bands) {

        public java.util.Set<String> qualifyingRoles() {
            return bands.stream()
                    .filter(b -> b.stepNo() == matched.stepNo() && b.minAmount().compareTo(matched.minAmount()) >= 0)
                    .map(ApprovalBand::approverRoleCode)
                    .collect(Collectors.toCollection(java.util.LinkedHashSet::new));
        }
    }
}

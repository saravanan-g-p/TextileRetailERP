package com.tre.sales.remote;

import com.tre.commons.error.BusinessException;
import com.tre.commons.feign.RemoteCalls;
import com.tre.sales.remote.CatalogClient.EffectivePrice;
import com.tre.sales.remote.CatalogClient.EffectivePrices;
import com.tre.sales.remote.CatalogClient.TaxRuleRow;
import com.tre.sales.remote.CatalogClient.Variant;
import com.tre.sales.remote.InventoryClient.Reservation;
import com.tre.sales.remote.InventoryClient.ReserveRequest;
import com.tre.sales.remote.InventoryClient.Roll;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Every synchronous call sales makes, wrapped in {@link RemoteCalls} (circuit breaker, retries for repeatable calls,
 * upstream business errors passed through with their own code and message).
 */
@Component
public class Remote {

    public static final String RESERVATION_REF_TYPE = "POS_BILL_LINE";

    private final CatalogClient catalog;
    private final InventoryClient inventory;
    private final RemoteCalls calls;

    Remote(CatalogClient catalog, InventoryClient inventory, RemoteCalls calls) {
        this.catalog = catalog;
        this.inventory = inventory;
        this.calls = calls;
    }

    /** Item by barcode or SKU; empty when catalog does not know the code. */
    public Optional<Variant> lookup(String code) {
        try {
            return Optional.of(calls.call("catalog", true, () -> catalog.lookup(code)));
        } catch (BusinessException e) {
            if (e.getStatus() == HttpStatus.NOT_FOUND) {
                return Optional.empty();
            }
            throw e;
        }
    }

    public Variant variant(long variantId) {
        List<Variant> found = calls.call("catalog", true, () -> catalog.variants(new CatalogClient.BatchRequest(List.of(variantId))));
        return found.stream().filter(v -> v.variantId() == variantId).findFirst()
                .orElseThrow(() -> BusinessException.unprocessable("SAL-422-VARIANT", "Item " + variantId + " does not exist in the catalog."));
    }

    /** Roll by barcode; empty when inventory has no such roll. */
    public Optional<Roll> roll(String barcode) {
        try {
            return Optional.of(calls.call("inventory", true, () -> inventory.roll(barcode)));
        } catch (BusinessException e) {
            if (e.getStatus() == HttpStatus.NOT_FOUND) {
                return Optional.empty();
            }
            throw e;
        }
    }

    public PriceQuote price(long variantId, long locationId, LocalDateTime atUtc) {
        EffectivePrices r = calls.call("catalog", true, () -> catalog.prices(List.of(variantId), locationId, atUtc.toString()));
        EffectivePrice p = r.prices().stream().filter(x -> x.variantId() == variantId).findFirst().orElse(null);
        if (p == null || "NOT_SELLABLE".equals(p.status())) {
            throw BusinessException.unprocessable("SAL-422-NOT-SELLABLE", "This item is not active for sale.");
        }
        if (!"OK".equals(p.status()) || p.sellingPrice() == null) {
            throw BusinessException.unprocessable("SAL-422-NO-PRICE",
                    "Item " + p.skuCode() + " has no selling price at this branch. Ask the pricing team to set one.");
        }
        if (r.priceListId() == null) {
            throw BusinessException.unprocessable("SAL-422-NO-PRICE-LIST", "Catalog did not name the price list. Update catalog-service.");
        }
        return new PriceQuote(r.priceListId(), p);
    }

    /** Reservation call: repeatable because inventory is idempotent on refType + refId. */
    public Reservation reserve(String lineUuid, long variantId, long locationId, String zone, String rollBarcode, BigDecimal quantity) {
        return calls.call("inventory", true, () -> inventory.reserve(new ReserveRequest(RESERVATION_REF_TYPE, lineUuid, variantId,
                locationId, zone, rollBarcode, quantity, null)));
    }

    public void release(long reservationId, String reason) {
        calls.call("inventory", true, () -> inventory.release(reservationId, new InventoryClient.ReleaseRequest(reason)));
    }

    public List<TaxRuleRow> taxRules(String hsnCode, LocalDate on) {
        List<TaxRuleRow> rows = calls.call("catalog", true, () -> catalog.taxRules(hsnCode, on.toString()));
        if (rows == null || rows.isEmpty()) {
            throw BusinessException.unprocessable("SAL-422-NO-TAX-RULE",
                    "HSN " + hsnCode + " has no GST rule effective on " + on + ". A tax reviewer must enter it in the catalog first.");
        }
        return rows;
    }

    public record PriceQuote(long priceListId, EffectivePrice price) {
    }
}

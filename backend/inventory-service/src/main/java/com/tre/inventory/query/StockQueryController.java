package com.tre.inventory.query;

import com.tre.commons.api.PageResponse;
import com.tre.inventory.query.StockViews.BalanceRow;
import com.tre.inventory.query.StockViews.LedgerRow;
import com.tre.inventory.query.StockViews.RollRow;
import com.tre.inventory.query.StockViews.ValuationRow;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class StockQueryController {

    private static final String VIEW = "hasAnyAuthority('INVENTORY_VIEW','POS_BILL','TRANSFER_REQUEST','TRANSFER_DISPATCH','TRANSFER_RECEIVE')";
    private final StockQueryService queries;

    StockQueryController(StockQueryService queries) {
        this.queries = queries;
    }

    @GetMapping("/v1/balances")
    @PreAuthorize(VIEW)
    PageResponse<BalanceRow> balances(@RequestParam(required = false) Long locationId, @RequestParam(required = false) Long variantId,
            @RequestParam(required = false) String zone, @RequestParam(defaultValue = "false") boolean includeZero,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "100") int size) {
        return queries.balances(locationId, variantId, zone, includeZero, page, size);
    }

    @GetMapping("/v1/rolls")
    @PreAuthorize(VIEW)
    PageResponse<RollRow> rolls(@RequestParam(required = false) Long locationId, @RequestParam(required = false) Long variantId,
            @RequestParam(required = false) String status, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "100") int size) {
        return queries.rolls(locationId, variantId, status, page, size);
    }

    @GetMapping("/v1/rolls/{barcode}")
    @PreAuthorize(VIEW)
    RollRow roll(@PathVariable String barcode) {
        return queries.roll(barcode);
    }

    @GetMapping("/v1/ledger")
    @PreAuthorize("hasAuthority('INVENTORY_VIEW')")
    PageResponse<LedgerRow> ledger(@RequestParam(required = false) Long variantId, @RequestParam(required = false) Long locationId,
            @RequestParam(required = false) String sourceDocType, @RequestParam(required = false) Long sourceDocId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "100") int size) {
        return queries.ledger(variantId, locationId, sourceDocType, sourceDocId, from, to, page, size);
    }

    /** Stock value at moving average cost; cost figures are limited to roles with INVENTORY_VIEW. */
    @GetMapping("/v1/reports/stock-valuation")
    @PreAuthorize("hasAuthority('INVENTORY_VIEW')")
    PageResponse<ValuationRow> valuation(@RequestParam(required = false) Long locationId, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "100") int size) {
        return queries.valuation(locationId, page, size);
    }
}

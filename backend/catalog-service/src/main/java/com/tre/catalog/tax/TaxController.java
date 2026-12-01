package com.tre.catalog.tax;

import com.tre.catalog.tax.TaxDtos.CreateHsnRequest;
import com.tre.catalog.tax.TaxDtos.Hsn;
import com.tre.catalog.tax.TaxDtos.QuoteRequest;
import com.tre.catalog.tax.TaxDtos.QuoteResponse;
import com.tre.catalog.tax.TaxDtos.ReplaceTaxRulesRequest;
import com.tre.catalog.tax.TaxDtos.TaxRuleRow;
import com.tre.catalog.tax.TaxDtos.TaxRuleSetView;
import com.tre.commons.time.BusinessClock;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1")
class TaxController {

    private final TaxRuleService rules;
    private final TaxQuoteService quotes;
    private final BusinessClock clock;

    TaxController(TaxRuleService rules, TaxQuoteService quotes, BusinessClock clock) {
        this.rules = rules;
        this.quotes = quotes;
        this.clock = clock;
    }

    @GetMapping("/hsn")
    @PreAuthorize("hasAuthority('CATALOG_VIEW')")
    List<Hsn> hsn(@RequestParam(required = false) String q) {
        return rules.hsnCodes(q);
    }

    @PostMapping("/hsn")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('CATALOG_TAX_MANAGE')")
    Hsn createHsn(@Valid @RequestBody CreateHsnRequest request) {
        return rules.createHsn(request);
    }

    @GetMapping("/hsn/{code}/tax-rules")
    @PreAuthorize("hasAuthority('CATALOG_VIEW')")
    List<TaxRuleSetView> ruleSets(@PathVariable String code) {
        return rules.ruleSets(code);
    }

    @GetMapping("/hsn/{code}/tax-rules/effective")
    @PreAuthorize("hasAuthority('CATALOG_VIEW')")
    List<TaxRuleRow> effective(@PathVariable String code,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate on) {
        return rules.rowsOn(code, on == null ? clock.businessDate() : on);
    }

    @PutMapping("/hsn/{code}/tax-rules")
    @PreAuthorize("hasAuthority('CATALOG_TAX_MANAGE')")
    TaxRuleSetView replace(@PathVariable String code, @Valid @RequestBody ReplaceTaxRulesRequest request) {
        return rules.replace(code, request);
    }

    @PostMapping("/tax/quote")
    @PreAuthorize("hasAuthority('CATALOG_VIEW')")
    QuoteResponse quote(@Valid @RequestBody QuoteRequest request) {
        return quotes.quote(request);
    }
}

package com.tre.catalog.pricing;

import com.tre.catalog.pricing.PricingDtos.EffectivePricesResponse;
import com.tre.catalog.pricing.PricingDtos.PriceItem;
import com.tre.catalog.pricing.PricingDtos.SetPriceRequest;
import com.tre.catalog.pricing.PricingDtos.SetPriceResponse;
import jakarta.validation.Valid;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/prices")
class PriceController {

    private final PriceService service;

    PriceController(PriceService service) {
        this.service = service;
    }

    @PutMapping
    @PreAuthorize("hasAuthority('CATALOG_PRICE_MANAGE')")
    SetPriceResponse set(@Valid @RequestBody SetPriceRequest request) {
        return service.set(request);
    }

    @GetMapping("/history")
    @PreAuthorize("hasAuthority('CATALOG_VIEW')")
    List<PriceItem> history(@RequestParam long variantId) {
        return service.history(variantId);
    }

    /** at is UTC (ISO local date-time); empty means now. */
    @GetMapping("/effective")
    @PreAuthorize("hasAuthority('CATALOG_VIEW')")
    EffectivePricesResponse effective(@RequestParam List<Long> variantIds, @RequestParam(defaultValue = "0") long locationId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime at) {
        return service.effective(variantIds, locationId, at);
    }
}

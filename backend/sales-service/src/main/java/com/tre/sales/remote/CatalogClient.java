package com.tre.sales.remote;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

/** Catalog reads used at the POS. The cashier's token is relayed, so catalog applies the cashier's own permissions. */
@FeignClient(name = "catalog-service", contextId = "catalogClient")
public interface CatalogClient {

    @GetMapping("/v1/variants/lookup")
    Variant lookup(@RequestParam("barcode") String barcode);

    @PostMapping("/v1/variants/batch")
    List<Variant> variants(@RequestBody BatchRequest request);

    /** Dates and times are sent as ISO strings: Feign would otherwise format them with the JVM locale. */
    @GetMapping("/v1/prices/effective")
    EffectivePrices prices(@RequestParam("variantIds") List<Long> variantIds, @RequestParam("locationId") long locationId,
            @RequestParam("at") String isoUtcDateTime);

    @GetMapping("/v1/hsn/{code}/tax-rules/effective")
    List<TaxRuleRow> taxRules(@PathVariable("code") String hsnCode, @RequestParam("on") String isoDate);

    record BatchRequest(List<Long> ids) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Variant(long variantId, String skuCode, long productId, String productCode, String productName, String categoryCode,
            String hsnCode, String stockUom, int uomDecimals, String trackingType, BigDecimal minCutLength,
            BigDecimal cutIncrement, BigDecimal mrp, boolean mrpApplicable, String sizeCode, String colorName,
            String variantStatus, String productStatus) {

        public boolean rollTracked() {
            return "ROLL".equals(trackingType);
        }

        public String description() {
            StringBuilder b = new StringBuilder(productName);
            if (colorName != null && !colorName.isBlank()) {
                b.append(' ').append(colorName);
            }
            if (sizeCode != null && !sizeCode.isBlank()) {
                b.append(' ').append(sizeCode);
            }
            return b.length() > 200 ? b.substring(0, 200) : b.toString();
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record EffectivePrice(long variantId, String skuCode, BigDecimal mrp, BigDecimal sellingPrice, BigDecimal remnantPrice,
            Long priceItemId, boolean branchOverride, LocalDateTime effectiveFrom, String status) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record EffectivePrices(long locationId, LocalDateTime at, boolean taxInclusive, Long priceListId, String priceListCode,
            List<EffectivePrice> prices) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record TaxRuleRow(long id, String hsnCode, LocalDate effectiveFrom, String valueBasis, BigDecimal slabMin, BigDecimal slabMax,
            BigDecimal gstRate, BigDecimal cessRate) {
    }
}

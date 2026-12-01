package com.tre.purchase.remote;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

/** Catalog reads used by purchase. The caller's token is relayed, so catalog applies the user's own permissions. */
@FeignClient(name = "catalog-service", contextId = "catalogClient")
public interface CatalogClient {

    @PostMapping("/v1/variants/batch")
    List<Variant> variants(@RequestBody BatchRequest request);

    @GetMapping("/v1/hsn/{code}/tax-rules/effective")
    List<TaxRuleRow> taxRules(@PathVariable("code") String hsnCode, @RequestParam("on") String isoDate);

    @GetMapping("/v1/products/{id}/conversions")
    List<Conversion> conversions(@PathVariable("id") long productId);

    record BatchRequest(List<Long> ids) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Variant(long variantId, String skuCode, long productId, String productName, String categoryCode,
            String productClass, boolean qcRequired, String hsnCode, String stockUom, int uomDecimals, String trackingType,
            boolean active) {

        public boolean rollTracked() {
            return "ROLL".equals(trackingType);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record TaxRuleRow(String hsnCode, LocalDate effectiveFrom, String valueBasis, BigDecimal slabMin, BigDecimal slabMax,
            BigDecimal gstRate, BigDecimal cessRate) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Conversion(String fromUom, String toUom, BigDecimal factor, String usageType, boolean active) {
    }
}

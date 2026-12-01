package com.tre.catalog.product;

import com.tre.catalog.product.ProductDtos.AddBarcodeRequest;
import com.tre.catalog.product.ProductDtos.BarcodeRow;
import com.tre.catalog.product.ProductDtos.ChangeProductStatusRequest;
import com.tre.catalog.product.ProductDtos.ConversionRequest;
import com.tre.catalog.product.ProductDtos.ConversionRow;
import com.tre.catalog.product.ProductDtos.CreateProductRequest;
import com.tre.catalog.product.ProductDtos.CreateVariantsRequest;
import com.tre.catalog.product.ProductDtos.ProductDetail;
import com.tre.catalog.product.ProductDtos.UpdateProductRequest;
import com.tre.catalog.product.ProductDtos.UpdateVariantRequest;
import com.tre.commons.api.PageResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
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
class ProductController {

    private final ProductService products;
    private final VariantService variants;

    ProductController(ProductService products, VariantService variants) {
        this.products = products;
        this.variants = variants;
    }

    @GetMapping("/products")
    @PreAuthorize("hasAuthority('CATALOG_VIEW')")
    PageResponse<ProductRow> search(@RequestParam(required = false) String q, @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) String status, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return products.search(q, categoryId, status, page, size);
    }

    @GetMapping("/products/{id}")
    @PreAuthorize("hasAuthority('CATALOG_VIEW')")
    ProductDetail get(@PathVariable long id) {
        return products.detail(id);
    }

    @PostMapping("/products")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('CATALOG_PRODUCT_MANAGE')")
    ProductDetail create(@Valid @RequestBody CreateProductRequest request) {
        return products.create(request);
    }

    @PutMapping("/products/{id}")
    @PreAuthorize("hasAuthority('CATALOG_PRODUCT_MANAGE')")
    ProductDetail update(@PathVariable long id, @Valid @RequestBody UpdateProductRequest request) {
        return products.update(id, request);
    }

    @PostMapping("/products/{id}/status")
    @PreAuthorize("hasAuthority('CATALOG_PRODUCT_MANAGE')")
    ProductDetail changeStatus(@PathVariable long id, @Valid @RequestBody ChangeProductStatusRequest request) {
        return products.changeStatus(id, request);
    }

    @PostMapping("/products/{id}/variants")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('CATALOG_PRODUCT_MANAGE')")
    ProductDetail createVariants(@PathVariable long id, @Valid @RequestBody CreateVariantsRequest request) {
        return variants.create(id, request.variants());
    }

    @GetMapping("/products/{id}/conversions")
    @PreAuthorize("hasAuthority('CATALOG_VIEW')")
    List<ConversionRow> conversions(@PathVariable long id) {
        return variants.conversions(id);
    }

    @PutMapping("/products/{id}/conversions")
    @PreAuthorize("hasAuthority('CATALOG_PRODUCT_MANAGE')")
    List<ConversionRow> upsertConversion(@PathVariable long id, @Valid @RequestBody ConversionRequest request) {
        return variants.upsertConversion(id, request);
    }

    @GetMapping("/variants/{id}")
    @PreAuthorize("hasAuthority('CATALOG_VIEW')")
    VariantView variant(@PathVariable long id) {
        return variants.view(id);
    }

    @PutMapping("/variants/{id}")
    @PreAuthorize("hasAuthority('CATALOG_PRODUCT_MANAGE')")
    VariantView updateVariant(@PathVariable long id, @Valid @RequestBody UpdateVariantRequest request) {
        return variants.update(id, request);
    }

    @GetMapping("/variants/lookup")
    @PreAuthorize("hasAuthority('CATALOG_VIEW')")
    VariantView lookup(@RequestParam String barcode) {
        return variants.lookup(barcode);
    }

    record BatchRequest(@NotNull @Size(max = 500) List<Long> ids) {
    }

    @PostMapping("/variants/batch")
    @PreAuthorize("hasAuthority('CATALOG_VIEW')")
    List<VariantView> batch(@Valid @RequestBody BatchRequest request) {
        return variants.batch(request.ids());
    }

    @GetMapping("/variants/{id}/barcodes")
    @PreAuthorize("hasAuthority('CATALOG_VIEW')")
    List<BarcodeRow> barcodes(@PathVariable long id) {
        return variants.barcodes(id);
    }

    @PostMapping("/variants/{id}/barcodes")
    @PreAuthorize("hasAuthority('CATALOG_PRODUCT_MANAGE')")
    List<BarcodeRow> addBarcode(@PathVariable long id, @Valid @RequestBody AddBarcodeRequest request) {
        return variants.addBarcode(id, request);
    }

    @PostMapping("/barcodes/{id}/deactivate")
    @PreAuthorize("hasAuthority('CATALOG_PRODUCT_MANAGE')")
    List<BarcodeRow> deactivateBarcode(@PathVariable long id) {
        return variants.deactivateBarcode(id);
    }
}

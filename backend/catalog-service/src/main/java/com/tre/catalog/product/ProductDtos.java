package com.tre.catalog.product;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;

public final class ProductDtos {

    private ProductDtos() {
    }

    public record CreateProductRequest(
            @NotBlank @Pattern(regexp = "^[A-Z0-9][A-Z0-9-]{1,29}$", message = "2 to 30 capital letters, digits or hyphens") String code,
            @NotBlank @Size(max = 150) String name,
            @Size(max = 1000) String description,
            @NotNull Long categoryId,
            Long brandId,
            Long hsnCodeId,
            @NotNull Long stockUomId,
            @NotBlank @Pattern(regexp = "^(PIECE|ROLL)$") String trackingType,
            @NotBlank @Pattern(regexp = "^(PURCHASED|MANUFACTURED|BOTH)$") String sourceType,
            Long sizeScaleId,
            Boolean mrpApplicable,
            @DecimalMin(value = "0.001") @Digits(integer = 7, fraction = 3) BigDecimal minCutLength,
            @DecimalMin(value = "0.001") @Digits(integer = 7, fraction = 3) BigDecimal cutIncrement,
            @DecimalMin(value = "1.0") @Digits(integer = 5, fraction = 1) BigDecimal fabricWidthCm,
            @Size(max = 200) String composition) {
    }

    public record UpdateProductRequest(
            @NotBlank @Size(max = 150) String name,
            @Size(max = 1000) String description,
            @NotNull Long categoryId,
            Long brandId,
            @NotNull Long hsnCodeId,
            @NotNull Boolean mrpApplicable,
            @DecimalMin(value = "0.001") @Digits(integer = 7, fraction = 3) BigDecimal minCutLength,
            @DecimalMin(value = "0.001") @Digits(integer = 7, fraction = 3) BigDecimal cutIncrement,
            @DecimalMin(value = "1.0") @Digits(integer = 5, fraction = 1) BigDecimal fabricWidthCm,
            @Size(max = 200) String composition,
            @NotNull @PositiveOrZero Integer version) {
    }

    public record ChangeProductStatusRequest(@NotBlank @Pattern(regexp = "^(ACTIVE|DISCONTINUED)$") String status,
            @NotNull @PositiveOrZero Integer version) {
    }

    public record NewVariant(Long sizeId, Long colorId,
            @Pattern(regexp = "^[A-Z0-9][A-Z0-9-]{1,39}$") String skuCode,
            @DecimalMin(value = "0.01") @Digits(integer = 16, fraction = 2) BigDecimal mrp) {
    }

    public record CreateVariantsRequest(@NotEmpty @Size(max = 200) List<@Valid NewVariant> variants) {
    }

    public record UpdateVariantRequest(@DecimalMin(value = "0.01") @Digits(integer = 16, fraction = 2) BigDecimal mrp,
            @NotBlank @Pattern(regexp = "^(ACTIVE|BLOCKED|DISCONTINUED)$") String status,
            @NotNull @PositiveOrZero Integer version) {
    }

    public record AddBarcodeRequest(@NotBlank @Size(max = 48) @Pattern(regexp = "^[A-Za-z0-9\\-./ ]+$") String barcode,
            @NotBlank @Pattern(regexp = "^(EAN13|CODE128|VENDOR)$") String barcodeType, Long vendorId) {
    }

    public record BarcodeRow(long id, long variantId, String barcode, String barcodeType, boolean isPrimary, Long vendorId,
            boolean active) {
    }

    public record ConversionRequest(@NotNull Long fromUomId,
            @NotNull @DecimalMin(value = "0.000001") @Digits(integer = 12, fraction = 6) BigDecimal factor,
            @Pattern(regexp = "^(PURCHASE|SALE|BOTH)$") String usageType) {
    }

    public record ConversionRow(long id, long productId, String fromUom, String toUom, BigDecimal factor, String usageType,
            boolean active) {
    }

    public record ProductDetail(ProductRow product, List<VariantView> variants) {
    }
}

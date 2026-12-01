package com.tre.catalog.category;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.List;

public final class CategoryDtos {

    private CategoryDtos() {
    }

    public record Category(long id, Long parentId, String code, String name, int levelNo, String path, String productClass,
            Long defaultHsnId, boolean qcRequired, boolean active, int version) {
    }

    public record CreateCategoryRequest(Long parentId,
            @NotBlank @Pattern(regexp = "^[A-Z0-9][A-Z0-9_-]{1,29}$") String code,
            @NotBlank @Size(max = 100) String name,
            @NotBlank @Pattern(regexp = "^(READYMADE|SAREE|FABRIC|OTHER|RAW_MATERIAL)$") String productClass,
            Long defaultHsnId,
            Boolean qcRequired) {
    }

    public record UpdateCategoryRequest(@NotBlank @Size(max = 100) String name, Long defaultHsnId, @NotNull Boolean qcRequired,
            @NotNull Boolean active, @NotNull @PositiveOrZero Integer version) {
    }

    public record Brand(long id, String code, String name, boolean ownBrand, boolean active) {
    }

    public record CreateBrandRequest(@NotBlank @Pattern(regexp = "^[A-Z0-9][A-Z0-9_-]{1,29}$") String code,
            @NotBlank @Size(max = 100) String name, Boolean ownBrand) {
    }

    public record SizeRow(long id, long sizeScaleId, String code, int sortOrder) {
    }

    public record SizeScale(long id, String code, String name, List<SizeRow> sizes) {
    }

    /** Sizes in display order, e.g. ["S","M","L","XL"] or ["30","32","34"]. */
    public record CreateSizeScaleRequest(@NotBlank @Pattern(regexp = "^[A-Z0-9][A-Z0-9_-]{1,29}$") String code,
            @NotBlank @Size(max = 100) String name,
            @NotEmpty @Size(max = 40) List<@NotBlank @Pattern(regexp = "^[A-Z0-9/+.-]{1,10}$") String> sizes) {
    }

    public record AddSizeRequest(@NotBlank @Pattern(regexp = "^[A-Z0-9/+.-]{1,10}$") String code, @NotNull Integer sortOrder) {
    }

    public record Color(long id, String code, String name, String hexValue) {
    }

    public record CreateColorRequest(@NotBlank @Pattern(regexp = "^[A-Z0-9][A-Z0-9_-]{0,19}$") String code,
            @NotBlank @Size(max = 60) String name, @Pattern(regexp = "^#[0-9A-Fa-f]{6}$") String hexValue) {
    }

    public record Uom(long id, String code, String name, int decimalPlaces, String gstUqc, boolean active) {
    }
}

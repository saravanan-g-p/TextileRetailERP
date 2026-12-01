package com.tre.catalog.category;

import com.tre.catalog.category.CategoryDtos.AddSizeRequest;
import com.tre.catalog.category.CategoryDtos.Brand;
import com.tre.catalog.category.CategoryDtos.Category;
import com.tre.catalog.category.CategoryDtos.Color;
import com.tre.catalog.category.CategoryDtos.CreateBrandRequest;
import com.tre.catalog.category.CategoryDtos.CreateCategoryRequest;
import com.tre.catalog.category.CategoryDtos.CreateColorRequest;
import com.tre.catalog.category.CategoryDtos.CreateSizeScaleRequest;
import com.tre.catalog.category.CategoryDtos.SizeRow;
import com.tre.catalog.category.CategoryDtos.SizeScale;
import com.tre.catalog.category.CategoryDtos.Uom;
import com.tre.catalog.category.CategoryDtos.UpdateCategoryRequest;
import com.tre.catalog.CatalogErrors;
import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.security.CurrentUser;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Category tree (materialised path) and simple attribute masters: brands, size scales, colours, units. */
@RestController
@RequestMapping("/v1")
class CategoryController {

    private static final String CAT_COLUMNS = "id, parent_id, code, name, level_no, path, product_class, default_hsn_id,"
            + " qc_required, active, version";

    private final JdbcClient jdbc;
    private final AuditWriter audit;

    CategoryController(JdbcClient jdbc, AuditWriter audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @GetMapping("/categories")
    @PreAuthorize("hasAuthority('CATALOG_VIEW')")
    List<Category> categories() {
        return jdbc.sql("SELECT " + CAT_COLUMNS + " FROM category ORDER BY path").query(Category.class).list();
    }

    @PostMapping("/categories")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('CATALOG_PRODUCT_MANAGE')")
    @Transactional
    Category createCategory(@Valid @RequestBody CreateCategoryRequest r) {
        String path = r.code();
        int level = 1;
        if (r.parentId() != null) {
            Category parent = category(r.parentId());
            if (parent.levelNo() >= 6) {
                throw BusinessException.unprocessable("CAT-422-CATEGORY-DEPTH", "Categories can be at most 6 levels deep.");
            }
            if (!parent.productClass().equals(r.productClass())) {
                throw BusinessException.unprocessable("CAT-422-CATEGORY-CLASS",
                        "A sub-category must have the same product class as its parent (" + parent.productClass() + ").");
            }
            path = parent.path() + "/" + r.code();
            level = parent.levelNo() + 1;
        }
        var keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO category (parent_id, code, name, level_no, path, product_class, default_hsn_id, qc_required, created_by,"
                        + " updated_by) VALUES (?,?,?,?,?,?,?,?,?,?)")
                .params(r.parentId(), r.code(), r.name().strip(), level, path, r.productClass(), r.defaultHsnId(), Boolean.TRUE.equals(r.qcRequired()),
                        CurrentUser.id(), CurrentUser.id())
                .update(keys);
        long id = keys.getKey().longValue();
        audit.record("CATEGORY_CREATED", "category", id, null, null, null, Map.of("path", path));
        return category(id);
    }

    @PutMapping("/categories/{id}")
    @PreAuthorize("hasAuthority('CATALOG_PRODUCT_MANAGE')")
    @Transactional
    Category updateCategory(@PathVariable long id, @Valid @RequestBody UpdateCategoryRequest r) {
        Category current = category(id);
        if (!r.active() && current.active()) {
            Integer products = jdbc.sql("SELECT COUNT(*) FROM product WHERE category_id=? AND status <> 'DISCONTINUED'").param(id)
                    .query(Integer.class).single();
            if (products > 0) {
                throw BusinessException.unprocessable("CAT-422-CATEGORY-IN-USE", "Move or discontinue the category's products first.");
            }
        }
        int rows = jdbc.sql("UPDATE category SET name=?, default_hsn_id=?, qc_required=?, active=?, updated_by=?, version=version+1"
                        + " WHERE id=? AND version=?")
                .params(r.name().strip(), r.defaultHsnId(), r.qcRequired(), r.active(), CurrentUser.id(), id, r.version()).update();
        CatalogErrors.requireUpdated(rows, "Category " + current.code());
        audit.record("CATEGORY_UPDATED", "category", id, null, null, null, Map.of("qcRequired", r.qcRequired(), "active", r.active()));
        return category(id);
    }

    @GetMapping("/brands")
    @PreAuthorize("hasAuthority('CATALOG_VIEW')")
    List<Brand> brands() {
        return jdbc.sql("SELECT id, code, name, own_brand, active FROM brand ORDER BY name").query(Brand.class).list();
    }

    @PostMapping("/brands")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('CATALOG_PRODUCT_MANAGE')")
    @Transactional
    Brand createBrand(@Valid @RequestBody CreateBrandRequest r) {
        var keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO brand (code, name, own_brand) VALUES (?,?,?)").params(r.code(), r.name().strip(), Boolean.TRUE.equals(r.ownBrand())).update(keys);
        audit.record("BRAND_CREATED", "brand", keys.getKey().longValue(), null);
        return jdbc.sql("SELECT id, code, name, own_brand, active FROM brand WHERE id=?").param(keys.getKey().longValue())
                .query(Brand.class).single();
    }

    @GetMapping("/size-scales")
    @PreAuthorize("hasAuthority('CATALOG_VIEW')")
    List<SizeScale> sizeScales() {
        List<SizeRow> sizes = jdbc.sql("SELECT id, size_scale_id, code, sort_order FROM size ORDER BY size_scale_id, sort_order")
                .query(SizeRow.class).list();
        return jdbc.sql("SELECT id, code, name FROM size_scale ORDER BY code").query((rs, i) -> {
            long id = rs.getLong("id");
            return new SizeScale(id, rs.getString("code"), rs.getString("name"),
                    sizes.stream().filter(s -> s.sizeScaleId() == id).toList());
        }).list();
    }

    @PostMapping("/size-scales")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('CATALOG_PRODUCT_MANAGE')")
    @Transactional
    SizeScale createSizeScale(@Valid @RequestBody CreateSizeScaleRequest r) {
        if (r.sizes().stream().distinct().count() != r.sizes().size()) {
            throw BusinessException.unprocessable("CAT-422-SIZE-DUPLICATE", "Each size may appear once.");
        }
        var keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO size_scale (code, name) VALUES (?,?)").params(r.code(), r.name().strip()).update(keys);
        long id = keys.getKey().longValue();
        for (int i = 0; i < r.sizes().size(); i++) {
            jdbc.sql("INSERT INTO size (size_scale_id, code, sort_order) VALUES (?,?,?)").params(id, r.sizes().get(i), (i + 1) * 10).update();
        }
        audit.record("SIZE_SCALE_CREATED", "size_scale", id, null, null, null, Map.of("sizes", r.sizes()));
        return sizeScales().stream().filter(s -> s.id() == id).findFirst().orElseThrow();
    }

    @PostMapping("/size-scales/{id}/sizes")
    @PreAuthorize("hasAuthority('CATALOG_PRODUCT_MANAGE')")
    @Transactional
    SizeScale addSize(@PathVariable long id, @Valid @RequestBody AddSizeRequest r) {
        jdbc.sql("INSERT INTO size (size_scale_id, code, sort_order) VALUES (?,?,?)").params(id, r.code(), r.sortOrder()).update();
        audit.record("SIZE_ADDED", "size_scale", id, null, null, null, Map.of("size", r.code()));
        return sizeScales().stream().filter(s -> s.id() == id).findFirst()
                .orElseThrow(() -> BusinessException.notFound("CAT-404-SIZE-SCALE", "Size scale " + id + " was not found."));
    }

    @GetMapping("/colors")
    @PreAuthorize("hasAuthority('CATALOG_VIEW')")
    List<Color> colors() {
        return jdbc.sql("SELECT id, code, name, hex_value FROM color ORDER BY name").query(Color.class).list();
    }

    @PostMapping("/colors")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('CATALOG_PRODUCT_MANAGE')")
    @Transactional
    Color createColor(@Valid @RequestBody CreateColorRequest r) {
        var keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO color (code, name, hex_value) VALUES (?,?,?)").params(r.code(), r.name().strip(),
                r.hexValue() == null ? null : r.hexValue().toUpperCase()).update(keys);
        audit.record("COLOR_CREATED", "color", keys.getKey().longValue(), null);
        return jdbc.sql("SELECT id, code, name, hex_value FROM color WHERE id=?").param(keys.getKey().longValue()).query(Color.class).single();
    }

    @GetMapping("/uoms")
    @PreAuthorize("hasAuthority('CATALOG_VIEW')")
    List<Uom> uoms() {
        return jdbc.sql("SELECT id, code, name, decimal_places, gst_uqc, active FROM uom ORDER BY code").query(Uom.class).list();
    }

    private Category category(long id) {
        return jdbc.sql("SELECT " + CAT_COLUMNS + " FROM category WHERE id=?").param(id).query(Category.class).optional()
                .orElseThrow(() -> BusinessException.notFound("CAT-404-CATEGORY", "Category " + id + " was not found."));
    }
}

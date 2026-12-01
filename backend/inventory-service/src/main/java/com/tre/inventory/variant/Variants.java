package com.tre.inventory.variant;

import com.tre.commons.error.BusinessException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class Variants {

    private final JdbcClient jdbc;

    Variants(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<VariantRef> find(long id) {
        return jdbc.sql("SELECT " + VariantRef.COLUMNS + " FROM ref_variant WHERE variant_id=?").param(id).query(VariantRef.class).optional();
    }

    public VariantRef require(long id) {
        return find(id).orElseThrow(() -> BusinessException.unprocessable("INV-422-VARIANT",
                "Item " + id + " is unknown to inventory. Ask an admin to republish catalog data."));
    }

    public Map<Long, VariantRef> all(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<VariantRef> rows = jdbc.sql("SELECT " + VariantRef.COLUMNS + " FROM ref_variant WHERE variant_id IN (:ids)")
                .param("ids", ids).query(VariantRef.class).list();
        return rows.stream().collect(Collectors.toMap(VariantRef::variantId, Function.identity()));
    }
}

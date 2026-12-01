package com.tre.sales.bill;

import com.tre.commons.reference.ReferenceData;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Optional;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Discount a person may give without an override (BR-APR-05, setting {@code pos.discount.max-percent}). The setting
 * may hold one number for a scope, or an object keyed by role code (the organization default is
 * {"CASHIER":5,"FLOOR_SUPERVISOR":15,"BRANCH_MANAGER":30}). A person's limit is the highest limit of their roles;
 * no matching value means 0, i.e. every discount needs approval.
 */
@Component
class DiscountLimits {

    static final String KEY = "pos.discount.max-percent";

    private final ReferenceData reference;

    DiscountLimits(ReferenceData reference) {
        this.reference = reference;
    }

    BigDecimal limitFor(Collection<String> roles, LocalDate on, long locationId, String categoryCode) {
        BigDecimal best = BigDecimal.ZERO;
        for (String role : roles) {
            Optional<JsonNode> node = reference.setting(KEY, on, locationId, categoryCode, role);
            BigDecimal v = node.map(n -> valueFor(n, role)).orElse(null);
            if (v != null && v.compareTo(best) > 0) {
                best = v;
            }
        }
        return best;
    }

    static BigDecimal valueFor(JsonNode n, String role) {
        if (n.isObject()) {
            JsonNode r = n.get(role);
            return r != null && r.isNumber() ? r.decimalValue() : null;
        }
        return n.isNumber() ? n.decimalValue() : null;
    }
}

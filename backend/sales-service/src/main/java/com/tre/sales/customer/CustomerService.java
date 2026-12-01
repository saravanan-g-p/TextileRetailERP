package com.tre.sales.customer;

import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.gst.Gstin;
import com.tre.commons.security.CurrentUser;
import com.tre.sales.SalesErrors;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Customers known at the POS. Walk-in sales need none. A GSTIN makes the customer a B2B buyer: the GSTIN check digit
 * is verified and the state code is taken from it (customer place of supply).
 */
@Service
public class CustomerService {

    static final String COLUMNS = "id, mobile, name, email, gstin, legal_name, state_code, address_line1, city, pincode,"
            + " marketing_consent, consent_at, version";

    public record Customer(long id, String mobile, String name, String email, String gstin, String legalName, String stateCode,
            String addressLine1, String city, String pincode, boolean marketingConsent, LocalDateTime consentAt, int version) {

        public boolean business() {
            return gstin != null;
        }
    }

    public record CustomerRequest(
            @Size(max = 20) String mobile,
            @Size(max = 150) String name,
            @Email @Size(max = 160) String email,
            @Size(max = 15) String gstin,
            @Size(max = 200) String legalName,
            @Size(max = 200) String addressLine1,
            @Size(max = 80) String city,
            @Pattern(regexp = "[1-9][0-9]{5}") String pincode,
            Boolean marketingConsent,
            Integer version) {

        public boolean consent() {
            return Boolean.TRUE.equals(marketingConsent);
        }
    }

    private final JdbcClient jdbc;
    private final AuditWriter audit;

    CustomerService(JdbcClient jdbc, AuditWriter audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    /** Indian mobile numbers are stored as 91 + 10 digits; other numbers as given (10 to 15 digits). */
    static String normalizeMobile(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String digits = raw.replaceAll("[^0-9]", "");
        if (digits.length() == 11 && digits.startsWith("0")) {
            digits = digits.substring(1);
        }
        if (digits.length() == 10) {
            digits = "91" + digits;
        }
        if (digits.length() < 10 || digits.length() > 15) {
            throw BusinessException.unprocessable("SAL-422-MOBILE", "Enter a valid mobile number.");
        }
        return digits;
    }

    static String normalizeGstin(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String g = raw.strip().toUpperCase(Locale.ROOT);
        if (!Gstin.isValid(g)) {
            throw BusinessException.unprocessable("SAL-422-GSTIN", "The GSTIN " + g + " is not valid (format or check digit).");
        }
        return g;
    }

    @Transactional
    public Customer create(CustomerRequest r) {
        Fields f = fields(r);
        var keys = new GeneratedKeyHolder();
        try {
            jdbc.sql("INSERT INTO customer (mobile, name, email, gstin, legal_name, state_code, address_line1, city, pincode,"
                            + " marketing_consent, consent_at, created_by, updated_by) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)")
                    .params(f.mobile, SalesErrors.trim(r.name()), SalesErrors.trim(r.email()), f.gstin, SalesErrors.trim(r.legalName()),
                            f.state, SalesErrors.trim(r.addressLine1()), SalesErrors.trim(r.city()), r.pincode(), r.consent(),
                            r.consent() ? LocalDateTime.now(java.time.ZoneOffset.UTC) : null, CurrentUser.id(), CurrentUser.id())
                    .update(keys);
        } catch (DuplicateKeyException e) {
            throw duplicate(e);
        }
        long id = keys.getKey().longValue();
        audit.record("CUSTOMER_CREATED", "customer", id, null, null, null, Map.of("b2b", f.gstin != null));
        return get(id);
    }

    @Transactional
    public Customer update(long id, CustomerRequest r) {
        Customer before = get(id);
        if (r.version() == null) {
            throw BusinessException.badRequest("SAL-400-VERSION", "version is required to update a customer.");
        }
        Fields f = fields(r);
        boolean consentNow = r.consent() && !before.marketingConsent();
        int rows;
        try {
            rows = jdbc.sql("UPDATE customer SET mobile=?, name=?, email=?, gstin=?, legal_name=?, state_code=?, address_line1=?, city=?,"
                            + " pincode=?, marketing_consent=?, consent_at=?, updated_by=?, version=version+1 WHERE id=? AND version=?")
                    .params(f.mobile, SalesErrors.trim(r.name()), SalesErrors.trim(r.email()), f.gstin, SalesErrors.trim(r.legalName()),
                            f.state, SalesErrors.trim(r.addressLine1()), SalesErrors.trim(r.city()), r.pincode(), r.consent(),
                            !r.consent() ? null : consentNow ? LocalDateTime.now(java.time.ZoneOffset.UTC) : before.consentAt(),
                            CurrentUser.id(), id, r.version())
                    .update();
        } catch (DuplicateKeyException e) {
            throw duplicate(e);
        }
        SalesErrors.requireUpdated(rows, "The customer");
        audit.record("CUSTOMER_UPDATED", "customer", id, null);
        return get(id);
    }

    public Customer get(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM customer WHERE id=?").param(id).query(Customer.class).optional()
                .orElseThrow(() -> BusinessException.notFound("SAL-404-CUSTOMER", "Customer " + id + " does not exist."));
    }

    public List<Customer> find(String mobile, String gstin) {
        if (mobile != null && !mobile.isBlank()) {
            return jdbc.sql("SELECT " + COLUMNS + " FROM customer WHERE mobile=?").param(normalizeMobile(mobile)).query(Customer.class).list();
        }
        if (gstin != null && !gstin.isBlank()) {
            return jdbc.sql("SELECT " + COLUMNS + " FROM customer WHERE gstin=?").param(gstin.strip().toUpperCase(Locale.ROOT))
                    .query(Customer.class).list();
        }
        throw BusinessException.badRequest("SAL-400-CUSTOMER-QUERY", "Search by mobile or GSTIN.");
    }

    private Fields fields(CustomerRequest r) {
        String mobile = normalizeMobile(r.mobile());
        String gstin = normalizeGstin(r.gstin());
        if (mobile == null && gstin == null) {
            throw BusinessException.unprocessable("SAL-422-CUSTOMER-ID", "Enter a mobile number or a GSTIN.");
        }
        if (gstin != null && SalesErrors.trim(r.legalName()) == null) {
            throw BusinessException.unprocessable("SAL-422-LEGAL-NAME", "A business customer needs the legal name on the GSTIN.");
        }
        return new Fields(mobile, gstin, gstin == null ? null : Gstin.stateCode(gstin));
    }

    private static BusinessException duplicate(DuplicateKeyException e) {
        String m = String.valueOf(e.getMessage());
        if (m.contains("uk_customer_gstin")) {
            return BusinessException.conflict("SAL-409-CUSTOMER-GSTIN", "Another customer already has this GSTIN.");
        }
        return BusinessException.conflict("SAL-409-CUSTOMER-MOBILE", "Another customer already has this mobile number.");
    }

    private record Fields(String mobile, String gstin, String state) {
    }
}

package com.tre.organization.organization;

import static com.tre.organization.OrgErrors.requireUpdated;

import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.gst.Gstin;
import com.tre.commons.security.CurrentUser;
import com.tre.commons.time.BusinessClock;
import com.tre.organization.location.LocationService;
import com.tre.organization.organization.OrganizationDtos.CreateGstRegistrationRequest;
import com.tre.organization.organization.OrganizationDtos.CreateOrganizationRequest;
import com.tre.organization.organization.OrganizationDtos.UpdateGstRegistrationRequest;
import com.tre.organization.organization.OrganizationDtos.UpdateOrganizationRequest;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Single legal entity (BR-ORG-03) with one GST registration in one state for R1 (BR-TAX-01, Q1 answer).
 * The tables allow more; the service enforces the R1 limits so tax logic never meets a case it cannot handle.
 */
@Service
public class OrganizationService {

    private static final String ORG_COLUMNS = "id, code, legal_name, trade_name, pan, cin, base_currency, timezone,"
            + " fy_start_month, address_line1, address_line2, city, state_code, pincode, phone, email, version";
    private static final String GST_COLUMNS = "id, organization_id, gstin, state_code, legal_name, registration_type,"
            + " effective_from, effective_to, version";

    private final JdbcClient jdbc;
    private final AuditWriter audit;
    private final LocationService locations;
    private final BusinessClock clock;

    OrganizationService(JdbcClient jdbc, AuditWriter audit, LocationService locations, BusinessClock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.locations = locations;
        this.clock = clock;
    }

    public Optional<OrganizationRow> find() {
        return jdbc.sql("SELECT " + ORG_COLUMNS + " FROM organization ORDER BY id LIMIT 1").query(OrganizationRow.class).optional();
    }

    public OrganizationRow require() {
        return find().orElseThrow(() -> BusinessException.notFound("ORG-404-NOT-SET-UP",
                "The organization has not been set up yet. An administrator must create it first."));
    }

    @Transactional
    public OrganizationRow create(CreateOrganizationRequest r) {
        if (find().isPresent()) {
            throw BusinessException.conflict("ORG-409-SINGLE", "The organization already exists. This system runs one legal entity (BR-ORG-03).");
        }
        String user = CurrentUser.id();
        var keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO organization (code, legal_name, trade_name, pan, cin, fy_start_month, address_line1, address_line2,"
                        + " city, state_code, pincode, phone, email, created_by, updated_by) VALUES (?,?,?,?,?,4,?,?,?,?,?,?,?,?,?)")
                .params(r.code(), r.legalName().strip(), blankToNull(r.tradeName()), r.pan(), blankToNull(r.cin()),
                        r.addressLine1().strip(), blankToNull(r.addressLine2()), r.city().strip(), r.stateCode(), r.pincode(),
                        blankToNull(r.phone()), blankToNull(r.email()), user, user)
                .update(keys);
        long id = keys.getKey().longValue();
        locations.createVirtualLocations(id);
        audit.record("ORGANIZATION_CREATED", "organization", id, null, null, null, Map.of("code", r.code(), "pan", r.pan()));
        return require();
    }

    @Transactional
    public OrganizationRow update(UpdateOrganizationRequest r) {
        OrganizationRow org = require();
        int rows = jdbc.sql("UPDATE organization SET legal_name=?, trade_name=?, cin=?, address_line1=?, address_line2=?, city=?,"
                        + " state_code=?, pincode=?, phone=?, email=?, updated_by=?, version=version+1 WHERE id=? AND version=?")
                .params(r.legalName().strip(), blankToNull(r.tradeName()), blankToNull(r.cin()), r.addressLine1().strip(),
                        blankToNull(r.addressLine2()), r.city().strip(), r.stateCode(), r.pincode(), blankToNull(r.phone()),
                        blankToNull(r.email()), CurrentUser.id(), org.id(), r.version())
                .update();
        requireUpdated(rows, "The organization");
        audit.record("ORGANIZATION_UPDATED", "organization", org.id(), null, null, null,
                Map.of("legalName", r.legalName(), "stateCode", r.stateCode()));
        return require();
    }

    public List<GstRegistrationRow> registrations() {
        return jdbc.sql("SELECT " + GST_COLUMNS + " FROM gst_registration ORDER BY effective_from, id")
                .query(GstRegistrationRow.class).list();
    }

    public GstRegistrationRow registration(long id) {
        return jdbc.sql("SELECT " + GST_COLUMNS + " FROM gst_registration WHERE id=?").param(id)
                .query(GstRegistrationRow.class).optional()
                .orElseThrow(() -> BusinessException.notFound("ORG-404-GST", "GST registration " + id + " was not found."));
    }

    /** The registration that physical locations use on the given date (exactly one in R1). */
    public GstRegistrationRow activeRegistration(LocalDate on) {
        return registrations().stream().filter(g -> g.activeOn(on)).findFirst()
                .orElseThrow(() -> BusinessException.unprocessable("ORG-422-NO-GSTIN",
                        "There is no GST registration active on " + on + ". Add the GSTIN before creating locations."));
    }

    @Transactional
    public GstRegistrationRow addRegistration(CreateGstRegistrationRequest r) {
        OrganizationRow org = require();
        String gstin = r.gstin().strip().toUpperCase();
        if (!Gstin.hasValidFormat(gstin)) {
            throw BusinessException.unprocessable("ORG-422-GSTIN", "GSTIN format is not valid. Expected for example 33ABCDE1234F1Z5.");
        }
        if (!Gstin.isValid(gstin)) {
            throw BusinessException.unprocessable("ORG-422-GSTIN-CHECK",
                    "The GSTIN check character does not match. Please re-check the number on the GST certificate.");
        }
        if (!Gstin.pan(gstin).equals(org.pan())) {
            throw BusinessException.unprocessable("ORG-422-GSTIN-PAN", "The PAN inside the GSTIN does not match the organization PAN.");
        }
        String type = r.registrationType() == null ? "REGULAR" : r.registrationType();
        if (!"REGULAR".equals(type)) {
            // Composition dealers issue bills of supply without GST; the R1 billing and tax engine do not support that.
            throw BusinessException.unprocessable("ORG-422-GST-COMPOSITION",
                    "Composition registrations are not supported in Release 1. Billing assumes a regular GST registration.");
        }
        boolean overlaps = registrations().stream()
                .anyMatch(g -> g.effectiveTo() == null || !g.effectiveTo().isBefore(r.effectiveFrom()));
        if (overlaps) {
            throw BusinessException.unprocessable("ORG-422-SINGLE-GSTIN",
                    "Release 1 supports one GST registration at a time. End the current registration before adding a new one.");
        }
        String user = CurrentUser.id();
        var keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO gst_registration (organization_id, gstin, state_code, legal_name, registration_type, effective_from,"
                        + " created_by, updated_by) VALUES (?,?,?,?,?,?,?,?)")
                .params(org.id(), gstin, Gstin.stateCode(gstin), r.legalName().strip(), type, r.effectiveFrom(), user, user)
                .update(keys);
        long id = keys.getKey().longValue();
        audit.record("GST_REGISTRATION_ADDED", "gst_registration", id, null, null, null, Map.of("gstin", gstin));
        return registration(id);
    }

    @Transactional
    public GstRegistrationRow updateRegistration(long id, UpdateGstRegistrationRequest r) {
        GstRegistrationRow g = registration(id);
        if (r.effectiveTo() != null) {
            if (r.effectiveTo().isBefore(g.effectiveFrom())) {
                throw BusinessException.unprocessable("ORG-422-GST-DATES", "The end date cannot be before the start date.");
            }
            if (r.effectiveTo().isBefore(clock.businessDate())) {
                throw BusinessException.unprocessable("ORG-422-GST-BACKDATE",
                        "A registration cannot be ended in the past; invoices may already carry it.");
            }
        }
        int rows = jdbc.sql("UPDATE gst_registration SET legal_name=?, effective_to=?, updated_by=?, version=version+1"
                        + " WHERE id=? AND version=?")
                .params(r.legalName().strip(), r.effectiveTo(), CurrentUser.id(), id, r.version())
                .update();
        requireUpdated(rows, "The GST registration");
        audit.record("GST_REGISTRATION_UPDATED", "gst_registration", id, null, null, null,
                r.effectiveTo() == null ? Map.of("legalName", r.legalName()) : Map.of("effectiveTo", r.effectiveTo().toString()));
        locations.republishForRegistration(id);
        return registration(id);
    }

    static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}

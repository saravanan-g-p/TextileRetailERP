package com.tre.purchase.vendor;

import static com.tre.purchase.PurchaseErrors.requireUpdated;
import static com.tre.purchase.PurchaseErrors.trim;

import com.tre.commons.api.PageResponse;
import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.gst.Gstin;
import com.tre.commons.reference.RefLocation;
import com.tre.commons.reference.ReferenceData;
import com.tre.commons.security.CurrentUser;
import com.tre.purchase.remote.CatalogClient.Variant;
import com.tre.purchase.remote.Remote;
import com.tre.purchase.vendor.VendorDtos.AddBankAccountRequest;
import com.tre.purchase.vendor.VendorDtos.BankAccount;
import com.tre.purchase.vendor.VendorDtos.Contact;
import com.tre.purchase.vendor.VendorDtos.ContactInput;
import com.tre.purchase.vendor.VendorDtos.RevealedBankAccount;
import com.tre.purchase.vendor.VendorDtos.StatusRequest;
import com.tre.purchase.vendor.VendorDtos.Vendor;
import com.tre.purchase.vendor.VendorDtos.VendorDetail;
import com.tre.purchase.vendor.VendorDtos.VendorItem;
import com.tre.purchase.vendor.VendorDtos.VendorItemRequest;
import com.tre.purchase.vendor.VendorDtos.VendorRequest;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Vendor master (BR-PUR-05/07, BR-TAX-06). GST identity is checked here, before the database constraints, so the user
 * gets a specific message: GSTIN check character, state = GSTIN prefix, PAN = GSTIN characters 3 to 12.
 */
@Service
public class VendorService {

    private final JdbcClient jdbc;
    private final AuditWriter audit;
    private final ReferenceData reference;
    private final BankAccountCipher cipher;
    private final Remote remote;

    VendorService(JdbcClient jdbc, AuditWriter audit, ReferenceData reference, BankAccountCipher cipher, Remote remote) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.reference = reference;
        this.cipher = cipher;
        this.remote = remote;
    }

    public PageResponse<Vendor> search(String q, String status, int page, int size) {
        int s = Math.min(Math.max(size, 1), 200);
        int p = Math.max(page, 0);
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        Map<String, Object> params = new HashMap<>();
        if (q != null && !q.isBlank()) {
            String esc = q.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
            where.append(" AND (code LIKE :prefix OR legal_name LIKE :contains OR trade_name LIKE :contains OR gstin = :exact)");
            params.put("prefix", esc + "%");
            params.put("contains", "%" + esc + "%");
            params.put("exact", q.strip().toUpperCase(java.util.Locale.ROOT));
        }
        if (status != null && !status.isBlank()) {
            where.append(" AND status = :status");
            params.put("status", status);
        }
        long total = jdbc.sql("SELECT COUNT(*) FROM vendor" + where).params(params).query(Long.class).single();
        params.put("limit", s);
        params.put("offset", p * s);
        List<Vendor> rows = jdbc.sql("SELECT " + Vendor.COLUMNS + " FROM vendor" + where + " ORDER BY code LIMIT :limit OFFSET :offset")
                .params(params).query(Vendor.class).list();
        return PageResponse.of(rows, p, s, total);
    }

    public Vendor vendor(long id) {
        return jdbc.sql("SELECT " + Vendor.COLUMNS + " FROM vendor WHERE id=?").param(id).query(Vendor.class).optional()
                .orElseThrow(() -> BusinessException.notFound("PUR-404-VENDOR", "Vendor " + id + " was not found."));
    }

    /** Vendor that may receive new purchase orders. */
    public Vendor requireActive(long id) {
        Vendor v = vendor(id);
        if (!"ACTIVE".equals(v.status())) {
            throw BusinessException.unprocessable("PUR-422-VENDOR-STATUS", "Vendor " + v.code() + " is " + v.status() + ".");
        }
        return v;
    }

    public VendorDetail detail(long id) {
        Vendor v = vendor(id);
        List<Contact> contacts = jdbc.sql("SELECT id, name, designation, phone, email, is_primary FROM vendor_contact WHERE vendor_id=?"
                + " ORDER BY is_primary DESC, id").param(id).query(Contact.class).list();
        return new VendorDetail(v, contacts, directDeliveryLocations(id), bankAccounts(id));
    }

    public List<Long> directDeliveryLocations(long vendorId) {
        return jdbc.sql("SELECT location_id FROM vendor_direct_delivery WHERE vendor_id=? ORDER BY location_id").param(vendorId)
                .query(Long.class).list();
    }

    @Transactional
    public VendorDetail create(VendorRequest r) {
        Identity id = identity(r);
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO vendor (code, legal_name, trade_name, gst_treatment, gstin, pan, state_code, address_line1, address_line2,"
                        + " city, pincode, phone, email, credit_days, prices_tax_inclusive, direct_delivery_allowed, created_by, updated_by)"
                        + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")
                .params(r.code(), r.legalName().strip(), trim(r.tradeName()), r.gstTreatment(), id.gstin(), id.pan(), r.stateCode(),
                        r.addressLine1().strip(), trim(r.addressLine2()), r.city().strip(), r.pincode(), trim(r.phone()), trim(r.email()),
                        r.creditDays() == null ? 30 : r.creditDays(), pricesInclusive(r), Boolean.TRUE.equals(r.directDeliveryAllowed()),
                        CurrentUser.id(), CurrentUser.id())
                .update(keys, "id");
        long vendorId = keys.getKey().longValue();
        replaceChildren(vendorId, r);
        audit.record("VENDOR_CREATED", "vendor", vendorId, null, null, null,
                Map.of("code", r.code(), "gstTreatment", r.gstTreatment(), "stateCode", r.stateCode()));
        return detail(vendorId);
    }

    @Transactional
    public VendorDetail update(long vendorId, VendorRequest r) {
        Vendor before = vendor(vendorId);
        if (r.version() == null) {
            throw BusinessException.badRequest("VAL-400-VERSION", "version is required when updating a vendor.");
        }
        if (!before.code().equals(r.code())) {
            throw BusinessException.unprocessable("PUR-422-VENDOR-CODE", "A vendor code cannot be changed once created.");
        }
        Identity id = identity(r);
        int rows = jdbc.sql("UPDATE vendor SET legal_name=?, trade_name=?, gst_treatment=?, gstin=?, pan=?, state_code=?, address_line1=?,"
                        + " address_line2=?, city=?, pincode=?, phone=?, email=?, credit_days=?, prices_tax_inclusive=?,"
                        + " direct_delivery_allowed=?, updated_by=?, version=version+1 WHERE id=? AND version=?")
                .params(r.legalName().strip(), trim(r.tradeName()), r.gstTreatment(), id.gstin(), id.pan(), r.stateCode(),
                        r.addressLine1().strip(), trim(r.addressLine2()), r.city().strip(), r.pincode(), trim(r.phone()), trim(r.email()),
                        r.creditDays() == null ? before.creditDays() : r.creditDays(), pricesInclusive(r),
                        Boolean.TRUE.equals(r.directDeliveryAllowed()), CurrentUser.id(), vendorId, r.version())
                .update();
        requireUpdated(rows, "Vendor " + before.code());
        replaceChildren(vendorId, r);
        Map<String, Object> changes = new HashMap<>();
        if (!java.util.Objects.equals(before.gstin(), id.gstin())) {
            changes.put("gstin", before.gstin() + " -> " + id.gstin());
        }
        if (!before.gstTreatment().equals(r.gstTreatment())) {
            changes.put("gstTreatment", before.gstTreatment() + " -> " + r.gstTreatment());
        }
        audit.record("VENDOR_UPDATED", "vendor", vendorId, null, null, null, changes);
        return detail(vendorId);
    }

    @Transactional
    public Vendor changeStatus(long vendorId, StatusRequest r) {
        Vendor before = vendor(vendorId);
        int rows = jdbc.sql("UPDATE vendor SET status=?, updated_by=?, version=version+1 WHERE id=? AND version=?")
                .params(r.status(), CurrentUser.id(), vendorId, r.version()).update();
        requireUpdated(rows, "Vendor " + before.code());
        audit.record("VENDOR_STATUS_CHANGED", "vendor", vendorId, null, null, r.reason(),
                Map.of("from", before.status(), "to", r.status()));
        return vendor(vendorId);
    }

    // ---------------------------------------------------------------- bank accounts

    public List<BankAccount> bankAccounts(long vendorId) {
        return jdbc.sql("SELECT id, account_holder, bank_name, ifsc, account_last4, verified_by, verified_at, active, created_by"
                        + " FROM vendor_bank_account WHERE vendor_id=? ORDER BY active DESC, id")
                .param(vendorId)
                .query((rs, i) -> new BankAccount(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        "XXXX" + rs.getString(5), rs.getString(6),
                        rs.getTimestamp(7) == null ? null : rs.getTimestamp(7).toLocalDateTime(), rs.getBoolean(8), rs.getString(9)))
                .list();
    }

    /** New accounts start unverified; a different user verifies them (BR-APR-02) before payments may use them. */
    @Transactional
    public BankAccount addBankAccount(long vendorId, AddBankAccountRequest r) {
        vendor(vendorId);
        byte[] enc = cipher.encrypt(vendorId, r.accountNumber());
        String last4 = r.accountNumber().substring(r.accountNumber().length() - 4);
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO vendor_bank_account (vendor_id, account_holder, bank_name, ifsc, account_number_enc, account_last4,"
                        + " created_by) VALUES (?,?,?,?,?,?,?)")
                .params(vendorId, r.accountHolder().strip(), r.bankName().strip(), r.ifsc(), enc, last4, CurrentUser.id())
                .update(keys, "id");
        long id = keys.getKey().longValue();
        audit.record("VENDOR_BANK_ADDED", "vendor_bank_account", id, null, null, null,
                Map.of("vendorId", vendorId, "ifsc", r.ifsc(), "last4", last4));
        return bankAccount(vendorId, id);
    }

    @Transactional
    public BankAccount verifyBankAccount(long vendorId, long accountId) {
        BankAccount a = bankAccount(vendorId, accountId);
        if (a.verifiedBy() != null) {
            throw BusinessException.conflict("PUR-409-BANK-VERIFIED", "This bank account is already verified.");
        }
        CurrentUser.requireDifferentFrom(a.createdBy(), "PUR-403-SELF-VERIFY",
                "The person who entered a bank account cannot verify it. Ask another authorised user.");
        jdbc.sql("UPDATE vendor_bank_account SET verified_by=?, verified_at=UTC_TIMESTAMP(6) WHERE id=? AND vendor_id=?")
                .params(CurrentUser.id(), accountId, vendorId).update();
        audit.record("VENDOR_BANK_VERIFIED", "vendor_bank_account", accountId, null);
        return bankAccount(vendorId, accountId);
    }

    @Transactional
    public BankAccount deactivateBankAccount(long vendorId, long accountId) {
        bankAccount(vendorId, accountId);
        jdbc.sql("UPDATE vendor_bank_account SET active=FALSE WHERE id=? AND vendor_id=?").params(accountId, vendorId).update();
        audit.record("VENDOR_BANK_DEACTIVATED", "vendor_bank_account", accountId, null);
        return bankAccount(vendorId, accountId);
    }

    /** Every reveal is audited (who saw which account, when). */
    @Transactional
    public RevealedBankAccount reveal(long vendorId, long accountId) {
        byte[] enc = jdbc.sql("SELECT account_number_enc FROM vendor_bank_account WHERE id=? AND vendor_id=?")
                .params(accountId, vendorId).query(byte[].class).optional()
                .orElseThrow(() -> BusinessException.notFound("PUR-404-BANK", "Bank account " + accountId + " was not found."));
        String number = cipher.decrypt(vendorId, enc);
        audit.record("VENDOR_BANK_REVEALED", "vendor_bank_account", accountId, null);
        return new RevealedBankAccount(accountId, number);
    }

    private BankAccount bankAccount(long vendorId, long accountId) {
        return bankAccounts(vendorId).stream().filter(a -> a.id() == accountId).findFirst()
                .orElseThrow(() -> BusinessException.notFound("PUR-404-BANK", "Bank account " + accountId + " was not found."));
    }

    // ---------------------------------------------------------------- vendor items

    public List<VendorItem> items(long vendorId) {
        vendor(vendorId);
        return jdbc.sql("SELECT " + VendorItem.COLUMNS + " FROM vendor_item WHERE vendor_id=? ORDER BY vendor_item_code")
                .param(vendorId).query(VendorItem.class).list();
    }

    public java.util.Optional<VendorItem> item(long vendorId, long variantId) {
        return jdbc.sql("SELECT " + VendorItem.COLUMNS + " FROM vendor_item WHERE vendor_id=? AND variant_id=?")
                .params(vendorId, variantId).query(VendorItem.class).optional();
    }

    /** Insert or update by (vendor, variant). The purchase unit must be the stock unit or have a purchase conversion. */
    @Transactional
    public VendorItem upsertItem(long vendorId, VendorItemRequest r) {
        vendor(vendorId);
        Variant v = remote.variants(List.of(r.variantId())).get(r.variantId());
        if (v.rollTracked() && !v.stockUom().equals(r.purchaseUomCode())) {
            throw BusinessException.unprocessable("PUR-422-ROLL-UOM",
                    "Roll fabric is bought in its stock unit " + v.stockUom() + " so that each roll's length can be checked.");
        }
        remote.purchaseConversion(v.productId(), r.purchaseUomCode(), v.stockUom());
        boolean active = r.active() == null || r.active();
        jdbc.sql("INSERT INTO vendor_item (vendor_id, variant_id, vendor_item_code, vendor_item_name, purchase_uom_code, lead_time_days,"
                        + " active, created_by, updated_by) VALUES (?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE"
                        + " vendor_item_code=VALUES(vendor_item_code), vendor_item_name=VALUES(vendor_item_name),"
                        + " purchase_uom_code=VALUES(purchase_uom_code), lead_time_days=VALUES(lead_time_days), active=VALUES(active),"
                        + " updated_by=VALUES(updated_by), version=version+1")
                .params(vendorId, r.variantId(), r.vendorItemCode().strip(), trim(r.vendorItemName()), r.purchaseUomCode(),
                        r.leadTimeDays(), active, CurrentUser.id(), CurrentUser.id())
                .update();
        audit.record("VENDOR_ITEM_SAVED", "vendor_item", vendorId + ":" + r.variantId(), null, null, null,
                Map.of("vendorItemCode", r.vendorItemCode(), "purchaseUom", r.purchaseUomCode()));
        return item(vendorId, r.variantId()).orElseThrow();
    }

    // ---------------------------------------------------------------- helpers

    private record Identity(String gstin, String pan) {
    }

    static void validateIdentity(String treatment, String gstin, String pan, String stateCode) {
        if ("UNREGISTERED".equals(treatment)) {
            if (gstin != null) {
                throw BusinessException.unprocessable("PUR-422-GSTIN-UNREGISTERED", "An unregistered vendor has no GSTIN; remove it or change the GST treatment.");
            }
            return;
        }
        if (gstin == null) {
            throw BusinessException.unprocessable("PUR-422-GSTIN-REQUIRED", treatment + " vendors must have a GSTIN.");
        }
        if (!Gstin.isValid(gstin)) {
            throw BusinessException.unprocessable("PUR-422-GSTIN", "GSTIN " + gstin + " is not valid (format or check character).");
        }
        if (!Gstin.stateCode(gstin).equals(stateCode)) {
            throw BusinessException.unprocessable("PUR-422-GSTIN-STATE",
                    "GSTIN " + gstin + " belongs to state " + Gstin.stateCode(gstin) + ", but the vendor state is " + stateCode + ".");
        }
        if (pan != null && !Gstin.pan(gstin).equals(pan)) {
            throw BusinessException.unprocessable("PUR-422-PAN-MISMATCH", "PAN " + pan + " does not match the PAN inside GSTIN " + gstin + ".");
        }
    }

    private Identity identity(VendorRequest r) {
        String gstin = trim(r.gstin()) == null ? null : r.gstin().strip().toUpperCase(java.util.Locale.ROOT);
        String pan = trim(r.pan());
        validateIdentity(r.gstTreatment(), gstin, pan, r.stateCode());
        return new Identity(gstin, pan == null && gstin != null ? Gstin.pan(gstin) : pan);
    }

    /** Composition and unregistered vendors do not charge GST, so their prices are never "GST-inclusive". */
    private static boolean pricesInclusive(VendorRequest r) {
        return "REGISTERED".equals(r.gstTreatment()) && Boolean.TRUE.equals(r.pricesTaxInclusive());
    }

    private void replaceChildren(long vendorId, VendorRequest r) {
        if (r.contacts() != null) {
            long primaries = r.contacts().stream().filter(c -> Boolean.TRUE.equals(c.isPrimary())).count();
            if (primaries > 1) {
                throw BusinessException.unprocessable("PUR-422-CONTACT-PRIMARY", "Only one contact can be the primary contact.");
            }
            jdbc.sql("DELETE FROM vendor_contact WHERE vendor_id=?").param(vendorId).update();
            for (ContactInput c : r.contacts()) {
                jdbc.sql("INSERT INTO vendor_contact (vendor_id, name, designation, phone, email, is_primary) VALUES (?,?,?,?,?,?)")
                        .params(vendorId, c.name().strip(), trim(c.designation()), trim(c.phone()), trim(c.email()),
                                Boolean.TRUE.equals(c.isPrimary()))
                        .update();
            }
        }
        if (r.directDeliveryLocationIds() == null) {
            // not sent: keep the current branches, unless direct delivery was switched off
            if (!Boolean.TRUE.equals(r.directDeliveryAllowed())) {
                jdbc.sql("DELETE FROM vendor_direct_delivery WHERE vendor_id=?").param(vendorId).update();
            }
            return;
        }
        List<Long> wanted = List.copyOf(new LinkedHashSet<>(r.directDeliveryLocationIds()));
        if (!wanted.isEmpty() && !Boolean.TRUE.equals(r.directDeliveryAllowed())) {
            throw BusinessException.unprocessable("PUR-422-DIRECT-DELIVERY",
                    "Turn on direct delivery for the vendor before listing branches that may receive directly.");
        }
        for (Long locationId : wanted) {
            RefLocation loc = reference.requireActiveLocation(locationId);
            if (!"BRANCH".equals(loc.locationType())) {
                throw BusinessException.unprocessable("PUR-422-DIRECT-DELIVERY-LOCATION",
                        loc.code() + " is not a branch. Direct delivery is only to branches (BR-PUR-05).");
            }
        }
        List<Long> current = directDeliveryLocations(vendorId);
        if (!current.equals(wanted.stream().sorted().toList())) {
            jdbc.sql("DELETE FROM vendor_direct_delivery WHERE vendor_id=?").param(vendorId).update();
            for (Long locationId : wanted) {
                jdbc.sql("INSERT INTO vendor_direct_delivery (vendor_id, location_id, enabled_by) VALUES (?,?,?)")
                        .params(vendorId, locationId, CurrentUser.id()).update();
            }
        }
    }
}

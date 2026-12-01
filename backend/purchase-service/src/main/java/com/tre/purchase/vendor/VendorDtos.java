package com.tre.purchase.vendor;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public final class VendorDtos {

    private VendorDtos() {
    }

    public record Vendor(long id, String code, String legalName, String tradeName, String gstTreatment, String gstin,
            String pan, String stateCode, String addressLine1, String addressLine2, String city, String pincode, String phone,
            String email, int creditDays, boolean pricesTaxInclusive, boolean directDeliveryAllowed, String status,
            int version) {

        static final String COLUMNS = "id, code, legal_name, trade_name, gst_treatment, gstin, pan, state_code, address_line1,"
                + " address_line2, city, pincode, phone, email, credit_days, prices_tax_inclusive, direct_delivery_allowed, status,"
                + " version";

        public boolean chargesGst() {
            return "REGISTERED".equals(gstTreatment);
        }
    }

    public record Contact(long id, String name, String designation, String phone, String email, boolean isPrimary) {
    }

    public record VendorDetail(Vendor vendor, List<Contact> contacts, List<Long> directDeliveryLocationIds,
            List<BankAccount> bankAccounts) {
    }

    /** Masked: the full number is only returned by the reveal endpoint (VENDOR_BANK_VIEW, audited). */
    public record BankAccount(long id, String accountHolder, String bankName, String ifsc, String maskedNumber,
            String verifiedBy, LocalDateTime verifiedAt, boolean active, String createdBy) {
    }

    public record ContactInput(@NotBlank @Size(max = 120) String name, @Size(max = 60) String designation,
            @Size(max = 20) @Pattern(regexp = "^[0-9+ -]*$") String phone, @Email @Size(max = 160) String email,
            Boolean isPrimary) {
    }

    /**
     * gstin is required for REGISTERED and COMPOSITION vendors and must be absent for UNREGISTERED ones. When a GSTIN is
     * given, its first two digits are the state and characters 3 to 12 are the PAN.
     */
    public record VendorRequest(
            @NotBlank @Size(max = 20) @Pattern(regexp = "^[A-Z0-9-]+$", message = "use capital letters, digits and -") String code,
            @NotBlank @Size(max = 200) String legalName,
            @Size(max = 200) String tradeName,
            @NotBlank @Pattern(regexp = "^(REGISTERED|UNREGISTERED|COMPOSITION)$") String gstTreatment,
            @Size(min = 15, max = 15) String gstin,
            @Pattern(regexp = "^[A-Z]{5}[0-9]{4}[A-Z]$", message = "PAN format is AAAAA9999A") String pan,
            @NotBlank @Pattern(regexp = "^[0-9]{2}$") String stateCode,
            @NotBlank @Size(max = 200) String addressLine1,
            @Size(max = 200) String addressLine2,
            @NotBlank @Size(max = 80) String city,
            @NotBlank @Pattern(regexp = "^[1-9][0-9]{5}$", message = "6-digit PIN code") String pincode,
            @Size(max = 20) @Pattern(regexp = "^[0-9+ -]*$") String phone,
            @Email @Size(max = 160) String email,
            @Min(0) @Max(365) Integer creditDays,
            Boolean pricesTaxInclusive,
            Boolean directDeliveryAllowed,
            @Size(max = 10) List<@Valid ContactInput> contacts,
            @Size(max = 50) List<Long> directDeliveryLocationIds,
            Integer version) {
    }

    public record StatusRequest(@NotBlank @Pattern(regexp = "^(ACTIVE|BLOCKED|INACTIVE)$") String status,
            @NotBlank @Size(max = 300) String reason, @NotNull Integer version) {
    }

    public record AddBankAccountRequest(@NotBlank @Size(max = 200) String accountHolder,
            @NotBlank @Size(max = 120) String bankName,
            @NotBlank @Pattern(regexp = "^[A-Z]{4}0[A-Z0-9]{6}$", message = "IFSC format is AAAA0XXXXXX") String ifsc,
            @NotBlank @Pattern(regexp = "^[0-9]{9,18}$", message = "9 to 18 digits") String accountNumber) {
    }

    public record RevealedBankAccount(long id, String accountNumber) {
    }

    public record VendorItem(long id, long vendorId, long variantId, String vendorItemCode, String vendorItemName,
            String purchaseUomCode, BigDecimal lastUnitPrice, Integer leadTimeDays, boolean active, int version) {

        static final String COLUMNS = "id, vendor_id, variant_id, vendor_item_code, vendor_item_name, purchase_uom_code,"
                + " last_unit_price, lead_time_days, active, version";
    }

    public record VendorItemRequest(@NotNull Long variantId,
            @NotBlank @Size(max = 50) String vendorItemCode,
            @Size(max = 200) String vendorItemName,
            @NotBlank @Size(max = 10) String purchaseUomCode,
            @Min(0) @Max(365) Integer leadTimeDays,
            Boolean active) {
    }
}

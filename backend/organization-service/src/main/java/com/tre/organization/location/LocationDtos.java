package com.tre.organization.location;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

public final class LocationDtos {

    private LocationDtos() {
    }

    /** A location as shown to clients, with the GSTIN resolved for invoices and labels. */
    public record LocationResponse(long id, String code, String name, String locationType, boolean stockHolding,
            Long gstRegistrationId, String gstin, String stateCode, String addressLine1, String addressLine2, String city,
            String district, String pincode, String phone, String email, LocalDate openedOn, LocalDate closedOn,
            String status, int version) {

        static LocationResponse of(LocationRow l, String gstin) {
            return new LocationResponse(l.id(), l.code(), l.name(), l.locationType(), l.stockHolding(), l.gstRegistrationId(),
                    gstin, l.stateCode(), l.addressLine1(), l.addressLine2(), l.city(), l.district(), l.pincode(), l.phone(),
                    l.email(), l.openedOn(), l.closedOn(), l.status(), l.version());
        }
    }

    public record CreateLocationRequest(
            @NotBlank @Pattern(regexp = "^[A-Z0-9]{2,6}$", message = "2 to 6 capital letters or digits") String code,
            @NotBlank @Size(max = 120) String name,
            @NotBlank @Pattern(regexp = "^(HEAD_OFFICE|CENTRAL_WAREHOUSE|MANUFACTURING_UNIT|BRANCH)$") String locationType,
            @NotBlank @Size(max = 200) String addressLine1,
            @Size(max = 200) String addressLine2,
            @NotBlank @Size(max = 80) String city,
            @Size(max = 80) String district,
            @NotBlank @Pattern(regexp = "^[1-9][0-9]{5}$", message = "6-digit PIN code") String pincode,
            @Size(max = 20) String phone,
            @Email @Size(max = 160) String email,
            LocalDate openedOn) {
    }

    public record UpdateLocationRequest(
            @NotBlank @Size(max = 120) String name,
            @NotBlank @Size(max = 200) String addressLine1,
            @Size(max = 200) String addressLine2,
            @NotBlank @Size(max = 80) String city,
            @Size(max = 80) String district,
            @NotBlank @Pattern(regexp = "^[1-9][0-9]{5}$") String pincode,
            @Size(max = 20) String phone,
            @Email @Size(max = 160) String email,
            LocalDate openedOn,
            @NotNull @PositiveOrZero Integer version) {
    }

    public record ChangeStatusRequest(
            @NotBlank @Pattern(regexp = "^(ACTIVE|INACTIVE|CLOSED)$") String status,
            LocalDate closedOn,
            @NotBlank @Size(max = 300) String reason,
            @NotNull @PositiveOrZero Integer version) {
    }
}

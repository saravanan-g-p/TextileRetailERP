package com.tre.organization.organization;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

public final class OrganizationDtos {

    private OrganizationDtos() {
    }

    public record CreateOrganizationRequest(
            @NotBlank @Pattern(regexp = "^[A-Z0-9]{2,10}$", message = "2 to 10 capital letters or digits") String code,
            @NotBlank @Size(max = 200) String legalName,
            @Size(max = 200) String tradeName,
            @NotBlank @Pattern(regexp = "^[A-Z]{5}[0-9]{4}[A-Z]$", message = "PAN must look like ABCDE1234F") String pan,
            @Size(max = 21) String cin,
            @NotBlank @Size(max = 200) String addressLine1,
            @Size(max = 200) String addressLine2,
            @NotBlank @Size(max = 80) String city,
            @NotBlank @Pattern(regexp = "^[0-9]{2}$", message = "2-digit GST state code") String stateCode,
            @NotBlank @Pattern(regexp = "^[1-9][0-9]{5}$", message = "6-digit PIN code") String pincode,
            @Size(max = 20) String phone,
            @Email @Size(max = 160) String email) {
    }

    public record UpdateOrganizationRequest(
            @NotBlank @Size(max = 200) String legalName,
            @Size(max = 200) String tradeName,
            @Size(max = 21) String cin,
            @NotBlank @Size(max = 200) String addressLine1,
            @Size(max = 200) String addressLine2,
            @NotBlank @Size(max = 80) String city,
            @NotBlank @Pattern(regexp = "^[0-9]{2}$") String stateCode,
            @NotBlank @Pattern(regexp = "^[1-9][0-9]{5}$") String pincode,
            @Size(max = 20) String phone,
            @Email @Size(max = 160) String email,
            @NotNull @PositiveOrZero Integer version) {
    }

    public record CreateGstRegistrationRequest(
            @NotBlank @Pattern(regexp = "^[0-9A-Z]{15}$", message = "15 capital letters or digits") String gstin,
            @NotBlank @Size(max = 200) String legalName,
            @Pattern(regexp = "^(REGULAR|COMPOSITION)$") String registrationType,
            @NotNull LocalDate effectiveFrom) {
    }

    public record UpdateGstRegistrationRequest(
            @NotBlank @Size(max = 200) String legalName,
            LocalDate effectiveTo,
            @NotNull @PositiveOrZero Integer version) {
    }
}

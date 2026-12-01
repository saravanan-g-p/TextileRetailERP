package com.tre.organization.organization;

public record OrganizationRow(long id, String code, String legalName, String tradeName, String pan, String cin,
        String baseCurrency, String timezone, int fyStartMonth, String addressLine1, String addressLine2, String city,
        String stateCode, String pincode, String phone, String email, int version) {
}

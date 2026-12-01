package com.tre.organization.config;

import com.tre.commons.error.ConstraintMessages;
import com.tre.commons.error.ConstraintMessages.Entry;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Maps database constraint names to stable error codes and readable messages (RFC 9457 responses). */
@Configuration(proxyBeanMethods = false)
class OrgConstraintMessages {

    @Bean
    ConstraintMessages constraintMessages() {
        return ConstraintMessages.of(Map.ofEntries(
                Map.entry("uk_organization_code", new Entry("ORG-409-CODE", "An organization with this code already exists.")),
                Map.entry("ck_organization_pan", new Entry("ORG-422-PAN", "PAN must look like ABCDE1234F.")),
                Map.entry("ck_organization_pincode", new Entry("ORG-422-PINCODE", "PIN code must be 6 digits and not start with 0.")),
                Map.entry("uk_gst_registration_gstin", new Entry("ORG-409-GSTIN", "This GSTIN is already registered.")),
                Map.entry("ck_gst_registration_format", new Entry("ORG-422-GSTIN", "GSTIN format is not valid.")),
                Map.entry("ck_gst_registration_state", new Entry("ORG-422-GSTIN-STATE", "The first two GSTIN digits must equal the state code.")),
                Map.entry("uk_location_org_code", new Entry("ORG-409-LOCATION-CODE", "A location with this code already exists.")),
                Map.entry("ck_location_code", new Entry("ORG-422-LOCATION-CODE", "Location code must be 2 to 6 capital letters or digits.")),
                Map.entry("ck_location_physical", new Entry("ORG-422-LOCATION-ADDRESS", "Physical locations need a GST registration, state and PIN code.")),
                Map.entry("ck_location_ho_no_stock", new Entry("ORG-422-HO-STOCK", "The head office cannot hold stock.")),
                Map.entry("uk_financial_year", new Entry("ORG-409-FY", "This financial year already exists.")),
                Map.entry("uk_setting_value", new Entry("ORG-409-SETTING-DATE", "A value for this setting, scope and start date already exists.")),
                Map.entry("ck_setting_value_sod", new Entry("ORG-403-SELF-APPROVAL", "You cannot approve your own setting change.")),
                Map.entry("uk_approval_rule", new Entry("ORG-409-APPROVAL-RULE", "This approval rule already exists for that start date.")),
                Map.entry("uk_reason_code", new Entry("ORG-409-REASON-CODE", "This reason code already exists in the group.")),
                Map.entry("uk_transfer_route", new Entry("ORG-409-ROUTE", "A route between these locations already exists.")),
                Map.entry("ck_transfer_route_distinct", new Entry("ORG-422-ROUTE-SAME", "A route needs two different locations."))));
    }
}

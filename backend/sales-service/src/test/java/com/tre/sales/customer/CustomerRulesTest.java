package com.tre.sales.customer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tre.commons.error.BusinessException;
import org.junit.jupiter.api.Test;

class CustomerRulesTest {

    @Test
    void indianMobilesAreStoredWithCountryCode() {
        assertThat(CustomerService.normalizeMobile("98765 43210")).isEqualTo("919876543210");
        assertThat(CustomerService.normalizeMobile("09876543210")).isEqualTo("919876543210");
        assertThat(CustomerService.normalizeMobile("+91-98765-43210")).isEqualTo("919876543210");
        assertThat(CustomerService.normalizeMobile(" ")).isNull();
        assertThatThrownBy(() -> CustomerService.normalizeMobile("12345")).isInstanceOf(BusinessException.class);
    }

    @Test
    void gstinCheckDigitIsVerified() {
        assertThatThrownBy(() -> CustomerService.normalizeGstin("33AAAAA0000A1Z0")).isInstanceOf(BusinessException.class);
    }
}

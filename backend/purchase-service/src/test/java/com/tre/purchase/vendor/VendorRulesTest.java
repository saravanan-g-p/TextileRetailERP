package com.tre.purchase.vendor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tre.commons.error.BusinessException;
import com.tre.purchase.config.PurchaseProperties;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class VendorRulesTest {

    @Test
    void gstIdentity() {
        assertThatCode(() -> VendorService.validateIdentity("REGISTERED", "33AAPFU0939F1Z2", "AAPFU0939F", "33")).doesNotThrowAnyException();
        assertThatThrownBy(() -> VendorService.validateIdentity("REGISTERED", "33AAPFU0939F1Z3", null, "33"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("not valid");
        assertThatThrownBy(() -> VendorService.validateIdentity("REGISTERED", "33AAPFU0939F1Z2", null, "29"))
                .hasMessageContaining("belongs to state 33");
        assertThatThrownBy(() -> VendorService.validateIdentity("COMPOSITION", null, null, "33")).hasMessageContaining("must have a GSTIN");
        assertThatThrownBy(() -> VendorService.validateIdentity("UNREGISTERED", "33AAPFU0939F1Z2", null, "33"))
                .hasMessageContaining("no GSTIN");
        assertThatThrownBy(() -> VendorService.validateIdentity("REGISTERED", "33AAPFU0939F1Z2", "ABCDE1234F", "33"))
                .hasMessageContaining("does not match");
    }

    @Test
    void bankCipherRoundTripIsBoundToVendor() {
        String key = Base64.getEncoder().encodeToString(new byte[32]);
        BankAccountCipher cipher = new BankAccountCipher(new PurchaseProperties(6, (short) 1, key, 1));
        byte[] enc = cipher.encrypt(7, "123456789012");
        assertThat(enc[0]).isEqualTo((byte) 1);
        assertThat(cipher.decrypt(7, enc)).isEqualTo("123456789012");
        assertThatThrownBy(() -> cipher.decrypt(8, enc)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void bankCipherWithoutKeyAnswers503() {
        BankAccountCipher cipher = new BankAccountCipher(new PurchaseProperties(6, (short) 1, null, 1));
        assertThat(cipher.configured()).isFalse();
        assertThatThrownBy(() -> cipher.encrypt(1, "123456789")).isInstanceOf(BusinessException.class)
                .hasMessageContaining("not configured");
    }
}

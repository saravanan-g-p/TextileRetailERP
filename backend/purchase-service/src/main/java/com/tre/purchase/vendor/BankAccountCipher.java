package com.tre.purchase.vendor;

import com.tre.commons.error.BusinessException;
import com.tre.purchase.config.PurchaseProperties;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * AES-256-GCM for vendor bank account numbers. Layout: key id (1 byte) | IV (12 bytes) | ciphertext + 16-byte tag.
 * The vendor id is bound as associated data, so a ciphertext copied onto another vendor's row does not decrypt.
 * The key lives only in external configuration.
 */
@Component
public class BankAccountCipher {

    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKey key;
    private final byte keyId;
    private final SecureRandom random = new SecureRandom();

    public BankAccountCipher(PurchaseProperties properties) {
        this.keyId = (byte) properties.bankAccountKeyId();
        String encoded = properties.bankAccountKey();
        if (encoded == null || encoded.isBlank()) {
            this.key = null;
            return;
        }
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(encoded.strip());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("tre.purchase.bank-account-key is not valid base64");
        }
        if (raw.length != 32) {
            throw new IllegalStateException("tre.purchase.bank-account-key must decode to 32 bytes (AES-256)");
        }
        this.key = new SecretKeySpec(raw, "AES");
    }

    public boolean configured() {
        return key != null;
    }

    public byte[] encrypt(long vendorId, String accountNumber) {
        requireKey();
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            c.updateAAD(aad(vendorId));
            byte[] ct = c.doFinal(accountNumber.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.allocate(1 + IV_BYTES + ct.length).put(keyId).put(iv).put(ct).array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Bank account encryption failed", e);
        }
    }

    public String decrypt(long vendorId, byte[] stored) {
        requireKey();
        if (stored == null || stored.length < 1 + IV_BYTES + 16) {
            throw new IllegalStateException("Stored bank account ciphertext is malformed");
        }
        if (stored[0] != keyId) {
            throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "PUR-503-BANK-KEY",
                    "This bank account was encrypted with key " + stored[0] + "; the configured key is " + keyId + ".");
        }
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, stored, 1, IV_BYTES));
            c.updateAAD(aad(vendorId));
            byte[] plain = c.doFinal(stored, 1 + IV_BYTES, stored.length - 1 - IV_BYTES);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Bank account ciphertext failed authentication", e);
        }
    }

    private void requireKey() {
        if (key == null) {
            throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "PUR-503-BANK-KEY",
                    "Vendor bank accounts are unavailable: the encryption key is not configured (tre.purchase.bank-account-key).");
        }
    }

    private static byte[] aad(long vendorId) {
        return ("vendor:" + vendorId).getBytes(StandardCharsets.US_ASCII);
    }
}

package com.tre.identity.config;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Token signing keys from a PKCS#12 keystore outside source control (architecture 05 section 3).
 * Every RSA private-key entry in the keystore is published in the JWK set, so a new key can be
 * added before the old one is retired; the entry named {@code key-alias} signs new tokens.
 * Development only: {@code generate-if-missing=true} creates an in-memory key (tokens become
 * invalid on restart, users simply log in again).
 */
@Configuration(proxyBeanMethods = false)
public class SigningKeyConfig {

    private static final Logger log = LoggerFactory.getLogger(SigningKeyConfig.class);

    /** The published key set and the id of the key that signs new tokens (set as {@code kid} on every token). */
    public record SigningKeys(JWKSet keySet, String activeKeyId) {
    }

    @Bean
    JWKSource<SecurityContext> jwkSource(SigningKeys keys) {
        return new ImmutableJWKSet<>(keys.keySet());
    }

    @Bean
    SigningKeys signingKeys(IdentityProperties properties) throws Exception {
        IdentityProperties.Signing signing = properties.signing();
        if (signing != null && signing.keystorePath() != null && Files.exists(Path.of(signing.keystorePath()))) {
            List<com.nimbusds.jose.jwk.JWK> keys = load(signing);
            return new SigningKeys(new JWKSet(keys), keys.getFirst().getKeyID());
        }
        if (signing != null && signing.generateIfMissing()) {
            log.warn("event.action=signing-key.generated No keystore configured: using a temporary key. DEVELOPMENT ONLY.");
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(3072);
            KeyPair pair = generator.generateKeyPair();
            RSAKey key = new RSAKey.Builder((RSAPublicKey) pair.getPublic()).privateKey(pair.getPrivate())
                    .keyID("dev-" + System.currentTimeMillis()).build();
            return new SigningKeys(new JWKSet(key), key.getKeyID());
        }
        throw new IllegalStateException("tre.identity.signing.keystore-path is not configured or the file does not exist."
                + " Create it with scripts/windows/create-signing-key.ps1 (see deployment/README).");
    }

    private static List<com.nimbusds.jose.jwk.JWK> load(IdentityProperties.Signing signing) throws Exception {
        char[] password = signing.keystorePassword() == null ? new char[0] : signing.keystorePassword().toCharArray();
        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(Path.of(signing.keystorePath()))) {
            ks.load(in, password);
        }
        List<com.nimbusds.jose.jwk.JWK> keys = new ArrayList<>();
        for (String alias : Collections.list(ks.aliases())) {
            if (!ks.isKeyEntry(alias)) {
                continue;
            }
            PrivateKey pk = (PrivateKey) ks.getKey(alias, password);
            Certificate cert = ks.getCertificate(alias);
            if (pk instanceof RSAPrivateKey rsa && cert.getPublicKey() instanceof RSAPublicKey pub) {
                RSAKey key = new RSAKey.Builder(pub).privateKey(rsa).keyID(alias).build();
                if (alias.equals(signing.keyAlias())) {
                    keys.addFirst(key); // first key is used for signing
                } else {
                    keys.add(key);
                }
            }
        }
        if (keys.isEmpty() || !keys.getFirst().getKeyID().equals(signing.keyAlias())) {
            throw new IllegalStateException("Keystore has no RSA key entry named " + signing.keyAlias());
        }
        log.info("event.action=signing-key.loaded keys={} active={}", keys.size(), signing.keyAlias());
        return keys;
    }
}

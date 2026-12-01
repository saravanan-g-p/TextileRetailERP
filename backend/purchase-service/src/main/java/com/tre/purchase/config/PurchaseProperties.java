package com.tre.purchase.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param topicPartitions partitions for purchase topics
 * @param topicReplicas replication factor (1 for a single on-premise broker)
 * @param bankAccountKey base64 AES-256 key that encrypts vendor bank account numbers. Comes from external config
 *        ({@code TRE_PURCHASE_BANK_ACCOUNT_KEY}); never from source control. When absent the service still runs, but
 *        bank-account endpoints answer 503 until it is configured.
 * @param bankAccountKeyId one-byte key id written in front of each ciphertext, so a future key rotation can tell old
 *        and new ciphertexts apart
 */
@ConfigurationProperties("tre.purchase")
public record PurchaseProperties(
        @DefaultValue("6") int topicPartitions,
        @DefaultValue("1") short topicReplicas,
        String bankAccountKey,
        @DefaultValue("1") int bankAccountKeyId) {

    public PurchaseProperties {
        if (bankAccountKeyId < 1 || bankAccountKeyId > 127) {
            throw new IllegalArgumentException("tre.purchase.bank-account-key-id must be 1 to 127");
        }
    }
}

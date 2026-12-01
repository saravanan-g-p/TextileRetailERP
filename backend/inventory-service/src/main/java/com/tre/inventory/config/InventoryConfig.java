package com.tre.inventory.config;

import com.tre.commons.error.ConstraintMessages;
import com.tre.commons.error.ConstraintMessages.Entry;
import com.tre.commons.outbox.OutboxWriter;
import com.tre.inventory.event.InventoryEvents;
import java.util.Arrays;
import java.util.Map;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;

@Configuration(proxyBeanMethods = false)
class InventoryConfig {

    /** Topics inventory produces; consumers' topics are created by their producers. */
    @Bean
    KafkaAdmin.NewTopics inventoryTopics(InventoryProperties p) {
        return new KafkaAdmin.NewTopics(Arrays.stream(InventoryEvents.ALL)
                .map(e -> TopicBuilder.name(OutboxWriter.topicFor(e, 1)).partitions(p.topicPartitions()).replicas(p.topicReplicas()).build())
                .toArray(NewTopic[]::new));
    }

    @Bean
    ConstraintMessages constraintMessages() {
        return ConstraintMessages.of(Map.ofEntries(
                Map.entry("ck_stock_balance_non_negative", new Entry("INV-409-INSUFFICIENT", "Not enough stock for this movement (negative stock is not allowed).")),
                Map.entry("ck_fabric_roll_lengths", new Entry("INV-409-ROLL-LENGTH", "The roll does not have that much length available.")),
                Map.entry("uk_fabric_roll_barcode", new Entry("INV-409-ROLL-BARCODE", "This roll barcode already exists.")),
                Map.entry("uk_stock_ledger_source", new Entry("INV-409-ALREADY-POSTED", "This document line was already posted to stock.")),
                Map.entry("ck_transfer_request_sod", new Entry("INV-403-SELF-APPROVAL", "The requester cannot approve their own transfer request.")),
                Map.entry("ck_stock_adjustment_sod", new Entry("INV-403-SELF-APPROVAL", "The requester cannot approve their own adjustment.")),
                Map.entry("ck_transfer_discrepancy_sod", new Entry("INV-403-SELF-RESOLVE", "The person who recorded a discrepancy cannot resolve it."))));
    }
}

package com.tre.purchase.config;

import com.tre.commons.error.ConstraintMessages;
import com.tre.commons.error.ConstraintMessages.Entry;
import com.tre.purchase.event.PurchaseEvents;
import com.tre.tax.TaxCalculator;
import java.util.Map;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration(proxyBeanMethods = false)
class PurchaseConfig {

    @Bean
    TaxCalculator taxCalculator() {
        return new TaxCalculator();
    }

    /** Snapshot per PO: compacted, so a new consumer can rebuild "on order" from the topic. */
    @Bean
    NewTopic poChangedTopic(PurchaseProperties p) {
        return TopicBuilder.name(PurchaseEvents.PO_TOPIC).partitions(p.topicPartitions()).replicas(p.topicReplicas()).compact()
                .config("min.compaction.lag.ms", "3600000").build();
    }

    @Bean
    NewTopic grnPostedTopic(PurchaseProperties p) {
        return TopicBuilder.name(PurchaseEvents.GRN_TOPIC).partitions(p.topicPartitions()).replicas(p.topicReplicas()).build();
    }

    @Bean
    NewTopic qcCompletedTopic(PurchaseProperties p) {
        return TopicBuilder.name(PurchaseEvents.QC_TOPIC).partitions(p.topicPartitions()).replicas(p.topicReplicas()).build();
    }

    @Bean
    ConstraintMessages constraintMessages() {
        return ConstraintMessages.of(Map.ofEntries(
                Map.entry("uk_vendor_code", new Entry("PUR-409-VENDOR-CODE", "A vendor with this code already exists.")),
                Map.entry("uk_vendor_gstin", new Entry("PUR-409-VENDOR-GSTIN", "Another vendor already has this GSTIN.")),
                Map.entry("ck_vendor_gstin_format", new Entry("PUR-422-GSTIN", "The GSTIN format or state does not match.")),
                Map.entry("ck_vendor_bank_sod", new Entry("PUR-403-SELF-VERIFY", "The person who entered a bank account cannot verify it.")),
                Map.entry("uk_vendor_item_variant", new Entry("PUR-409-VENDOR-ITEM", "This item is already linked to the vendor.")),
                Map.entry("uk_vendor_item_code", new Entry("PUR-409-VENDOR-ITEM-CODE", "The vendor already uses this item code for another item.")),
                Map.entry("ck_purchase_order_sod", new Entry("PUR-403-SELF-APPROVAL", "The creator of a purchase order cannot approve it.")),
                Map.entry("ck_approval_record_sod", new Entry("PUR-403-SELF-APPROVAL", "The requester cannot decide their own approval.")),
                Map.entry("ck_purchase_order_line_over", new Entry("PUR-422-OVER-RECEIPT", "This receipt is above the ordered quantity plus tolerance.")),
                Map.entry("uk_goods_receipt_roll_barcode", new Entry("PUR-409-ROLL-BARCODE", "This roll barcode is already used.")),
                Map.entry("uk_qc_inspection_line", new Entry("PUR-422-QC-DUPLICATE", "The same line or roll is inspected twice."))));
    }
}

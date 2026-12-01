package com.tre.sales.config;

import com.tre.commons.error.ConstraintMessages;
import com.tre.commons.error.ConstraintMessages.Entry;
import com.tre.sales.event.SalesEvents;
import com.tre.sales.invoice.InvoiceCalculator;
import com.tre.tax.TaxCalculator;
import java.util.Map;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration(proxyBeanMethods = false)
class SalesConfig {

    @Bean
    TaxCalculator taxCalculator() {
        return new TaxCalculator();
    }

    @Bean
    InvoiceCalculator invoiceCalculator(TaxCalculator tax) {
        return new InvoiceCalculator(tax);
    }

    @Bean
    NewTopic invoicePostedTopic(SalesProperties p) {
        return TopicBuilder.name(SalesEvents.INVOICE_TOPIC).partitions(p.topicPartitions()).replicas(p.topicReplicas()).build();
    }

    @Bean
    NewTopic billAbandonedTopic(SalesProperties p) {
        return TopicBuilder.name(SalesEvents.ABANDONED_TOPIC).partitions(p.topicPartitions()).replicas(p.topicReplicas()).build();
    }

    @Bean
    NewTopic returnPostedTopic(SalesProperties p) {
        return TopicBuilder.name(SalesEvents.RETURN_TOPIC).partitions(p.topicPartitions()).replicas(p.topicReplicas()).build();
    }

    @Bean
    NewTopic invoiceVoidedTopic(SalesProperties p) {
        return TopicBuilder.name(SalesEvents.VOID_TOPIC).partitions(p.topicPartitions()).replicas(p.topicReplicas()).build();
    }

    @Bean
    ConstraintMessages constraintMessages() {
        return ConstraintMessages.of(Map.ofEntries(
                Map.entry("uk_customer_mobile", new Entry("SAL-409-CUSTOMER-MOBILE", "Another customer already has this mobile number.")),
                Map.entry("uk_customer_gstin", new Entry("SAL-409-CUSTOMER-GSTIN", "Another customer already has this GSTIN.")),
                Map.entry("ck_customer_gstin", new Entry("SAL-422-GSTIN", "The GSTIN, legal name or state does not match.")),
                Map.entry("uk_shift_one_open_per_terminal", new Entry("SAL-409-SHIFT-OPEN", "This terminal already has an open shift.")),
                Map.entry("uk_bill_line_uuid", new Entry("SAL-409-LINE-UUID", "This line id is already used on another bill.")),
                Map.entry("uk_discount_override_grant", new Entry("SAL-409-OVERRIDE-USED", "This supervisor approval was already used.")),
                Map.entry("ck_discount_override_sod", new Entry("SAL-403-OVERRIDE-SELF", "A supervisor cannot approve their own request.")),
                Map.entry("ck_bill_line_mrp", new Entry("SAL-422-ABOVE-MRP", "The selling price is above the MRP.")),
                Map.entry("uk_sales_invoice_bill", new Entry("SAL-409-BILL-INVOICED", "This bill is already invoiced.")),
                Map.entry("ck_sales_invoice_totals", new Entry("SAL-500-TOTALS", "Invoice totals do not add up.")),
                Map.entry("ck_sales_invoice_line_amounts", new Entry("SAL-500-LINE-TOTALS", "Invoice line amounts do not add up.")),
                Map.entry("ck_sales_invoice_line_qty", new Entry("SAL-409-RETURNED", "More than the sold quantity would be returned.")),
                Map.entry("ck_sales_return_line_amounts", new Entry("SAL-500-RETURN-TOTALS", "Return line amounts do not add up.")),
                Map.entry("ck_credit_note_balance", new Entry("SAL-409-CREDIT-NOTE-BALANCE", "The credit note balance is not enough."))));
    }
}

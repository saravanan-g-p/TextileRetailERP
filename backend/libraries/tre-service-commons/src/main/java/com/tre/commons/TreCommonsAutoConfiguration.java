package com.tre.commons;

import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.ConstraintMessages;
import com.tre.commons.error.ProblemDetailsAdvice;
import com.tre.commons.feign.TokenRelayRequestInterceptor;
import com.tre.commons.idempotency.IdempotencyService;
import com.tre.commons.messaging.EventReader;
import com.tre.commons.messaging.ProcessedEventGuard;
import com.tre.commons.numbering.DocumentNumberAllocator;
import com.tre.commons.outbox.OutboxHealthIndicator;
import com.tre.commons.outbox.OutboxRelay;
import com.tre.commons.outbox.OutboxWriter;
import com.tre.commons.reference.ReferenceData;
import com.tre.commons.reference.ReferenceDataConsumer;
import com.tre.commons.time.BusinessClock;
import com.tre.commons.web.CorrelationIdFilter;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.backoff.FixedBackOff;
import tools.jackson.databind.ObjectMapper;

/**
 * Wires the commons components. Switches (all default on where the dependency is present):
 * {@code tre.outbox.relay.enabled}, {@code tre.reference-data.consumer.enabled} (default off),
 * {@code tre.security.resource-server.enabled}.
 */
@AutoConfiguration(afterName = {
        "org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration",
        "org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration",
        "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration",
        "org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration",
        "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration"})
@EnableScheduling
public class TreCommonsAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    Clock treClock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean
    BusinessClock businessClock(Clock clock) {
        return new BusinessClock(clock);
    }

    @Bean
    @ConditionalOnMissingBean
    ConstraintMessages constraintMessages() {
        return ConstraintMessages.of(Map.of());
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    static class Web {
        @Bean
        FilterRegistrationBean<CorrelationIdFilter> treCorrelationIdFilter() {
            FilterRegistrationBean<CorrelationIdFilter> reg = new FilterRegistrationBean<>(new CorrelationIdFilter());
            reg.setOrder(Ordered.HIGHEST_PRECEDENCE);
            return reg;
        }

        @Bean
        @ConditionalOnMissingBean
        ProblemDetailsAdvice problemDetailsAdvice(ConstraintMessages messages) {
            return new ProblemDetailsAdvice(messages);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnBean(JdbcTemplate.class)
    static class Jdbc {
        @Bean
        @ConditionalOnMissingBean
        AuditWriter auditWriter(JdbcTemplate jdbc, ObjectMapper mapper) {
            return new AuditWriter(jdbc, mapper);
        }

        @Bean
        @ConditionalOnMissingBean
        OutboxWriter outboxWriter(JdbcTemplate jdbc, ObjectMapper mapper, Clock clock,
                @Value("${spring.application.name}") String producer) {
            return new OutboxWriter(jdbc, mapper, clock, producer);
        }

        @Bean
        @ConditionalOnMissingBean
        IdempotencyService idempotencyService(JdbcTemplate jdbc, PlatformTransactionManager tx, ObjectMapper mapper,
                Clock clock, @Value("${tre.idempotency.retention:PT24H}") Duration retention,
                @Value("${tre.idempotency.stale-after:PT2M}") Duration staleAfter) {
            return new IdempotencyService(jdbc, tx, mapper, clock, retention, staleAfter);
        }

        @Bean
        @ConditionalOnMissingBean
        ProcessedEventGuard processedEventGuard(JdbcTemplate jdbc) {
            return new ProcessedEventGuard(jdbc);
        }

        @Bean
        @ConditionalOnMissingBean
        EventReader eventReader(ObjectMapper mapper) {
            return new EventReader(mapper);
        }

        @Bean
        @ConditionalOnMissingBean
        DocumentNumberAllocator documentNumberAllocator(JdbcTemplate jdbc) {
            return new DocumentNumberAllocator(jdbc);
        }

        @Bean
        @ConditionalOnMissingBean
        @ConditionalOnBooleanProperty(name = "tre.reference-data.enabled")
        ReferenceData referenceData(JdbcTemplate jdbc, ObjectMapper mapper) {
            return new ReferenceData(jdbc, mapper);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(KafkaTemplate.class)
    @ConditionalOnBean({JdbcTemplate.class, KafkaTemplate.class})
    static class Kafka {

        @Bean
        @ConditionalOnMissingBean
        @ConditionalOnBooleanProperty(name = "tre.outbox.relay.enabled", matchIfMissing = true)
        OutboxRelay outboxRelay(JdbcTemplate jdbc, PlatformTransactionManager tx, KafkaTemplate<String, String> kafka,
                Clock clock, @Value("${tre.outbox.relay.batch-size:100}") int batchSize,
                @Value("${tre.outbox.relay.send-timeout:PT10S}") Duration sendTimeout) {
            return new OutboxRelay(jdbc, new TransactionTemplate(tx), kafka, clock, batchSize, sendTimeout);
        }

        @Bean("outbox")
        @ConditionalOnBean(OutboxRelay.class)
        @ConditionalOnClass(name = "org.springframework.boot.health.contributor.HealthIndicator")
        OutboxHealthIndicator outboxHealthIndicator(OutboxRelay relay,
                @Value("${tre.outbox.health.max-lag-seconds:120}") long maxLag) {
            return new OutboxHealthIndicator(relay, maxLag);
        }

        /** Retry 3 times 1 s apart, then publish to {@code <topic>.DLT} (architecture 03). */
        @Bean
        @ConditionalOnMissingBean
        CommonErrorHandler treKafkaErrorHandler(KafkaTemplate<String, String> kafka) {
            DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(kafka,
                    (record, ex) -> new TopicPartition(record.topic() + ".DLT", -1));
            DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, new FixedBackOff(1000L, 3L));
            handler.addNotRetryableExceptions(IllegalArgumentException.class);
            return handler;
        }

        @Bean
        @ConditionalOnMissingBean
        @ConditionalOnBooleanProperty(name = "tre.reference-data.enabled")
        ReferenceDataConsumer referenceDataConsumer(JdbcTemplate jdbc, EventReader reader) {
            return new ReferenceDataConsumer(jdbc, reader);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "feign.RequestInterceptor")
    static class Feign {
        @Bean
        @ConditionalOnMissingBean
        TokenRelayRequestInterceptor tokenRelayRequestInterceptor() {
            return new TokenRelayRequestInterceptor();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = {"feign.FeignException", "io.github.resilience4j.circuitbreaker.CircuitBreaker"})
    static class Remote {
        @Bean
        @ConditionalOnMissingBean
        com.tre.commons.feign.RemoteCalls remoteCalls(ObjectMapper mapper) {
            return new com.tre.commons.feign.RemoteCalls(mapper);
        }
    }
}

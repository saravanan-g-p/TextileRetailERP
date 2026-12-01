package com.tre.organization.config;

import com.tre.organization.event.OrgEvents;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Reference topics are log-compacted: the latest record per key is kept forever, so a consumer that starts
 * from the earliest offset always receives the full current snapshot (architecture 03, section 2).
 */
@Configuration(proxyBeanMethods = false)
class KafkaTopicsConfig {

    @Bean
    NewTopic locationChangedTopic(OrganizationProperties props) {
        return compacted(OrgEvents.LOCATION_TOPIC, props);
    }

    @Bean
    NewTopic settingChangedTopic(OrganizationProperties props) {
        return compacted(OrgEvents.SETTING_TOPIC, props);
    }

    @Bean
    NewTopic periodStatusChangedTopic(OrganizationProperties props) {
        return compacted(OrgEvents.PERIOD_TOPIC, props);
    }

    private static NewTopic compacted(String name, OrganizationProperties props) {
        return TopicBuilder.name(name)
                .partitions(props.topicPartitions())
                .replicas(props.topicReplicas())
                .compact()
                .config("min.compaction.lag.ms", "3600000")
                .build();
    }
}

package io.pragmatic.ddd.example.order.infrastructure.config;

import io.pragmatic.ddd.event.internal.defaults.ConfigurableTopicResolver;
import io.pragmatic.ddd.event.spi.ITopicResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * order-example 内领域事件到 topic 的路由配置。
 *
 * <p>该路由与传输层（RocketMQ / Kafka）无关，故抽为常驻配置，
 * 作为 {@code pragmatic-ddd-spring-boot} 事件总线自动装配（{@code DddRocketMqAutoConfiguration} /
 * {@code DddKafkaAutoConfiguration}）的共同前置 {@code ITopicResolver} Bean。</p>
 */
@Configuration
public class OrderEventTopicConfig {

    /**
     * 订单域事件汇聚的默认 topic。
     */
    private static final String DEFAULT_TOPIC = "order_business_event";

    /**
     * 订单域事件的主题路由：未单独声明的事件统一投递到默认 topic。
     *
     * @return 主题解析器
     */
    @Bean
    public ITopicResolver orderTopicResolver() {
        return ConfigurableTopicResolver.builder()
                .eventTopic("OrderDataSyncEvent", "order_sync_data_event")
                .subscriberTopic("OrderDataSyncEvent", "reconcile", "order_reconcile_event")
                .globalDefaultTopic(DEFAULT_TOPIC)
                .build();
    }
}

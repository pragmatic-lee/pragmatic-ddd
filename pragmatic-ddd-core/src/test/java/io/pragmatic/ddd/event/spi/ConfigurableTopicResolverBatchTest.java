package io.pragmatic.ddd.event.spi;

import io.pragmatic.ddd.event.BaseDomainEvent;
import io.pragmatic.ddd.event.IDomainEvent;
import io.pragmatic.ddd.event.internal.defaults.ConfigurableTopicResolver;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 验证批量分组注册的解析优先级、冲突检测与参数校验。
 *
 * @author wizard-lee
 */
class ConfigurableTopicResolverBatchTest {

    @Test
    void batchRegistration_routesAllEventsToSameTopic() {
        ConfigurableTopicResolver resolver = ConfigurableTopicResolver.builder()
                .eventTopics("order_lifecycle", PaidEvent.class, ShippedEvent.class, CancelledEvent.class)
                .globalDefaultTopic("default-topic")
                .build();

        assertThat(resolver.resolveForType(PaidEvent.class)).isEqualTo("order_lifecycle");
        assertThat(resolver.resolveForType(ShippedEvent.class)).isEqualTo("order_lifecycle");
        assertThat(resolver.resolveForType(CancelledEvent.class)).isEqualTo("order_lifecycle");
        assertThat(resolver.resolveForEvent(new ShippedEvent(), "es")).isEqualTo("order_lifecycle");
    }

    @Test
    void exactTopic_overridesBatchTopic() {
        ConfigurableTopicResolver resolver = ConfigurableTopicResolver.builder()
                .eventTopics("order_lifecycle", PaidEvent.class, ShippedEvent.class)
                .eventTopic(ShippedEvent.class, "order_shipping")
                .globalDefaultTopic("default-topic")
                .build();

        assertThat(resolver.resolveForType(PaidEvent.class)).isEqualTo("order_lifecycle");
        assertThat(resolver.resolveForType(ShippedEvent.class)).isEqualTo("order_shipping");
    }

    @Test
    void subscriberLevel_winsOverExactAndBatch() {
        ConfigurableTopicResolver resolver = ConfigurableTopicResolver.builder()
                .eventTopics("order_lifecycle", PaidEvent.class)
                .eventTopic(PaidEvent.class, "order_paid")
                .subscriberTopic("PaidEvent", "reconcile", "order_paid_delay")
                .build();

        assertThat(resolver.resolveForEvent(new PaidEvent(), "reconcile")).isEqualTo("order_paid_delay");
        assertThat(resolver.resolveForEvent(new PaidEvent(), "es")).isEqualTo("order_paid");
    }

    @Test
    void sameEventInTwoGroupsWithDifferentTopic_throws() {
        ConfigurableTopicResolver.Builder builder = ConfigurableTopicResolver.builder()
                .eventTopics("topic-a", PaidEvent.class);

        assertThatThrownBy(() -> builder.eventTopics("topic-b", PaidEvent.class))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PaidEvent")
                .hasMessageContaining("topic-a")
                .hasMessageContaining("topic-b");
    }

    @Test
    void sameEventInTwoGroupsWithSameTopic_isIdempotent() {
        ConfigurableTopicResolver.Builder builder = ConfigurableTopicResolver.builder()
                .eventTopics("order_lifecycle", PaidEvent.class)
                .eventTopics("order_lifecycle", PaidEvent.class);

        assertThat(builder.build().resolveForType(PaidEvent.class)).isEqualTo("order_lifecycle");
    }

    @Test
    void blankTopic_throws() {
        assertThatThrownBy(() -> ConfigurableTopicResolver.builder().eventTopics(" ", PaidEvent.class))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("topic");
        assertThatThrownBy(() -> ConfigurableTopicResolver.builder().eventTopic(PaidEvent.class, ""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("topic");
    }

    @Test
    void emptyEventTypes_throws() {
        Class<? extends IDomainEvent>[] nullTypes = null;

        assertThatThrownBy(() -> ConfigurableTopicResolver.builder().eventTopics("order_lifecycle"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("至少需要一个事件类型");
        assertThatThrownBy(() -> ConfigurableTopicResolver.builder().eventTopics("order_lifecycle", nullTypes))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("至少需要一个事件类型");
    }

    @Test
    void nullEventType_throws() {
        assertThatThrownBy(() -> ConfigurableTopicResolver.builder()
                .eventTopics("order_lifecycle", PaidEvent.class, (Class<? extends IDomainEvent>) null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("不能为 null");
    }

    @Test
    void getAllTopics_containsGroupTopics() {
        ConfigurableTopicResolver resolver = ConfigurableTopicResolver.builder()
                .eventTopics("order_lifecycle", PaidEvent.class, ShippedEvent.class)
                .eventTopic(CancelledEvent.class, "order_cancelled")
                .subscriberTopic("PaidEvent", "sms", "order_paid_sms")
                .globalDefaultTopic("default-topic")
                .build();

        assertThat(resolver.getAllTopics())
                .containsExactlyInAnyOrder("default-topic", "order_lifecycle", "order_cancelled", "order_paid_sms");
    }

    @Test
    void isExplicitlyConfigured_coversExactAndGroupOnly() {
        ConfigurableTopicResolver resolver = ConfigurableTopicResolver.builder()
                .eventTopics("order_lifecycle", PaidEvent.class)
                .eventTopic(CancelledEvent.class, "order_cancelled")
                .subscriberTopic("ShippedEvent", "sms", "order_shipped_sms")
                .globalDefaultTopic("default-topic")
                .build();

        assertThat(resolver.isExplicitlyConfigured(PaidEvent.class)).isTrue();
        assertThat(resolver.isExplicitlyConfigured(CancelledEvent.class)).isTrue();
        assertThat(resolver.isExplicitlyConfigured(ShippedEvent.class)).isFalse();
        assertThat(resolver.isExplicitlyConfigured(UnconfiguredEvent.class)).isFalse();
    }

    @Test
    void unconfiguredEvent_fallsBackToGlobalDefault() {
        ConfigurableTopicResolver resolver = ConfigurableTopicResolver.builder()
                .eventTopics("order_lifecycle", PaidEvent.class)
                .globalDefaultTopic("default-topic")
                .build();

        assertThat(resolver.resolveForType(UnconfiguredEvent.class)).isEqualTo("default-topic");
        assertThat(resolver.resolveForEvent(new UnconfiguredEvent(), "es")).isEqualTo("default-topic");
    }

    @Test
    void noGlobalDefault_unconfiguredEventResolvesToNull() {
        ConfigurableTopicResolver resolver = ConfigurableTopicResolver.builder()
                .eventTopics("order_lifecycle", PaidEvent.class)
                .build();

        assertThat(resolver.resolveForType(PaidEvent.class)).isEqualTo("order_lifecycle");
        assertThat(resolver.resolveForType(UnconfiguredEvent.class)).isNull();
    }

    /** 批量分组测试事件。 */
    public static class PaidEvent extends BaseDomainEvent {
        public PaidEvent() {
            super("agg-1");
        }
    }

    /** 批量分组测试事件。 */
    public static class ShippedEvent extends BaseDomainEvent {
        public ShippedEvent() {
            super("agg-1");
        }
    }

    /** 批量分组测试事件。 */
    public static class CancelledEvent extends BaseDomainEvent {
        public CancelledEvent() {
            super("agg-1");
        }
    }

    /** 未配置任何 topic 的测试事件。 */
    public static class UnconfiguredEvent extends BaseDomainEvent {
        public UnconfiguredEvent() {
            super("agg-1");
        }
    }
}

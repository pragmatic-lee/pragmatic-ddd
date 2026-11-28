package io.pragmatic.ddd.event.internal.defaults;

import io.pragmatic.ddd.config.IConfigurationSource;
import io.pragmatic.ddd.event.IDomainEvent;
import io.pragmatic.ddd.event.spi.ITopicResolver;
import org.apache.commons.lang3.StringUtils;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 可配置 Topic 解析器。
 * 按优先级从高到低匹配：订阅者级别 → 事件级别 → 批量分组级别 → 全局默认。
 * 批量分组供“同 topic 的一组事件”一次性登记，具体事件的精确配置可覆盖分组配置。
 *
 * @author wizard-lee
 */
public class ConfigurableTopicResolver implements ITopicResolver {

    private static final String PREFIX = "event.topic.";
    private static final String DEFAULT_KEY = PREFIX + "default";
    private static final String EVENT_KEY = PREFIX + "event.";
    private static final String SUBSCRIBER_KEY = PREFIX + "subscriber.";

    private final String globalDefaultTopic;
    private final Map<String, String> eventTypeTopics;
    private final Map<String, String> groupTopics;
    private final Map<String, String> subscriberTopics;

    private ConfigurableTopicResolver(String globalDefaultTopic,
                                      Map<String, String> eventTypeTopics,
                                      Map<String, String> groupTopics,
                                      Map<String, String> subscriberTopics) {
        this.globalDefaultTopic = globalDefaultTopic;
        this.eventTypeTopics = eventTypeTopics;
        this.groupTopics = groupTopics;
        this.subscriberTopics = subscriberTopics;
    }

    /**
     * 从配置源按 {@code event.topic} 前缀批量加载 Topic 映射（兼容并收敛既有配置）。
     * 键约定：
     * <ul>
     *   <li>{@code event.topic.default} → 全局默认</li>
     *   <li>{@code event.topic.event.{ClassName}} → 事件级</li>
     *   <li>{@code event.topic.subscriber.{ClassName}#{subscriber}} → 订阅者级</li>
     * </ul>
     * 批量分组不由属性配置提供，需通过 {@link Builder#eventTopics(String, Class[])} 登记。
     *
     * @param source 配置源
     * @return 构建后的解析器
     */
    public static ConfigurableTopicResolver fromSource(IConfigurationSource source) {
        String globalDefault = source.getString(DEFAULT_KEY, null);
        Map<String, String> eventTypeTopics = new HashMap<>();
        Map<String, String> subscriberTopics = new HashMap<>();
        for (String key : source.keys()) {
            if (key.startsWith(EVENT_KEY)) {
                eventTypeTopics.put(key.substring(EVENT_KEY.length()), source.getString(key, ""));
            } else if (key.startsWith(SUBSCRIBER_KEY)) {
                subscriberTopics.put(key.substring(SUBSCRIBER_KEY.length()), source.getString(key, ""));
            }
        }
        return new ConfigurableTopicResolver(globalDefault, eventTypeTopics, Map.of(), subscriberTopics);
    }

    @Override
    public Set<String> getAllTopics() {
        Set<String> topics = new HashSet<>();
        if (globalDefaultTopic != null) {
            topics.add(globalDefaultTopic);
        }
        topics.addAll(eventTypeTopics.values());
        topics.addAll(groupTopics.values());
        topics.addAll(subscriberTopics.values());
        return topics;
    }

    @Override
    public <T extends IDomainEvent> String resolveForType(Class<T> eventType) {
        String className = eventType.getSimpleName();
        return Optional.ofNullable(this.eventTypeTopics.get(className))
                .or(() -> Optional.ofNullable(this.groupTopics.get(className)))
                .orElse(this.globalDefaultTopic);
    }

    @Override
    public <T extends IDomainEvent> String resolveForEvent(T event, String subscriber) {
        String className = event.getClass().getSimpleName();
        String subscriberKey = className + "#" + subscriber;
        return Optional.ofNullable(this.subscriberTopics.get(subscriberKey))
                .or(() -> Optional.ofNullable(this.eventTypeTopics.get(className)))
                .or(() -> Optional.ofNullable(this.groupTopics.get(className)))
                .orElse(this.globalDefaultTopic);
    }

    /**
     * 判断事件是否被显式配置过 topic（精确配置或批量分组命中，订阅者级不参与判定）。
     *
     * @param eventType 事件类型
     * @return 存在显式配置时为 true
     */
    public boolean isExplicitlyConfigured(Class<? extends IDomainEvent> eventType) {
        String className = eventType.getSimpleName();
        return this.eventTypeTopics.containsKey(className) || this.groupTopics.containsKey(className);
    }

    // ---- Builder ----

    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {
        private String globalDefaultTopic;
        private final Map<String, String> eventTypeTopics = new HashMap<>();
        private final Map<String, String> groupTopics = new HashMap<>();
        private final Map<String, String> subscriberTopics = new HashMap<>();

        public Builder globalDefaultTopic(String topic) {
            this.globalDefaultTopic = topic;
            return this;
        }

        /**
         * 单事件注册：以类型而非类名字面量登记 topic，精确配置优先于批量分组配置。
         *
         * @param eventType 事件类型
         * @param topic     目标 topic
         * @return 构建器
         */
        public Builder eventTopic(Class<? extends IDomainEvent> eventType, String topic) {
            if (eventType == null) {
                throw new IllegalArgumentException("事件类型不能为空");
            }
            if (StringUtils.isBlank(topic)) {
                throw new IllegalArgumentException("topic 不能为空，事件类型：" + eventType.getName());
            }
            this.eventTypeTopics.put(eventType.getSimpleName(), topic);
            return this;
        }

        /**
         * 批量注册：把一组事件类型统一路由到同一个 topic。
         * 同一事件不允许登记到两个不同 topic 的分组，违者构建时直接失败。
         *
         * @param topic      目标 topic
         * @param eventTypes 共享该 topic 的事件类型
         * @return 构建器
         */
        @SafeVarargs
        public final Builder eventTopics(String topic, Class<? extends IDomainEvent>... eventTypes) {
            if (StringUtils.isBlank(topic)) {
                throw new IllegalArgumentException("topic 不能为空");
            }
            if (eventTypes == null || eventTypes.length == 0) {
                throw new IllegalArgumentException("批量注册至少需要一个事件类型，topic：" + topic);
            }
            for (Class<? extends IDomainEvent> eventType : eventTypes) {
                if (eventType == null) {
                    throw new IllegalArgumentException("批量注册的事件类型不能为 null，topic：" + topic);
                }
                this.putGroupTopic(eventType.getSimpleName(), topic);
            }
            return this;
        }

        /**
         * @param className 事件类名，如 "OrderPaidEvent"
         * @param topic     topic 名称
         */
        public Builder eventTopic(String className, String topic) {
            this.eventTypeTopics.put(className, topic);
            return this;
        }

        /**
         * @param className  事件类名
         * @param subscriber 订阅者名称
         * @param topic      topic 名称
         */
        public Builder subscriberTopic(String className, String subscriber, String topic) {
            this.subscriberTopics.put(className + "#" + subscriber, topic);
            return this;
        }

        private void putGroupTopic(String eventName, String topic) {
            String existing = this.groupTopics.putIfAbsent(eventName, topic);
            if (existing != null && !existing.equals(topic)) {
                throw new IllegalStateException(
                        "事件 " + eventName + " 已登记到 topic " + existing + "，不能再登记到 " + topic);
            }
        }

        public ConfigurableTopicResolver build() {
            return new ConfigurableTopicResolver(
                    globalDefaultTopic,
                    Map.copyOf(eventTypeTopics),
                    Map.copyOf(groupTopics),
                    Map.copyOf(subscriberTopics));
        }
    }
}

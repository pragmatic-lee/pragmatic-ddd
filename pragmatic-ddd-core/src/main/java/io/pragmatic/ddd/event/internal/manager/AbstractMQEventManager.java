package io.pragmatic.ddd.event.internal.manager;

import io.pragmatic.ddd.event.IDomainEvent;
import io.pragmatic.ddd.event.internal.defaults.ConfigurableTopicResolver;
import io.pragmatic.ddd.event.internal.model.DeliveryPolicy;
import io.pragmatic.ddd.event.internal.model.SubscribeData;
import io.pragmatic.ddd.event.internal.model.SubscriberInfo;
import io.pragmatic.ddd.event.internal.subscriber.AbstractEventSubscriber;
import io.pragmatic.ddd.event.spi.ExecuteStatus;
import io.pragmatic.ddd.event.spi.IEventSerializer;
import io.pragmatic.ddd.event.spi.ISubscriberOrderManager;
import io.pragmatic.ddd.event.spi.ITopicResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/**
 * 基于 MQ 的事件管理器抽象基类，扩展发布到消息中间件的能力。
 *
 * @author wizard-lee
 */
public abstract class AbstractMQEventManager extends AbstractEventManager {

    private static final Logger log = LoggerFactory.getLogger(AbstractMQEventManager.class);

    private final IEventSerializer serializer;
    private final ITopicResolver topicResolver;
    private final Set<String> initializedTopics = new HashSet<>();
    private final AtomicBoolean routingDiagnosed = new AtomicBoolean(false);

    protected AbstractMQEventManager(
                                     ISubscriberOrderManager orderManager,
                                     IEventSerializer serializer,
                                     ITopicResolver topicResolver) {
        super(orderManager);
        this.serializer = serializer;
        this.topicResolver = topicResolver;
    }

    // ══════════════════════════════════════════════
    // 子类需实现的抽象方法
    // ══════════════════════════════════════════════

    /**
     * 初始化一批 Topic 的 MQ 通道（Producer/Consumer）。
     * 框架保证同一 topic 不会重复传入此方法。
     * <p>
     * 实现方可在同一个消费通道内订阅本批全部 topic；禁止在同一消费组下创建多个
     * 订阅集合不一致的 Consumer，否则会破坏订阅关系一致性，导致部分队列无人消费。
     */
    protected abstract void initializeTopics(Set<String> topics);

    /**
     * 发送一条 MQ 消息。
     * 子类将 SubscribeData 包装为 MQ 特定消息并发送。
     *
     * @param data  订阅数据（含序列化事件体、订阅者名、投递策略）
     * @param event 原始事件（子类可获取 entityId 等）
     * @param topic 目标 topic
     */
    protected abstract <T extends IDomainEvent> void sendMessage(
            SubscribeData data, T event, String topic);

    // ══════════════════════════════════════════════
    // 三个 publish 重载的默认实现
    // ══════════════════════════════════════════════

    /**
     * 全量发布：遍历所有根订阅者，逐条发送消息。
     */
    @Override
    public <T extends IDomainEvent> void publish(T obj) {
        List<SubscribeData> list = this.buildSubscribeDataList(obj);
        for (SubscribeData s : list) {
            String topic = this.getTopicName(obj, s.getName());
            sendMessage(s, obj, topic);
        }
    }

    @Override
    public <T extends IDomainEvent> void publish(T obj, String subscriber) {
        publish(obj, subscriber, false);
    }

    /**
     * 发布给指定订阅者。
     */
    @Override
    public <T extends IDomainEvent> void publish(T obj, String subscriber, boolean onlyThis) {
        SubscribeData data = this.buildSubscribeData(obj, subscriber, onlyThis);
        if (data == null) {
            return;
        }
        String topic = this.getTopicName(obj, subscriber);
        sendMessage(data, obj, topic);
    }

    // ══════════════════════════════════════════════
    // 生命周期：通道初始化
    // ══════════════════════════════════════════════

    /**
     * 批量初始化所有 Topic 通道。
     * 基于 ITopicResolver.getAllTopics() 获取全量 topic 列表。
     * 应用启动时调用，取代逐个 registerDomainEvent 的模式。
     * 该方法为框架内部初始化步骤，由子类 start() 自包含调用，不应由使用方手动调用。
     */
    protected void initTopics() {
        this.diagnoseRouting();
        Set<String> allTopics = topicResolver.getAllTopics();
        Set<String> newTopics = new HashSet<>(allTopics);
        newTopics.removeAll(this.initializedTopics);
        if (newTopics.isEmpty()) {
            return;
        }
        initializeTopics(newTopics);
        this.initializedTopics.addAll(newTopics);
    }

    /**
     * 启动期路由诊断：打印事件到 topic 的路由概览，并对未显式配置、无可用 topic 的事件告警。
     * 仅对 {@code ConfigurableTopicResolver} 生效，自定义解析器直接跳过；整个生命周期只执行一次。
     */
    protected void diagnoseRouting() {
        if (!this.routingDiagnosed.compareAndSet(false, true)) {
            return;
        }
        if (!(this.topicResolver instanceof ConfigurableTopicResolver configurable)) {
            return;
        }
        Map<String, List<String>> topicToEvents = new TreeMap<>();
        List<String> unconfiguredEvents = new ArrayList<>();
        List<String> noTopicEvents = new ArrayList<>();
        for (Map.Entry<String, Map<String, SubscriberInfo>> entry : this.subscribers.entrySet()) {
            Class<? extends IDomainEvent> eventType = entry.getValue().values().iterator().next()
                    .subscriber().subscribedToEventType();
            String topic = configurable.resolveForType(eventType);
            if (topic == null) {
                noTopicEvents.add(entry.getKey());
                continue;
            }
            topicToEvents.computeIfAbsent(topic, key -> new ArrayList<>()).add(entry.getKey());
            if (!configurable.isExplicitlyConfigured(eventType)) {
                unconfiguredEvents.add(entry.getKey());
            }
        }
        if (!topicToEvents.isEmpty()) {
            topicToEvents.replaceAll((topic, events) -> events.stream().sorted().toList());
            log.info("事件 topic 路由概览: {}", topicToEvents);
        }
        if (!unconfiguredEvents.isEmpty()) {
            List<String> sorted = unconfiguredEvents.stream().sorted().toList();
            log.warn("以下已注册事件未显式配置 topic，将落到全局默认: {}", sorted);
        }
        if (!noTopicEvents.isEmpty()) {
            List<String> sorted = noTopicEvents.stream().sorted().toList();
            log.warn("以下已注册事件无可用 topic（未配置且无全局默认），发布将失败: {}", sorted);
        }
    }


    // ══════════════════════════════════════════════
    // 序列化 helper
    // ══════════════════════════════════════════════

    /**
     * 将 SubscribeData 序列化为 byte[]。
     * 子类在 sendMessage 中调用此方法，无需自行处理 JSON 序列化。
     */
    protected byte[] serializeSubscribeData(SubscribeData data) {
        return serializer.serialize(data).getBytes(StandardCharsets.UTF_8);
    }

    // ══════════════════════════════════════════════
    // Topic 解析
    // ══════════════════════════════════════════════

    /**
     * 获取事件类型对应的 topic。
     * 委托给 ITopicResolver.resolveForType()。
     */
    protected <T extends IDomainEvent> String getTopicName(Class<T> eventType) {
        return topicResolver.resolveForType(eventType);
    }

    /**
     * 获取事件实例在指定订阅者下的 topic。
     * 委托给 ITopicResolver.resolveForEvent()。
     */
    protected <T extends IDomainEvent> String getTopicName(T event, String subscriber) {
        return topicResolver.resolveForEvent(event, subscriber);
    }

    // ══════════════════════════════════════════════
    // 订阅数据构建
    // ══════════════════════════════════════════════

    /** 为某事件的所有根订阅者构建投递数据列表（执行条件判定为跳过时过滤）。 */
    protected <T extends IDomainEvent> List<SubscribeData> buildSubscribeDataList(T obj) {
        String eventName = obj.getClass().getSimpleName();
        Map<String, SubscriberInfo> subscriberMap = this.filterSubscriberInfoMap(eventName);
        return subscriberMap.entrySet().stream().map(entry -> {
            String alias = entry.getKey();
            SubscriberInfo info = entry.getValue();
            // 第一重：订阅者级开关（外部动态配置决定是否启用该订阅者）
            if (this.switchCheck(alias, info.condition()) == ExecuteStatus.SKIP) {
                return null;
            }
            // 第二重：事件级条件（基于事件内容决定是否执行）
            if (this.executeCheck(obj, info.condition()) == ExecuteStatus.SKIP) {
                return null;
            }
            return this.createSubscribeData(obj, alias, eventName, false, info.deliveryPolicy());
        }).filter(Objects::nonNull).collect(Collectors.toList());
    }

    /** 为指定订阅者构建单条投递数据；订阅者不存在时返回 null。 */
    protected <T extends IDomainEvent> SubscribeData buildSubscribeData(final T obj,
                                                                        String subscriber,
                                                                        Boolean onlyThis) {
        String eventName =obj.getClass().getSimpleName();
        SubscriberInfo subscriberInfo = this.findSubscriberInfo(obj, subscriber, eventName);
        if (subscriberInfo == null) {
            return null;
        }
        return this.createSubscribeData(obj, subscriber, eventName, onlyThis, subscriberInfo.deliveryPolicy());
    }

    // ══════════════════════════════════════════════
    // 投递数据创建
    // ══════════════════════════════════════════════

    private <T extends IDomainEvent> SubscribeData createSubscribeData(final T obj,
                                                                       String subscriber,
                                                                       String eventName,
                                                                       Boolean onlyThis,
                                                                       DeliveryPolicy policy) {
        String jsonData = serializer.serialize(obj);
        return new SubscribeData(subscriber, jsonData, eventName, onlyThis, policy);
    }

    // ══════════════════════════════════════════════
    // 消费处理
    // ══════════════════════════════════════════════

    /**
     * 处理接收到的消息。
     * realEventName 由 createSubscribeData 始终写入，不再需要 mqTopic 回退。
     */
    @SuppressWarnings("unchecked")
    protected void handleEvent(String data, String mqTopic) {
        SubscribeData subscribeData = serializer.deserialize(data, SubscribeData.class);
        String event = subscribeData.getRealEventName();
        Map<String, SubscriberInfo> subscriberList = this.subscribers.get(event);
        if (subscriberList == null) {
            log.warn("消费消息未找到事件类型订阅者 event={} topic={}，消息将被忽略", event, mqTopic);
            return;
        }
        AbstractEventSubscriber<?> subscriber =
                (AbstractEventSubscriber<?>) subscriberList.get(subscribeData.getName()).subscriber();
        if (subscriber != null) {
            // 用「管理器」serializer 一次性反序列化，类型来自订阅者声明
            Class<? extends IDomainEvent> eventType = subscriber.subscribedToEventType();
            IDomainEvent iDomainEvent = serializer.deserialize(subscribeData.getEventData(), eventType);
            // subscriber 注册时已绑定具体领域事件类型，此处做受控的未检查转换
            ((AbstractEventSubscriber<IDomainEvent>) subscriber).handleEvent(iDomainEvent);

            if (this.orderManager != null && !subscribeData.getOnlyThis()) {
                List<String> nextSubscribers = this.orderManager.findNextSubscribers(event, subscribeData.getName());
                // 复用已反序列化的 iDomainEvent，消除原 parseEvent 的二次反序列化
                nextSubscribers.forEach(s -> this.publish(iDomainEvent, s, subscribeData.getOnlyThis()));
            }
        }
    }
}

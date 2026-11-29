package io.pragmatic.ddd.event.internal.manager;

import io.pragmatic.ddd.event.IDomainEvent;
import io.pragmatic.ddd.event.internal.defaults.ConfigurableTopicResolver;
import io.pragmatic.ddd.event.internal.defaults.SubscriberFactory;
import io.pragmatic.ddd.event.internal.model.DeliveryPolicy;
import io.pragmatic.ddd.event.internal.model.SubscribeData;
import io.pragmatic.ddd.event.internal.model.SubscriberInfo;
import io.pragmatic.ddd.event.internal.subscriber.AbstractEventSubscriber;
import io.pragmatic.ddd.event.spi.ExecuteStatus;
import io.pragmatic.ddd.event.spi.IEventSerializer;
import io.pragmatic.ddd.event.spi.IExecuteCondition;
import io.pragmatic.ddd.event.spi.ISubscriber;
import io.pragmatic.ddd.event.spi.ISubscriberOrderManager;
import io.pragmatic.ddd.event.spi.ITopicResolver;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/**
 * 基于 MQ 的事件管理器抽象基类，扩展发布到消息中间件的能力。
 *
 * @author wizard-lee
 */
public abstract class AbstractMQEventManager extends AbstractEventManager {

    /** 单根分发节点别名（框架保留别名，业务不得注册）。 */
    protected static final String DISPATCH_ALIAS = "__dispatch__";

    private static final Logger log = LoggerFactory.getLogger(AbstractMQEventManager.class);

    private final IEventSerializer serializer;
    private final ITopicResolver topicResolver;
    private final Set<String> initializedTopics = new HashSet<>();
    private final AtomicBoolean routingDiagnosed = new AtomicBoolean(false);
    /** 已注册扇出根的事件名（注册期写入、运行期只读）。 */
    private final Set<String> fanoutRoots = ConcurrentHashMap.newKeySet();

    protected AbstractMQEventManager(
                                     ISubscriberOrderManager orderManager,
                                     IEventSerializer serializer,
                                     ITopicResolver topicResolver) {
        super(orderManager);
        this.serializer = serializer;
        this.topicResolver = topicResolver;
    }

    // ══════════════════════════════════════════════
    // 单根分发：注册期（节点 / 改写 / 校验）
    // ══════════════════════════════════════════════

    /**
     * 为指定事件注册单根分发节点：建空处理器节点，并把无真依赖的订阅者改挂到它下面。
     *
     * @param <T>       领域事件类型
     * @param eventType 需要恒定写路径的事件类型
     */
    @Override
    public <T extends IDomainEvent> void registerFanoutRoot(Class<T> eventType) {
        String eventName = eventType.getSimpleName();
        if (this.fanoutRoots.contains(eventName)) {
            return;
        }
        if (this.subscribers.containsKey(eventName)) {
            throw new IllegalStateException(
                    "registerFanoutRoot 必须在该事件的第一个订阅者之前调用: " + eventName);
        }
        // 必须走 super：绕开本类 doRegister 的保留别名校验，否则框架自己的节点会被拦下
        super.doRegister(DISPATCH_ALIAS,
                SubscriberFactory.build(eventType, event -> {
                }),
                null,
                ISubscriberOrderManager.ROOT_ALIAS,
                DeliveryPolicy.IMMEDIATE);
        this.fanoutRoots.add(eventName);
    }

    /**
     * 单根模式下把无真依赖的前置关系改写到分发节点；分发节点自身仍挂虚拟根。
     */
    @Override
    protected String resolveDependAlias(String eventName,
                                        String subscriberAlias,
                                        String dependAlias) {
        if (DISPATCH_ALIAS.equals(subscriberAlias)) {
            return ISubscriberOrderManager.ROOT_ALIAS;
        }
        if (!this.fanoutRoots.contains(eventName)) {
            return super.resolveDependAlias(eventName, subscriberAlias, dependAlias);
        }
        if (StringUtils.isBlank(dependAlias)
                || ISubscriberOrderManager.ROOT_ALIAS.equals(dependAlias)) {
            return DISPATCH_ALIAS;
        }
        return dependAlias;
    }

    /**
     * 注册前校验：保留别名与分发节点前置依赖。
     */
    @SuppressWarnings("rawtypes")
    @Override
    protected void doRegister(String subscriberCode,
                              ISubscriber subscriber,
                              IExecuteCondition condition,
                              String dependSubscriber,
                              DeliveryPolicy policy) {
        if (DISPATCH_ALIAS.equals(subscriberCode)) {
            throw new IllegalArgumentException("'" + DISPATCH_ALIAS + "' 是框架保留别名，业务不得注册");
        }
        String eventName = subscriber.subscribedToEventType().getSimpleName();
        if (DISPATCH_ALIAS.equals(dependSubscriber) && !this.fanoutRoots.contains(eventName)) {
            throw new IllegalStateException(
                    "依赖 " + DISPATCH_ALIAS + " 前必须先调用 registerFanoutRoot: " + eventName);
        }
        super.doRegister(subscriberCode, subscriber, condition, dependSubscriber, policy);
    }

    @Override
    protected boolean isInternalSubscriber(String alias) {
        return DISPATCH_ALIAS.equals(alias);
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
        this.validateFanoutRoots();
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
     * 启动期断言：注册了扇出根的事件，根订阅者必须恰为分发节点，且分发 topic 可解析。
     */
    private void validateFanoutRoots() {
        if (this.orderManager == null || this.fanoutRoots.isEmpty()) {
            return;
        }
        for (String eventName : this.fanoutRoots) {
            List<String> roots = this.orderManager.findRootSubscribers(eventName);
            if (roots.size() != 1 || !DISPATCH_ALIAS.equals(roots.get(0))) {
                throw new IllegalStateException(
                        "单根分发拓扑被破坏，事件 " + eventName + " 的根订阅者为: " + roots);
            }
            Map<String, SubscriberInfo> subscriberMap = this.subscribers.get(eventName);
            if (subscriberMap == null || subscriberMap.isEmpty()) {
                continue;
            }
            Class<? extends IDomainEvent> eventType = subscriberMap.values().iterator().next()
                    .subscriber().subscribedToEventType();
            if (this.topicResolver.resolveForType(eventType) == null) {
                throw new IllegalStateException(
                        "事件 " + eventName + " 已注册扇出根，但分发 topic 无法解析（请补事件级或全局默认 topic）");
            }
        }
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
            topicToEvents.computeIfAbsent(topic, key -> new ArrayList<>()).add(this.decorateEventName(entry.getKey()));
            if (!configurable.isExplicitlyConfigured(eventType)) {
                unconfiguredEvents.add(entry.getKey());
            }
        }
        if (!topicToEvents.isEmpty()) {
            topicToEvents.replaceAll((topic, events) -> events.stream().sorted().toList());
            log.info("事件 topic 路由概览: {}", topicToEvents);
        }
        if (!this.fanoutRoots.isEmpty()) {
            log.info("单根分发拓扑: {}", this.fanoutTopology());
            this.warnEmptyFanoutRoots();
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

    /**
     * 聚合概览行里的单根模式标记。
     */
    private String decorateEventName(String eventName) {
        if (this.fanoutRoots.contains(eventName)) {
            return eventName + " [SINGLE_ROOT]";
        }
        return eventName;
    }

    /**
     * 单根分发拓扑：事件 -> 分发节点 -> 业务后继。
     */
    private Map<String, String> fanoutTopology() {
        Map<String, String> topology = new TreeMap<>();
        for (String eventName : this.fanoutRoots) {
            List<String> successors = Optional.ofNullable(this.orderManager)
                    .map(manager -> manager.findNextSubscribers(eventName, DISPATCH_ALIAS))
                    .orElseGet(List::of);
            topology.put(eventName, DISPATCH_ALIAS + " -> " + successors);
        }
        return topology;
    }

    /**
     * 扇出根事件无业务后继时告警：每次 publish 会白发一条分发消息。
     */
    private void warnEmptyFanoutRoots() {
        if (this.orderManager == null) {
            return;
        }
        this.fanoutRoots.stream()
                .filter(eventName -> this.orderManager.findNextSubscribers(eventName, DISPATCH_ALIAS).isEmpty())
                .sorted()
                .forEach(eventName -> log.warn("事件已注册扇出根但无业务订阅者，将产生空扇出: {}", eventName));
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
        SubscriberInfo info = subscriberList.get(subscribeData.getName());
        if (info == null) {
            this.handleUnresolvedAlias(subscribeData, subscriberList, mqTopic);
            return;
        }
        AbstractEventSubscriber<?> subscriber = (AbstractEventSubscriber<?>) info.subscriber();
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

    /**
     * 别名在本实例解析不到订阅者：分发消息做兼容扇出，其余记 ERROR 后丢弃。
     *
     * @param subscribeData  消息载体
     * @param subscriberList 该事件已注册的订阅者
     * @param mqTopic        消息所在 topic（仅日志用）
     */
    private void handleUnresolvedAlias(SubscribeData subscribeData,
                                       Map<String, SubscriberInfo> subscriberList,
                                       String mqTopic) {
        String event = subscribeData.getRealEventName();
        if (!DISPATCH_ALIAS.equals(subscribeData.getName())) {
            log.error("消费消息未找到订阅者，消息被丢弃 event={} subscriber={} topic={}",
                    event, subscribeData.getName(), mqTopic);
            return;
        }
        List<String> roots = Optional.ofNullable(this.orderManager)
                .map(manager -> manager.findRootSubscribers(event))
                .orElseGet(() -> List.copyOf(subscriberList.keySet()));
        if (roots.isEmpty()) {
            log.error("分发消息无法扇出：本实例既无分发节点也无根订阅者 event={} topic={}", event, mqTopic);
            return;
        }
        Class<? extends IDomainEvent> eventType =
                subscriberList.values().iterator().next().subscriber().subscribedToEventType();
        IDomainEvent iDomainEvent = serializer.deserialize(subscribeData.getEventData(), eventType);
        roots.forEach(alias -> this.publish(iDomainEvent, alias, false));
    }
}

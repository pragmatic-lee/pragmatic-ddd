package io.pragmatic.ddd.rocketmq.remoting;

import io.pragmatic.ddd.rocketmq.Fastjson2EventSerializer;
import io.pragmatic.ddd.rocketmq.RocketMqProperties;

import io.pragmatic.ddd.event.IDomainEvent;
import io.pragmatic.ddd.event.PublishEventException;
import io.pragmatic.ddd.event.RegisterDomainEventException;
import io.pragmatic.ddd.event.internal.defaults.NoOpEventMetrics;
import io.pragmatic.ddd.event.internal.defaults.SubscriberOrderManager;
import io.pragmatic.ddd.event.internal.manager.AbstractMQEventManager;
import io.pragmatic.ddd.event.internal.model.DeliveryPolicy;
import io.pragmatic.ddd.event.internal.model.SubscribeData;
import io.pragmatic.ddd.event.spi.IEventMetrics;
import io.pragmatic.ddd.event.spi.IEventSerializer;
import io.pragmatic.ddd.event.spi.ISubscriberOrderManager;
import io.pragmatic.ddd.event.spi.ITopicResolver;
import org.apache.commons.lang3.StringUtils;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyContext;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.MQProducer;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.common.message.MessageExt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * RocketMQ Remoting 领域事件管理器。
 * <p>
 * 基于 rocketmq-client 的 DefaultMQProducer / DefaultMQPushConsumer，
 * 兼容 RocketMQ 4.x / 5.x Broker。
 * <p>
 * Consumer 分组交由 {@link IRemotingConsumerSpecProvider} 声明，框架按规格构建并接管订阅与生命周期；
 * Producer 支持框架自建与外部注入双路径，外部注入时由应用全权管理。
 *
 * @see io.pragmatic.ddd.event.spi.IEventManager
 * @author wizard-lee
 */
public class RocketMqEventManager extends AbstractMQEventManager
        implements MessageListenerConcurrently {

    private static final Logger log = LoggerFactory.getLogger(RocketMqEventManager.class);

    // ── 配置 ──
    private final RocketMqProperties config;

    // ── 资源 ──
    private volatile MQProducer sharedProducer;
    private final boolean externalProducer;
    private final List<DefaultMQPushConsumer> consumers = new ArrayList<>();
    private final Set<String> frameworkTopics = new HashSet<>();
    private Map<String, RemotingConsumerSpec> specByTopic = Map.of();

    // ── 策略 ──
    private final IRemotingConsumerSpecProvider specProvider;

    // ── 生命周期状态 ──
    private volatile boolean started = false;

    // ── 可观测性 ──
    private final IEventMetrics metrics;

    // ══════════════════════════════════════════════
    // Builder
    // ══════════════════════════════════════════════

    /**
     * 创建 RocketMqEventManager 构建器。
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * RocketMqEventManager 的构建器。
     */
    public static class Builder {
        private RocketMqProperties config;
        private ITopicResolver topicResolver;
        private MQProducer producer;
        private IRemotingConsumerSpecProvider specProvider;
        private ISubscriberOrderManager orderManager;
        private IEventSerializer serializer;
        private IEventMetrics metrics;

        /**
         * 设置 RocketMQ 配置。
         */
        public Builder config(RocketMqProperties c) { this.config = c; return this; }
        /**
         * 设置主题解析器。
         */
        public Builder topicResolver(ITopicResolver r) { this.topicResolver = r; return this; }
        /**
         * 设置外部注入的 Producer（可选，全权交给应用管理）。
         */
        public Builder producer(MQProducer p) { this.producer = p; return this; }
        /**
         * 设置消费分组策略（可选，缺省为 {@link SharedRemotingConsumerSpecProvider}）。
         */
        public Builder consumerSpecProvider(IRemotingConsumerSpecProvider p) { this.specProvider = p; return this; }
        /**
         * 设置订阅顺序管理器（可选）。
         */
        public Builder orderManager(ISubscriberOrderManager m) { this.orderManager = m; return this; }
        /**
         * 设置事件序列化器（可选）。
         */
        public Builder serializer(IEventSerializer s) { this.serializer = s; return this; }
        /**
         * 设置事件指标采集器（可选）。
         */
        public Builder metrics(IEventMetrics m) { this.metrics = m; return this; }

        /**
         * 构建并返回 RocketMqEventManager 实例。
         */
        public RocketMqEventManager build() {
            Objects.requireNonNull(config, "RocketMqProperties required");
            Objects.requireNonNull(topicResolver, "topicResolver required");
            return new RocketMqEventManager(this);
        }
    }

    private RocketMqEventManager(Builder b) {
        super(
                Optional.ofNullable(b.orderManager).orElseGet(SubscriberOrderManager::new),
                Optional.ofNullable(b.serializer).orElseGet(Fastjson2EventSerializer::new),
                b.topicResolver);
        this.config = b.config;
        this.metrics = Optional.ofNullable(b.metrics).orElseGet(NoOpEventMetrics::new);
        this.specProvider = Optional.ofNullable(b.specProvider)
                .orElseGet(SharedRemotingConsumerSpecProvider::new);
        this.externalProducer = b.producer != null;
        if (b.producer != null) {
            this.sharedProducer = b.producer;
        }
    }

    // ══════════════════════════════════════════════
    // 生命周期：通道初始化
    // ══════════════════════════════════════════════

    /**
     * 收集框架内 Topic。
     * <p>
     * Consumer 的具体分组由 {@link IRemotingConsumerSpecProvider} 在 start 期决定，
     * 此处只收集 topic，不创建任何客户端、不建立连接。
     */
    @Override
    protected void initializeTopics(Set<String> topics) {
        if (this.started) {
            throw new IllegalStateException(
                    "Remoting consumer topics must be fixed before start, newTopics=" + topics);
        }
        this.frameworkTopics.addAll(topics);
        log.info("Remoting topics collected, topics={}", this.frameworkTopics);
    }

    // ══════════════════════════════════════════════
    // 发送
    // ══════════════════════════════════════════════

    /**
     * 发送领域事件消息到指定 Topic。
     */
    @Override
    protected <T extends IDomainEvent> void sendMessage(SubscribeData s, T obj, String topic) {
        long startNs = System.nanoTime();
        byte[] body = this.serializeSubscribeData(s);
        Message msg = new Message(topic, null, obj.getEntityId(), body);
        if (s.getDeliveryPolicy() == DeliveryPolicy.DELAYED) {
            msg.setDelayTimeLevel(config.getDefaultDelayLevel());
        }
        try {
            this.sharedProducer.send(msg);
            long latencyMs = (System.nanoTime() - startNs) / 1_000_000;
            log.info("事件发送成功 topic={} eventType={} subscriber={} entityId={} latencyMs={}",
                    topic, s.getRealEventName(), s.getName(), obj.getEntityId(), latencyMs);
            metrics.recordPublish(topic, s.getRealEventName(), true, latencyMs);
        } catch (Exception e) {
            long latencyMs = (System.nanoTime() - startNs) / 1_000_000;
            log.error("事件发送失败 topic={} eventType={} subscriber={} entityId={} latencyMs={}",
                    topic, s.getRealEventName(), s.getName(), obj.getEntityId(), latencyMs, e);
            metrics.recordPublish(topic, s.getRealEventName(), false, latencyMs);
            throw new PublishEventException(obj.getEntityId(), e);
        }
    }

    // ══════════════════════════════════════════════
    // 消费
    // ══════════════════════════════════════════════

    /**
     * 并发消费消息，逐条派发领域事件。
     */
    @Override
    public ConsumeConcurrentlyStatus consumeMessage(List<MessageExt> msgList,
                                                     ConsumeConcurrentlyContext context) {
        if (msgList == null || msgList.isEmpty()) {
            return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
        }
        boolean hasFailure = false;
        for (MessageExt msg : msgList) {
            try {
                String data = new String(msg.getBody(), StandardCharsets.UTF_8);
                this.handleEvent(data, msg.getTopic());
                log.debug("消费成功 topic={} msgId={}", msg.getTopic(), msg.getMsgId());
                metrics.recordConsume(msg.getTopic(), "unknown", true, msg.getReconsumeTimes());
            } catch (Exception e) {
                hasFailure = true;
                log.error("消费异常 topic={} msgId={} reconsumeTimes={}",
                        msg.getTopic(), msg.getMsgId(), msg.getReconsumeTimes(), e);
                metrics.recordConsume(msg.getTopic(), "unknown", false, msg.getReconsumeTimes());
                if (msg.getReconsumeTimes() >= resolveMaxReconsumeTimes(msg.getTopic())) {
                    handleDeadLetter(msg, e);
                    metrics.recordDlq(msg.getTopic(), e.getClass().getSimpleName());
                }
            }
        }
        return hasFailure
                ? ConsumeConcurrentlyStatus.RECONSUME_LATER
                : ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
    }

    /**
     * 按消息 topic 查所属消费规格的重试上限，缺失时回退框架统一配置。
     */
    private int resolveMaxReconsumeTimes(String topic) {
        RemotingConsumerSpec spec = this.specByTopic.get(topic);
        if (spec == null || spec.maxReconsumeTimes() == null) {
            return config.getMaxReconsumeTimes();
        }
        return spec.maxReconsumeTimes();
    }

    private void handleDeadLetter(MessageExt msg, Exception cause) {
        String dlqTopic = msg.getTopic() + "%DLQ%";
        try {
            Message dlqMsg = new Message(dlqTopic, msg.getTags(), msg.getKeys(), msg.getBody());
            this.sharedProducer.send(dlqMsg);
            log.warn("消息进入死信队列 dlqTopic={} originalMsgId={} reconsumeTimes={} cause={}",
                    dlqTopic, msg.getMsgId(), msg.getReconsumeTimes(), cause.getMessage());
        } catch (Exception e) {
            log.error("投递死信队列失败 originalMsgId={}", msg.getMsgId(), e);
        }
    }

    // ══════════════════════════════════════════════
    // 受控启动
    // ══════════════════════════════════════════════

    /**
     * 受控启动：在通道初始化完成后，按规格拉起 Producer 与 Consumer。
     * <p>
     * 应用应待自身全部依赖就绪后再调用本方法，避免 Consumer 提前拉消息而下游未准备好。
     */
    @Override
    public void start() {
        if (this.started) {
            log.warn("RocketMqEventManager already started, ignore");
            return;
        }
        // 确保消费通道就绪：依据 topicResolver 收集全量 topic，并触发基类的启动期校验与路由诊断
        initTopics();
        // 1. Producer 受控 start（外部注入则不接管）
        startProducer();
        // 2. Consumer 按规格受控 start
        startConsumers();
        this.started = true;
        log.info("RocketMqEventManager started");
    }

    /**
     * 框架自建 Producer：创建并 start；外部注入时完全跳过。
     */
    private void startProducer() {
        if (this.externalProducer) {
            log.info("Remoting Producer injected externally, skip framework build/start");
            return;
        }
        if (this.sharedProducer == null) {
            DefaultMQProducer p = new DefaultMQProducer(config.getProducerGroup());
            p.setNamesrvAddr(config.getNameServer());
            p.setRetryTimesWhenSendFailed(config.getRetryTimesWhenSendFailed());
            p.setSendMsgTimeout(config.getSendMsgTimeout());
            p.setCompressMsgBodyOverHowmuch(config.getCompressMsgBodyOverHowmuch());
            this.sharedProducer = p;
            log.info("Shared Producer created, group={}", config.getProducerGroup());
        }
        if (this.sharedProducer instanceof DefaultMQProducer p) {
            try {
                p.start();
                log.info("Shared Producer started, group={}", config.getProducerGroup());
            } catch (Exception e) {
                throw new RegisterDomainEventException(config.getProducerGroup(), e);
            }
        }
    }

    /**
     * 按消费规格 build 全部 Consumer，并建立 topic → 规格 映射供 DLQ 判定。
     */
    private void startConsumers() {
        if (this.frameworkTopics.isEmpty()) {
            log.warn("Remoting framework topics empty, skip Consumer build");
            return;
        }
        List<RemotingConsumerSpec> specs = this.specProvider.provide(this.frameworkTopics, this.config);
        validateSpecs(specs, this.frameworkTopics);
        specs.stream()
                .map(this::buildConsumer)
                .forEach(this.consumers::add);
        this.specByTopic = specs.stream()
                .flatMap(spec -> spec.topics().stream()
                        .map(topic -> Map.entry(topic, spec)))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /**
     * 依据单个消费规格构建 DefaultMQPushConsumer。
     */
    private DefaultMQPushConsumer buildConsumer(RemotingConsumerSpec spec) {
        DefaultMQPushConsumer consumer = spec.consumerFactory().apply(spec.consumerGroup());
        consumer.setNamesrvAddr(this.config.getNameServer());
        consumer.setMaxReconsumeTimes(spec.maxReconsumeTimes());
        spec.topics().forEach(topic -> {
            try {
                consumer.subscribe(topic, "*");
            } catch (MQClientException ex) {
                throw new RegisterDomainEventException(topic, ex);
            }
        });
        consumer.registerMessageListener(this);
        try {
            consumer.start();
        } catch (MQClientException ex) {
            throw new RegisterDomainEventException(spec.consumerGroup(), ex);
        }
        log.info("Remoting Consumer started, group={}, topics={}", spec.consumerGroup(), spec.topics());
        return consumer;
    }

    /**
     * 校验消费规格合法性：同组订阅一致、topic 归属唯一、工厂与重试值完整，失败即抛异常快速失败。
     *
     * @param specs           消费规格列表
     * @param frameworkTopics 框架内全量 topic
     */
    static void validateSpecs(List<RemotingConsumerSpec> specs, Set<String> frameworkTopics) {
        if (specs == null || specs.isEmpty()) {
            throw new IllegalStateException("at least one RemotingConsumerSpec required");
        }
        Set<String> groups = new HashSet<>();
        Map<String, List<String>> topicOwners = new HashMap<>();
        for (int i = 0; i < specs.size(); i++) {
            RemotingConsumerSpec spec = specs.get(i);
            if (StringUtils.isBlank(spec.consumerGroup())) {
                throw new IllegalStateException("consumerGroup is blank at index " + i);
            }
            if (!groups.add(spec.consumerGroup())) {
                throw new IllegalStateException("duplicate consumerGroup=" + spec.consumerGroup());
            }
            if (spec.topics().isEmpty()) {
                throw new IllegalStateException("topics empty for group=" + spec.consumerGroup());
            }
            for (String topic : spec.topics()) {
                if (!frameworkTopics.contains(topic)) {
                    throw new IllegalStateException(
                            "unknown topic=" + topic + " for group=" + spec.consumerGroup());
                }
                List<String> owners = topicOwners.computeIfAbsent(topic, key -> new ArrayList<>());
                owners.add(spec.consumerGroup());
                if (owners.size() > 1) {
                    throw new IllegalStateException(
                            "topic=" + topic + " assigned to groups " + owners);
                }
            }
            if (spec.consumerFactory() == null) {
                throw new IllegalStateException(
                        "consumerFactory required for group=" + spec.consumerGroup());
            }
            if (spec.maxReconsumeTimes() == null) {
                throw new IllegalStateException(
                        "maxReconsumeTimes required for group=" + spec.consumerGroup());
            }
        }
        Set<String> uncovered = new HashSet<>(frameworkTopics);
        uncovered.removeAll(topicOwners.keySet());
        if (!uncovered.isEmpty()) {
            log.warn("以下框架内 topic 未被任何 RemotingConsumerSpec 覆盖: {}", new TreeSet<>(uncovered));
        }
    }

    // ══════════════════════════════════════════════
    // 优雅关闭
    // ══════════════════════════════════════════════

    /**
     * 关闭管理器，释放全部 Consumer 与自建 Producer 资源；外部注入的 Producer 不关闭。
     */
    @Override
    public void shutdown() {
        log.info("RocketMqEventManager shutting down...");
        this.consumers.forEach(this::closeConsumer);
        this.consumers.clear();
        if (this.sharedProducer != null && !this.externalProducer) {
            try {
                this.sharedProducer.shutdown();
                log.info("Self-created Producer shutdown complete");
            } catch (Exception e) {
                log.error("Producer shutdown error", e);
            }
        }
        this.started = false;
        log.info("RocketMqEventManager shutdown complete.");
    }

    /**
     * 关闭单个 Consumer，异常不中断其余 Consumer 的关闭。
     */
    private void closeConsumer(DefaultMQPushConsumer consumer) {
        try {
            consumer.shutdown();
        } catch (Exception e) {
            log.error("Consumer shutdown error", e);
        }
    }
}

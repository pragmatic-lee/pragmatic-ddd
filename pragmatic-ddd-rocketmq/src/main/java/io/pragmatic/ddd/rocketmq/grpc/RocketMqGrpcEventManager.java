package io.pragmatic.ddd.rocketmq.grpc;

import io.pragmatic.ddd.rocketmq.Fastjson2EventSerializer;
import io.pragmatic.ddd.rocketmq.RocketMqProperties;

import io.pragmatic.ddd.event.IDomainEvent;
import io.pragmatic.ddd.event.PublishEventException;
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
import org.apache.rocketmq.client.apis.ClientConfiguration;
import org.apache.rocketmq.client.apis.ClientServiceProvider;
import org.apache.rocketmq.client.apis.consumer.ConsumeResult;
import org.apache.rocketmq.client.apis.consumer.FilterExpression;
import org.apache.rocketmq.client.apis.consumer.MessageListener;
import org.apache.rocketmq.client.apis.consumer.PushConsumer;
import org.apache.rocketmq.client.apis.message.MessageBuilder;
import org.apache.rocketmq.client.apis.message.MessageView;
import org.apache.rocketmq.client.apis.producer.Producer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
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
 * RocketMQ 5.x gRPC 领域事件管理器。
 * <p>
 * 基于 rocketmq-client-java 的 PushConsumer / Producer API。
 * 仅支持 RocketMQ 5.x Broker（需开启 gRPC Proxy），4.x Broker 不可用。
 * <p>
 * 延时消息：gRPC 使用 setDeliveryTimestamp 替代 setDelayTimeLevel；
 * 消费确认：MessageListener 返回 ConsumeResult.SUCCESS/FAILURE 替代 ConsumeConcurrentlyStatus；
 * Producer / Consumer 通过 ClientServiceProvider 工厂创建。
 * <p>
 * Consumer 分组交由 {@link IConsumerSpecProvider} 声明，框架按规格构建；Producer 支持框架自建与外部注入双路径。
 *
 * @author wizard-lee
 */
public class RocketMqGrpcEventManager extends AbstractMQEventManager implements MessageListener {

    private static final Logger log = LoggerFactory.getLogger(RocketMqGrpcEventManager.class);

    // RocketMQ 默认延时等级: 1s/5s/10s/30s/1m/2m/3m/4m/5m/6m/7m/8m/9m/10m/20m/30m/1h/2h
    private static final long[] DELAY_LEVEL_TO_MILLIS = {
            0, 1000, 5000, 10000, 30000, 60000, 120000, 180000,
            240000, 300000, 360000, 420000, 480000, 540000,
            600000, 1200000, 1800000, 3600000, 7200000
    };

    private final RocketMqProperties config;
    private final ClientServiceProvider provider;
    private final IConsumerSpecProvider specProvider;
    private final ClientConfiguration producerConnection;
    private final boolean externalProducer;
    private final Set<String> frameworkTopics = new HashSet<>();
    private final List<PushConsumer> consumers = new ArrayList<>();
    private final IEventMetrics metrics;
    private Producer producer;
    private Map<String, ConsumerSpec> specByTopic = Map.of();

    // ── 生命周期状态 ──
    private volatile boolean started = false;

    // ══════════════════════════════════════════════
    // Builder
    // ══════════════════════════════════════════════

    /**
     * 创建 RocketMqGrpcEventManager 构建器。
     */
    public static Builder builder() {
        return new Builder();
    }

    @Override
    public ConsumeResult consume(MessageView messageView) {
        String topic = messageView.getTopic();
        ByteBuffer bodyBuffer = messageView.getBody();
        byte[] bytes = new byte[bodyBuffer.remaining()];
        bodyBuffer.get(bytes);
        String data = new String(bytes, StandardCharsets.UTF_8);
        try {
            handleEvent(data, topic);
            log.debug("gRPC 消费成功 topic={} msgId={} attempt={}",
                    topic, messageView.getMessageId(), messageView.getDeliveryAttempt());
            metrics.recordConsume(topic, "unknown", true, messageView.getDeliveryAttempt() - 1);
            return ConsumeResult.SUCCESS;
        } catch (Exception e) {
            log.error("gRPC 消费异常 topic={} msgId={} attempt={}",
                    topic, messageView.getMessageId(), messageView.getDeliveryAttempt(), e);
            metrics.recordConsume(topic, "unknown", false, messageView.getDeliveryAttempt() - 1);
            if (messageView.getDeliveryAttempt() > resolveMaxReconsumeTimes(topic)) {
                metrics.recordDlq(topic, e.getClass().getSimpleName());
            }
            return ConsumeResult.FAILURE;
        }
    }

    /**
     * 按消息 topic 查所属消费规格的重试上限，缺失时回退框架统一配置。
     */
    private int resolveMaxReconsumeTimes(String topic) {
        ConsumerSpec spec = this.specByTopic.get(topic);
        if (spec == null || spec.maxReconsumeTimes() == null) {
            return config.getMaxReconsumeTimes();
        }
        return spec.maxReconsumeTimes();
    }

    /**
     * RocketMqGrpcEventManager 的构建器。
     */
    public static class Builder {
        private RocketMqProperties config;
        private ITopicResolver topicResolver;
        private Producer producer;
        private IConsumerSpecProvider specProvider;
        private ClientConfiguration producerConnection;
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
         * 设置外部注入的 gRPC Producer（可选，全权交给应用管理）。
         */
        public Builder producer(Producer p) { this.producer = p; return this; }
        /**
         * 设置消费分组策略（可选，缺省为 {@link SharedConsumerSpecProvider}）。
         */
        public Builder consumerSpecProvider(IConsumerSpecProvider p) { this.specProvider = p; return this; }
        /**
         * 设置框架自建 Producer 的连接配置（可选，缺省只设 endpoints）。
         */
        public Builder producerConnection(ClientConfiguration c) { this.producerConnection = c; return this; }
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
         * 构建并返回 RocketMqGrpcEventManager 实例。
         */
        public RocketMqGrpcEventManager build() {
            Objects.requireNonNull(config, "RocketMqProperties required");
            Objects.requireNonNull(topicResolver, "topicResolver required");
            return new RocketMqGrpcEventManager(this);
        }
    }

    private RocketMqGrpcEventManager(Builder b) {
        super(
                Optional.ofNullable(b.orderManager).orElseGet(SubscriberOrderManager::new),
                Optional.ofNullable(b.serializer).orElseGet(Fastjson2EventSerializer::new),
                b.topicResolver);
        this.config = b.config;
        this.metrics = Optional.ofNullable(b.metrics).orElseGet(NoOpEventMetrics::new);
        this.provider = ClientServiceProvider.loadService();
        this.specProvider = Optional.ofNullable(b.specProvider).orElseGet(SharedConsumerSpecProvider::new);
        this.producerConnection = b.producerConnection;
        this.externalProducer = b.producer != null;
        if (b.producer != null) {
            this.producer = b.producer;
        }
    }

    // ══════════════════════════════════════════════
    // 通道初始化
    // ══════════════════════════════════════════════

    /**
     * 收集待消费的 Topic。
     * <p>
     * gRPC 的 Producer/Consumer 在 SDK 中 build 即连接，因此此处仅收集待消费的 topic，
     * 不创建任何客户端、不建立连接；真正的 build（即 start）由 {@link #start()} 受控触发。
     * Consumer 的具体分组由 {@link IConsumerSpecProvider} 在 start 期决定。
     */
    @Override
    protected void initializeTopics(Set<String> topics) {
        if (this.started) {
            throw new IllegalStateException(
                    "gRPC consumer topics must be fixed before start, newTopics=" + topics);
        }
        this.frameworkTopics.addAll(topics);
        log.info("gRPC topics collected, topics={}", this.frameworkTopics);
    }

    // ══════════════════════════════════════════════
    // 发送
    // ══════════════════════════════════════════════

    /**
     * 发送领域事件消息到指定 Topic（gRPC）。
     */
    @Override
    protected <T extends IDomainEvent> void sendMessage(SubscribeData s, T obj, String topic) {
        long startNs = System.nanoTime();
        byte[] body = this.serializeSubscribeData(s);
        MessageBuilder builder = provider.newMessageBuilder()
                .setTopic(topic)
                .setKeys(obj.getEntityId())
                .setBody(body);
        if (s.getDeliveryPolicy() == DeliveryPolicy.DELAYED) {
            builder.setDeliveryTimestamp(
                    System.currentTimeMillis() + delayLevelToMillis(config.getDefaultDelayLevel()));
        }
        try {
            this.producer.send(builder.build());
            long latencyMs = (System.nanoTime() - startNs) / 1_000_000;
            log.info("事件发送成功(gRPC) topic={} eventType={} subscriber={} entityId={} latencyMs={}",
                    topic, s.getRealEventName(), s.getName(), obj.getEntityId(), latencyMs);
            metrics.recordPublish(topic, s.getRealEventName(), true, latencyMs);
        } catch (Exception e) {
            long latencyMs = (System.nanoTime() - startNs) / 1_000_000;
            log.error("事件发送失败(gRPC) topic={} eventType={} subscriber={} entityId={} latencyMs={}",
                    topic, s.getRealEventName(), s.getName(), obj.getEntityId(), latencyMs, e);
            metrics.recordPublish(topic, s.getRealEventName(), false, latencyMs);
            throw new PublishEventException(obj.getEntityId(), e);
        }
    }
    private static long delayLevelToMillis(int level) {
        return DELAY_LEVEL_TO_MILLIS[Math.max(0, Math.min(level, DELAY_LEVEL_TO_MILLIS.length - 1))];
    }
    /**
     * 受控启动：在通道初始化完成后，按消费规格 build Producer 与 Consumer，建立连接并开始收发。
     * <p>
     * gRPC 的 build 即连接/启动，因此此处才创建客户端；应用应待自身全部依赖就绪后再调用。
     */
    @Override
    public void start() {
        if (this.started) {
            log.warn("RocketMqGrpcEventManager already started, ignore");
            return;
        }
        // 确保消费通道就绪：依据 topicResolver 收集待消费 topic，并触发基类的启动期校验与路由诊断
        initTopics();
        // 1. Producer 受控 build（外部注入则不接管）
        startProducer();
        // 2. Consumer 按规格受控 build（即连接/启动）
        startConsumers();
        this.started = true;
        log.info("RocketMqGrpcEventManager started");
    }

    /**
     * 框架自建 Producer：只订阅框架内 topic；外部注入时完全跳过。
     */
    private void startProducer() {
        if (this.producer != null) {
            log.info("gRPC Producer injected externally, skip framework build");
            return;
        }
        if (this.frameworkTopics.isEmpty()) {
            log.warn("gRPC framework topics empty, skip framework Producer build");
            return;
        }
        try {
            ClientConfiguration connection = Optional.ofNullable(this.producerConnection)
                    .orElseGet(this::defaultProducerConnection);
            this.producer = provider.newProducerBuilder()
                    .setClientConfiguration(connection)
                    .setTopics(this.frameworkTopics.toArray(new String[0]))
                    .build();
            log.info("gRPC Producer started, proxy={}", config.getProxyAddr());
        } catch (Exception e) {
            throw new RuntimeException("Failed to start gRPC Producer", e);
        }
    }

    /**
     * 默认 Producer 连接：只设 endpoints，其余参数交给 SDK 默认值。
     */
    private ClientConfiguration defaultProducerConnection() {
        return ClientConfiguration.newBuilder()
                .setEndpoints(config.getProxyAddr())
                .build();
    }

    /**
     * 按消费规格 build 全部 Consumer，并建立 topic → 规格 映射供 DLQ 判定。
     */
    private void startConsumers() {
        if (this.frameworkTopics.isEmpty()) {
            log.warn("gRPC framework topics empty, skip Consumer build");
            return;
        }
        List<ConsumerSpec> specs = this.specProvider.provide(this.frameworkTopics, this.config);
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
     * 依据单个消费规格构建 PushConsumer。
     */
    private PushConsumer buildConsumer(ConsumerSpec spec) {
        Map<String, FilterExpression> subscription = spec.topics().stream()
                .collect(Collectors.toMap(
                        Function.identity(),
                        topic -> FilterExpression.SUB_ALL));
        try {
            PushConsumer consumer = provider.newPushConsumerBuilder()
                    .setClientConfiguration(spec.clientConfiguration())
                    .setConsumerGroup(spec.consumerGroup())
                    .setSubscriptionExpressions(subscription)
                    .setMessageListener(this)
                    .build();
            log.info("gRPC Consumer started, group={}, topics={}",
                    spec.consumerGroup(), spec.topics());
            return consumer;
        } catch (Exception e) {
            throw new RuntimeException(
                    "Failed to start gRPC Consumer for group=" + spec.consumerGroup(), e);
        }
    }

    /**
     * 校验消费规格合法性：同组订阅一致、topic 归属唯一、连接配置完整，失败即抛异常快速失败。
     *
     * @param specs           消费规格列表
     * @param frameworkTopics 框架内全量 topic
     */
    static void validateSpecs(List<ConsumerSpec> specs, Set<String> frameworkTopics) {
        if (specs == null || specs.isEmpty()) {
            throw new IllegalStateException("at least one ConsumerSpec required");
        }
        Set<String> groups = new HashSet<>();
        Map<String, List<String>> topicOwners = new HashMap<>();
        for (int i = 0; i < specs.size(); i++) {
            ConsumerSpec spec = specs.get(i);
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
            if (spec.clientConfiguration() == null) {
                throw new IllegalStateException(
                        "clientConfiguration required for group=" + spec.consumerGroup());
            }
            if (spec.maxReconsumeTimes() == null) {
                throw new IllegalStateException(
                        "maxReconsumeTimes required for group=" + spec.consumerGroup());
            }
        }
        Set<String> uncovered = new HashSet<>(frameworkTopics);
        uncovered.removeAll(topicOwners.keySet());
        if (!uncovered.isEmpty()) {
            log.warn("以下框架内 topic 未被任何 ConsumerSpec 覆盖: {}", new TreeSet<>(uncovered));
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
        log.info("RocketMqGrpcEventManager shutting down...");
        this.consumers.forEach(this::closeConsumer);
        this.consumers.clear();
        if (this.producer != null && !this.externalProducer) {
            try {
                this.producer.close();
                log.info("gRPC Producer closed");
            } catch (Exception e) {
                log.error("gRPC Producer close error", e);
            }
        }
        this.started = false;
        log.info("RocketMqGrpcEventManager shutdown complete.");
    }

    /**
     * 关闭单个 Consumer，异常不中断其余 Consumer 的关闭。
     */
    private void closeConsumer(PushConsumer consumer) {
        try {
            consumer.close();
        } catch (Exception e) {
            log.error("gRPC Consumer close error", e);
        }
    }
}

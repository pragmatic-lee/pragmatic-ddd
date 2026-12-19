# BP 卡：RocketMQ 配置设计原则（rocketmq-config）

> 源：`documentation/best-practices/rocketmq-config.md` · 派生时间：2026-12-19（订阅别名口径与链接同步） · 框架版本：3.1.0-SNAPSHOT
> **版本边界**：`registerFanoutRoot`、RocketMQ 协议子包（`remoting` / `grpc`）与 `protocol` 开关自 `3.0.0` 起可用（包路径见 `../api-contract.md`）；`2.2.0` 坐标下不可用。

## 1. 本质与定位

RocketMQ 技术配置是**应用级一次装配**：一个应用一份配置，全部聚合共用；聚合只负责定义事件与注册订阅。

> 两选一：用 `pragmatic-ddd-spring-boot` 时由 `DddRocketMqAutoConfiguration` 代劳（`pragmatic-ddd.event.bus=rocketmq` 且存在 `ITopicResolver` 时才装配）；无 starter 时按 §2 手工装配。

- 应用级：统一配置 + 主题路由 + 生产者 + 事件管理器全局共享。
- 聚合侧：① 定义领域事件（domain 层）；② 注册订阅（`{Agg}EventSubscriberRegistry`）。
- 反模式：按聚合复制 `orderRocketMQConfig`/`productRocketMQConfig` 各配一套。
- `RocketMqEventManager` 是 `IEventManager` 端口的一种实现；与 `ThreadPoolEventManager` **二选一**（见 `event-manager-config.md`）。

## 2. 应用级装配（未使用 starter 时）

放在 `infrastructure/config/`（不在聚合级 `infrastructure/{agg}/config/` 下）。

> 框架侧配置载体是 **`RocketMqProperties`**（`static bind(IConfigurationSource)`）与门面 **`RocketMqConfiguration`**（`extends AbstractConfiguration`）。**不存在 `RocketMqConfig`**。

```java
@Configuration
public class RocketMQConfig {
    private static final String DEFAULT_TOPIC = "data_sync_event";

    @Bean
    public RocketMqProperties rocketMqProperties(Environment environment) {
        MapConfigurationSource source = new MapConfigurationSource();
        source.put("pragmatic-ddd.event.rocketmq.name-server",
            environment.getProperty("pragmatic-ddd.event.rocketmq.name-server", "127.0.0.1:9876"));
        source.put("pragmatic-ddd.event.rocketmq.producer-group",
            environment.getProperty("pragmatic-ddd.event.rocketmq.producer-group", "{app}_producer"));
        source.put("pragmatic-ddd.event.rocketmq.consumer-group",
            environment.getProperty("pragmatic-ddd.event.rocketmq.consumer-group", "{app}_consumer"));
        source.put("pragmatic-ddd.event.rocketmq.retry-times-when-send-failed",
            environment.getProperty("pragmatic-ddd.event.rocketmq.retry-times-when-send-failed", "3"));
        source.put("pragmatic-ddd.event.rocketmq.send-msg-timeout",
            environment.getProperty("pragmatic-ddd.event.rocketmq.send-msg-timeout", "3000"));
        source.put("pragmatic-ddd.event.rocketmq.max-reconsume-times",
            environment.getProperty("pragmatic-ddd.event.rocketmq.max-reconsume-times", "16"));
        return RocketMqProperties.bind(source);
    }

    @Bean
    public ITopicResolver topicResolver() {
        return ConfigurableTopicResolver.builder().globalDefaultTopic(DEFAULT_TOPIC).build();
    }

    @Bean(destroyMethod = "shutdown")
    public DefaultMQProducer rocketMqProducer(RocketMqProperties config) {
        DefaultMQProducer producer = new DefaultMQProducer(config.getProducerGroup());
        producer.setNamesrvAddr(config.getNameServer());
        producer.setRetryTimesWhenSendFailed(config.getRetryTimesWhenSendFailed());
        producer.setSendMsgTimeout(config.getSendMsgTimeout());
        return producer;
    }

    @Bean(destroyMethod = "shutdown")
    public IEventManager eventManager(RocketMqProperties config, ITopicResolver topicResolver, DefaultMQProducer producer) {
        return RocketMqEventManager.builder()
                .config(config)
                .topicResolver(topicResolver)
                .serializer(new Fastjson2EventSerializer())   // io.pragmatic.ddd.rocketmq
                .producer(producer)
                .build();   // 仅构造不 start
    }

    @Bean
    public ApplicationRunner startRocketMqOnReady(IEventManager eventManager) {
        return args -> eventManager.start();   // 应用就绪后再 start
    }
}
```

> `RocketMqProperties.bind(source)` 按前缀 `pragmatic-ddd.event.rocketmq` 映射强类型对象；上线只需在 `application.yml` 覆盖对应键。多聚合应用用不带聚合前缀的通用 Bean 名。Producer 可省：未注入时管理器按 `RocketMqProperties` 自建（此时 `name-server` 必配）。

## 3. 主题路由（应用级 ConfigurableTopicResolver）

```java
ConfigurableTopicResolver.builder()
        .globalDefaultTopic("data_sync_event")
        .eventTopics("order_lifecycle", OrderPaidEvent.class, OrderShippedEvent.class)  // 批量：一组事件一个 topic
        .eventTopic(OrderShippedEvent.class, "order_shipping")                          // 精确：覆盖批量分组
        .subscriberTopic("OrderPaidEvent", "inventory", "inventory_topic")              // 订阅者级
        .build();
```

四级优先级（高 → 低）：订阅者级 `subscriberTopic(className, subscriber, topic)` → 事件级 `eventTopic(className|Class, topic)` → 批量分组 `eventTopics(topic, Class...)` → 全局默认。键为事件**简单名**。同一事件进两个**不同 topic** 分组 → 构建抛 `IllegalStateException`（同 topic 幂等）；分组与精确共存时精确胜（不报错）；批量分组只能走 Builder（`fromSource` 仅支持 default / event / subscriber）。`initTopics()` 打印事件 → topic 概览（声明扇出根的事件带 `[SINGLE_ROOT]` 标记）与扇出拓扑，并点名未配置 / 无 topic 的事件。

> `subscriberTopic` 的第二个参数是 `registerSubscriber` 时使用的 **subscriberCode（完整别名）**，框架按 `{事件简单名}#{subscriberCode}` 精确匹配；传短名、类名或子串都不会命中。

所有聚合共用一个 resolver。

## 4. 聚合侧接入（只注册订阅）

```java
@Configuration
public class OrderEventSubscriberRegistry {
    public OrderEventSubscriberRegistry(IEventRegistry evtManager, OrderDataSyncEsProjectionHandle handle) {
        evtManager.registerSubscriber("es-projection-on-order-data-sync", OrderDataSyncEvent.class, handle);
    }
}
```

事件发到哪个 topic 由应用级 `topicResolver` 决定；订阅登记由各聚合注册表承担（落地见 `projection-design.md`）。

### 4.1 单根分发：按需压恒定写路径

聚合若希望某事件的 MQ 写消息条数与订阅者数量无关，可在该事件**第一个订阅者之前**声明扇出根：

```java
public OrderEventSubscriberRegistry(IEventRegistry evtManager,
                                    OrderPaidSmsNotifyHandle smsNotify,
                                    OrderPaidPointsGrantHandle pointsGrant) {
    evtManager.registerFanoutRoot(OrderPaidEvent.class);
    evtManager.registerSubscriber("sms-notify-on-order-paid", OrderPaidEvent.class, smsNotify);
    evtManager.registerSubscriber("points-grant-on-order-paid", OrderPaidEvent.class, pointsGrant);
}
```

声明后 `publish(OrderPaidEvent)` 只发一条 `__dispatch__` 分发消息，由消费端扇出到各订阅者；未声明的事件保持原有「每根订阅者一条消息」的行为。`__dispatch__` / `_root_` 是保留别名，业务不得占用。启动期 `initTopics()` 校验扇出拓扑与分发 topic，失败即 fail-fast。

## 5. 配置项与约定

| 配置键 | 建议 | 说明 |
| --- | --- | --- |
| `pragmatic-ddd.event.rocketmq.name-server` | 外部化配置 | NameServer 地址，禁止硬编码 |
| `pragmatic-ddd.event.rocketmq.producer-group` | `{app}_producer` | 应用级，勿按聚合拆 |
| `pragmatic-ddd.event.rocketmq.consumer-group` | `{app}_consumer` | 全局唯一、禁止与 topic 同名 |
| `pragmatic-ddd.event.rocketmq.retry-times-when-send-failed` | `3` | 发送失败重试 |
| `pragmatic-ddd.event.rocketmq.send-msg-timeout` | `3000` | 发送超时 ms |
| `pragmatic-ddd.event.rocketmq.max-reconsume-times` | `16` | 消费重试上限，到顶进死信 |

## 6. ⚠️ 约束清单

- 禁止硬编码 `name-server`，经 `environment.getProperty` / 配置源注入。
- `eventManager` 必须应用就绪后 `start()`（手工装配用 `ApplicationRunner`，starter 由 `DddStartupLifecycle` 触发，勿重复）。
- **订阅登记不在此处**：框架不扫描 `IHandle` 实现、也无自动注册，须各聚合 `{Agg}EventSubscriberRegistry` 显式 `IEventRegistry.registerSubscriber`；漏写则事件发布后无人消费且无任何提示（详见 `domain-service.md` 与 hard-constraints 订阅约束）。
- `ITopicResolver` 必须自备：starter 不提供，缺位时 `@ConditionalOnBean` 静默跳过、总线整块不装配且启动不报错。
- 用 starter 时勿再声明 `IEventManager` / `RocketMqProperties`：`@ConditionalOnMissingBean` 会被静默覆盖。
- 序列化器只用 `io.pragmatic.ddd.rocketmq.Fastjson2EventSerializer`（与 Outbox Relay 共用端口）。
- `consumer-group` 禁止与 topic 同名（rebalance 抢队列）。
- 同一消费组只创建一个 Consumer 并订阅全部 topic；禁止按 topic 拆分同组 Consumer（Remoting 启动失败 / gRPC 订阅关系不一致）。
- Producer 生命周期只一处回收：自建时随管理器 `shutdown`，外注入时用 `@Bean(destroyMethod="shutdown")` + `externalProducer` 守卫。
- `registerFanoutRoot` 必须在首个订阅者之前：只作用于声明过的事件，重复调用幂等；事后补声明抛 `IllegalStateException`。
- 扇出根的分发 topic 必须可解析：`initTopics()` 校验根拓扑（恰为 `__dispatch__`）与 `resolveForType` 结果，任一不满足即 fail-fast；无业务后继输出空扇出告警。

## 7. 常见反模式

| 反模式 | 正确做法 |
| --- | --- |
| 按聚合复制 RocketMQConfig | 应用级一次装配，全聚合共用 |
| producer/consumer group 按聚合命名 | 应用级 `{app}_producer`/`{app}_consumer` |
| 手写 `ITopicResolver` 实现 | `ConfigurableTopicResolver.builder()` 扩展 |
| 用 starter 时仍手工声明 `IEventManager` / `RocketMqProperties` | 交给 `DddRocketMqAutoConfiguration`，只提供 `ITopicResolver` |
| 写成 `RocketMqConfig`（类名不存在） | `RocketMqProperties.bind(source)` / `RocketMqConfiguration` |
| 同一 topic 逐事件写 `eventTopic` | `eventTopics(topic, Class...)` 一行批量登记 |
| 把同一事件登记到两个不同 topic 的分组 | 保留一条分组，差异用 `eventTopic` 精确覆盖 |
| 在第一个订阅者之后才声明扇出根 | `registerFanoutRoot` 放到该事件所有订阅者之前 |
| 业务订阅者用 `__dispatch__` / `_root_` 作别名 | 保留别名仅供框架内部使用 |
| 漏掉就绪后 `start()` | `ApplicationRunner` 调 `start()` |
| 自 new `Fastjson2EventSerializer` | 复用 `io.pragmatic.ddd.rocketmq.Fastjson2EventSerializer` |
| `consumer-group` 与 topic 同名 | 区分命名 |
| 按 topic 拆分同组 Consumer | 每消费组一个 Consumer 订阅全部 topic |

## 8. 被读于

S3 `ddd-infra-config`、S5 `ddd-aggregate-extend`、S7 `ddd-code-review`。

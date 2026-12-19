# RocketMQ 配置设计原则

> 把领域事件可靠地对接到 RocketMQ 4.x（Remoting）。RocketMQ 技术配置（连接、生产者、事件管理器、Topic 路由）是**应用级**的：一个应用装配一份，全部聚合共用；聚合只负责定义事件与注册订阅。

::: info 使用 `pragmatic-ddd-spring-boot` 时
本文 §2 的 `RocketMQConfig`、§5 的事件管理器注册与就绪后启动，由 `DddRocketMqAutoConfiguration` 代劳：`RocketMqProperties` 从 Spring `Environment` 按 `pragmatic-ddd.event.rocketmq.*` 绑定，默认序列化器与 `RocketMqEventManager` 自动产出，Producer 由管理器自建并随容器关闭回收（无需自己声明）。**仍然需要你自己提供的**：§3 的主题路由 `ITopicResolver`（领域知识，缺位则总线整块不装配）与 §4 的聚合订阅注册。详见 [Spring Boot Starter 集成](./../integration/spring-boot.md)。
:::

## 1. 本质与定位

RocketMQ 基础设施配置是**应用级一次装配**，不是按聚合复制的：

- **应用级**：一个应用一份 `RocketMQConfig`，装配统一配置、主题路由、生产者与事件管理器；所有聚合的事件都经这**一个**事件管理器收发。
- **聚合侧只做两件事**：① 定义自己的领域事件（domain 层）；② 注册订阅（`{Agg}EventSubscriberRegistry`，把事件类型绑定到订阅者）。
- **不做什么**：不在每个聚合下复制一套 MQ 配置，不给每个聚合单独建 producer / consumer group。

> `RocketMqEventManager` 是 `IEventManager` 端口的**一种实现**。事件管理器是可插拔端口，装配时在 RocketMQ 与本地线程池 `ThreadPoolEventManager` 之间**二选一**——选择原则、对比与本地实现的装配见 [事件管理器装配与选择](./event-manager-config.md)。

> ⚠️ **常见误区**：多聚合应用里按聚合复制 `orderRocketMQConfig` / `productRocketMQConfig` 各配一套是**反模式**——连接、生产者、事件管理器必须全局共享，Topic 由应用级路由表统一解析。

## 2. 应用级装配（未使用 starter 时）

> 框架侧的配置载体是 **`RocketMqProperties`**（`io.pragmatic.ddd.rocketmq`，`static bind(IConfigurationSource)`）与聚合配置门面 **`RocketMqConfiguration`**（`extends AbstractConfiguration`）。**不存在 `RocketMqConfig` 这个类**，不要把 `RocketMQConfig`（你自己的 `@Configuration` 类名）与框架配置类混为一谈。

### 2.1 位置

应用级配置放在基础设施层共享位置（`infrastructure/config/` 或 `infrastructure/{app}/config/`），**不在某个聚合的 `infrastructure/{agg}/config/` 下**。

### 2.2 代码骨架（Bean 名通用，不带聚合前缀）

```java
@Configuration
public class RocketMQConfig {

    /** 应用事件汇聚的默认 topic。 */
    private static final String DEFAULT_TOPIC = "data_sync_event";

    /** 1. 统一配置：从 Spring Environment 按 rocketmq 前缀绑定 */
    @Bean
    public RocketMqProperties rocketMqProperties(Environment environment) {
        MapConfigurationSource source = new MapConfigurationSource();
        source.put("pragmatic-ddd.event.rocketmq.name-server", environment.getProperty("pragmatic-ddd.event.rocketmq.name-server", "127.0.0.1:9876"));
        source.put("pragmatic-ddd.event.rocketmq.producer-group", environment.getProperty("pragmatic-ddd.event.rocketmq.producer-group", "{app}_producer"));
        source.put("pragmatic-ddd.event.rocketmq.consumer-group", environment.getProperty("pragmatic-ddd.event.rocketmq.consumer-group", "{app}_consumer"));
        source.put("pragmatic-ddd.event.rocketmq.retry-times-when-send-failed", environment.getProperty("pragmatic-ddd.event.rocketmq.retry-times-when-send-failed", "3"));
        source.put("pragmatic-ddd.event.rocketmq.send-msg-timeout", environment.getProperty("pragmatic-ddd.event.rocketmq.send-msg-timeout", "3000"));
        source.put("pragmatic-ddd.event.rocketmq.max-reconsume-times", environment.getProperty("pragmatic-ddd.event.rocketmq.max-reconsume-times", "16"));
        return RocketMqProperties.bind(source);
    }

    /** 2. 主题路由：应用级 ConfigurableTopicResolver，全局默认 topic 一处声明 */
    @Bean
    public ITopicResolver topicResolver() {
        return ConfigurableTopicResolver.builder()
                .globalDefaultTopic(DEFAULT_TOPIC)
                .build();
    }

    /** 3. 生产者：派生自统一配置；生命周期由本 Bean 自管（destroyMethod=shutdown） */
    @Bean(destroyMethod = "shutdown")
    public DefaultMQProducer rocketMqProducer(RocketMqProperties config) {
        DefaultMQProducer producer = new DefaultMQProducer(config.getProducerGroup());
        producer.setNamesrvAddr(config.getNameServer());
        producer.setRetryTimesWhenSendFailed(config.getRetryTimesWhenSendFailed());
        producer.setSendMsgTimeout(config.getSendMsgTimeout());
        return producer;
    }

    /** 4. 事件管理器：builder 装配，仅构造不 start，启动延后到 ApplicationRunner */
    @Bean(destroyMethod = "shutdown")
    public IEventManager eventManager(RocketMqProperties config,
                                      ITopicResolver topicResolver,
                                      DefaultMQProducer producer) {
        return RocketMqEventManager.builder()
                .config(config)
                .topicResolver(topicResolver)
                .serializer(new Fastjson2EventSerializer())
                .producer(producer)
                .build();
    }

    /** 5. 应用就绪后再启动事件管理器（Consumer 订阅 + 通道收发） */
    @Bean
    public ApplicationRunner startRocketMqOnReady(IEventManager eventManager) {
        return (ApplicationArguments args) -> eventManager.start();
    }
}
```

> 示例（order-example）是单上下文应用，其 `orderTopicResolver` / `orderEventManager` / `order_example_producer` 命名即该应用的 `{app}*` 命名；多聚合应用应使用不带聚合前缀的通用 Bean 名，并把配置放在应用级共享位置。

### 2.3 关键设计点

- **`rocketMqProperties` 是入口**：`RocketMqProperties.bind(source)` 按 `pragmatic-ddd.event.rocketmq` 前缀把配置源映射成强类型对象；上线只需在 `application.yml` 覆盖 `pragmatic-ddd.event.rocketmq.name-server` 等即可。
- **Producer 可以不声明**：`RocketMqEventManager` 未注入 `producer` 时按 `RocketMqProperties` 自建并单实例复用（此时 `name-server` 必须配）；外部注入则管理器识别为 externalProducer，只构造不重复回收。
- **两选一**：用 `pragmatic-ddd-spring-boot` 时本节整段由 `DddRocketMqAutoConfiguration` 代劳（见文首提示），**不要**再手工声明 `IEventManager` / `RocketMqProperties`——默认实现带 `@ConditionalOnMissingBean`，手写会静默覆盖默认装配。
- **事件管理器受控启停**：构造 Bean 只 `build` 不 start，启动延后到 `ApplicationRunner`（所有 Bean 就绪、`start()` 才真正拉起 Producer/Consumer 收发）；若漏掉 start，Consumer 不会订阅、无消费。`RocketMqEventManager.builder()` 必填 `config` 与 `topicResolver`，`serializer` / `producer` / `orderManager` / `metrics` 可选。

## 3. 主题路由：应用级 ConfigurableTopicResolver

`ConfigurableTopicResolver` 是**应用级路由表**：全局默认 topic 一处声明，后续按事件 / 订阅者分流只扩展 builder，不手写 `ITopicResolver` 实现。

```java
// 按事件分流：批量 + 精确覆盖
ConfigurableTopicResolver.builder()
        .globalDefaultTopic("data_sync_event")
        // 批量：一行把同一 topic 的一组事件登记完
        .eventTopics("order_lifecycle",
                OrderPaidEvent.class,
                OrderShippedEvent.class,
                OrderCancelledEvent.class)
        // 精确：单事件覆盖批量分组
        .eventTopic(OrderShippedEvent.class, "order_shipping")
        .build();

// 按订阅者分流：同一事件对某订阅者走独立 topic
ConfigurableTopicResolver.builder()
        .globalDefaultTopic("data_sync_event")
        .subscriberTopic("OrderPaidEvent", "inventory", "inventory_topic")
        .build();
```

路由优先级（高 → 低）：

| 级别 | Builder 入口 | 说明 |
| --- | --- | --- |
| P1 订阅者级 | `subscriberTopic(className, subscriber, topic)` | 事件 × 订阅者专属通道 |
| P2 事件级 | `eventTopic(className, topic)` / `eventTopic(Class, topic)` | 单事件精确配置，压过批量 |
| P3 批量分组 | `eventTopics(topic, Class...)` | 一组事件共享 topic，一行登记 |
| P4 全局默认 | `globalDefaultTopic(topic)` | 兜底 |

**约束**：

- 同一事件**不允许**登记到两个不同 topic 的分组，构建即抛 `IllegalStateException`（同 topic 重复登记幂等）。
- 同一事件**允许**同时有分组与精确配置，精确配置胜出（P2 > P3），不算冲突。
- 匹配键是事件**简单类名**，不同包同名事件会互抢配置；批量分组只能用 Builder 登记（属性配置仅支持 `default` / `event` / `subscriber`）。

**启动期诊断**：`initTopics()` 会打一条「事件 → topic」概览（INFO，声明了扇出根的事件带 `[SINGLE_ROOT]` 标记），并打印单根分发拓扑、对空扇出告警；未显式配置而落到全局默认、以及无可用 topic 的事件仍会点名告警（WARN）——漏配不再静默。声明了扇出根的事件还会校验根拓扑与分发 topic，破坏即 fail-fast（见 §4）。诊断仅对 `ConfigurableTopicResolver` 生效，生命周期内只执行一次。

> 所有聚合的事件共用这一个 resolver；新增聚合只需扩展其事件 / 订阅者的 topic 映射，不改基础设施配置。

## 4. 聚合侧接入：只注册订阅

聚合在应用层提供订阅者注册表，把事件类型绑定到订阅者实现，**不触碰 MQ 基础设施配置**：

```java
@Configuration
public class OrderEventSubscriberRegistry {
    public OrderEventSubscriberRegistry(IEventRegistry evtManager,
                                        OrderDataSyncEsProjectionHandle orderDataSyncEsProjectionHandle) {
        evtManager.registerSubscriber("es-projection-on-order-data-sync", OrderDataSyncEvent.class, orderDataSyncEsProjectionHandle);
    }
}
```

事件发到哪个 topic 由应用级 `topicResolver` 决定；订阅登记由各聚合的注册表承担。订阅落地完整说明见 [投影读模型代码落地指南](./projection-design.md)。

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

声明后 `publish(OrderPaidEvent)` 只发一条 `__dispatch__` 分发消息，由消费端扇出到各订阅者；未声明的事件保持原有"每根订阅者一条消息"的行为。`__dispatch__` / `_root_` 是保留别名，业务不得占用。启动期 `initTopics()` 校验扇出拓扑与分发 topic，失败即 fail-fast。完整机制见 [核心：领域事件 §8](../core/domain-events.md)。

## 5. 事件管理器注册

`RocketMqEventManager` 实现 core 端口 `IEventManager`。声明为 `@Bean` 后即可经该端口发布消息；**订阅仍需各聚合的 `{Agg}EventSubscriberRegistry` 显式调 `IEventRegistry.registerSubscriber`（框架不扫描、无自动注册），启动由 `DddStartupLifecycle` 在应用就绪后统一调 `start()`**。它同时承担：

- **发布**：`publish` 经 `sharedProducer.send(...)` 投递（外部注入的 Producer 即本装配的 `rocketMqProducer`）。
- **订阅消费**：`Consumer` 始终由框架内部按 topic 创建（每 topic 独立实例），注册 `MessageListenerConcurrently`，消费异常返回 `RECONSUME_LATER` 兜底最终一致性，重试耗尽进入 `%DLQ%` 死信。

> ⚠️ 不要自建 Consumer：`RocketMqEventManager` 的 Consumer 列表由框架按 `topicResolver` 解析出的 topic 自动创建并 `subscribe(topic, "*")`；订阅登记由各聚合的 `EventSubscriberRegistry` 承担，本 `RocketMQConfig` 不负责订阅绑定。

## 6. 配置项与约定

| 配置键 | 来源 | 建议 | 说明 |
| --- | --- | --- | --- |
| `pragmatic-ddd.event.rocketmq.name-server` | `RocketMqProperties.bind` | 外部化配置 | NameServer 地址（Remoting）；未外部注入 Producer 时必配 |
| `pragmatic-ddd.event.rocketmq.producer-group` | 同上 | `{app}_producer` | 生产者组，**应用级**，不要按聚合拆 |
| `pragmatic-ddd.event.rocketmq.consumer-group` | 同上 | `{app}_consumer` | 消费者组，全局唯一、禁止与 topic 同名 |
| `pragmatic-ddd.event.rocketmq.retry-times-when-send-failed` | 同上 | `3` | 发送失败重试次数 |
| `pragmatic-ddd.event.rocketmq.send-msg-timeout` | 同上 | `3000` | 发送超时（ms） |
| `pragmatic-ddd.event.rocketmq.max-reconsume-times` | 同上 | `16` | 消费最大重试次数，到顶进死信 |

topic 由应用级 `ConfigurableTopicResolver` 解析（默认 `data_sync_event`），不在此表。

## 7. ⚠️ 约束清单

- **禁止硬编码连接地址**：`name-server` 必须经 `environment.getProperty` / 配置源注入，不得写死生产地址到代码。
- **`eventManager` 必须应用就绪后再 `start()`**：手工装配时用 `ApplicationRunner` 触发；用 starter 时由 `DddStartupLifecycle` 统一触发，勿重复 `start()`。漏掉 start，Consumer 不会订阅、事件无人消费。
- **序列化器只用 `io.pragmatic.ddd.rocketmq.Fastjson2EventSerializer`**：Outbox 的 `Relay` 反序列化重发与 `RocketMqEventManager` 共用同一 `IEventSerializer` 端口；两套实现导致格式不一致、重发失败。
- **`consumer-group` 禁止与 topic 同名**：否则 rebalance 抢队列，消费错乱。
- **同一消费组只允许一个 Consumer 订阅全部 topic**：框架按此模型创建消费通道；禁止按 topic 拆分同组 Consumer——Remoting 会因同组重复注册启动失败，gRPC 会造成订阅关系不一致、部分队列无人消费。topic 分流只扩展 `ConfigurableTopicResolver`，不要改消费通道的创建方式。
- **Producer 生命周期只能一处回收**：自建时由管理器随 `shutdown` 回收，外注入时交 `@Bean(destroyMethod="shutdown")` 并用 `externalProducer` 守卫跳过；不要在业务里再 `producer.shutdown()`。
- **`ITopicResolver` 必须自备**：starter 不提供该 Bean（领域知识），缺位时 `DddRocketMqAutoConfiguration` 的 `@ConditionalOnBean` 静默跳过，事件总线整块不装配且启动不报错。
- **`registerFanoutRoot` 必须在首个订阅者之前**：且只作用于声明过的事件；重复调用幂等。这是注册期改写依赖边的要求，事后补声明会抛 `IllegalStateException`。
- **扇出根的分发 topic 必须可解析**：`initTopics()` 校验根拓扑（恰为 `__dispatch__`）与 `resolveForType` 结果，任一不满足即 fail-fast；无业务后继会输出空扇出告警。

## 8. 常见反模式

| 反模式 | 后果 | 正确做法 |
| --- | --- | --- |
| **按聚合复制一套 RocketMQConfig** | 多连接、多 producer/consumer group、topic 规则分散 | 应用级一次装配，全聚合共用 |
| **producer/consumer group 按聚合命名** | 消息中间件连接数爆炸、运维混乱 | 应用级 `{app}_producer` / `{app}_consumer` |
| 手写 `ITopicResolver` 实现 | 重复造轮子、topic 规则分散 | 用 `ConfigurableTopicResolver.builder().globalDefaultTopic(...)` 扩展 |
| 用 starter 时仍手工声明 `IEventManager` / `RocketMqProperties` | 覆盖 `@ConditionalOnMissingBean` 默认装配，丢掉 `destroyMethod=shutdown` 与就绪启动 | 交给 `DddRocketMqAutoConfiguration`，只提供 `ITopicResolver` |
| 漏掉应用就绪后 `start()` | Consumer 不订阅、事件堆积 | `@Bean(destroyMethod="shutdown")` 构造 + `ApplicationRunner` 调用 `start()` |
| `.serializer(...)` 自己 new 一个 `Fastjson2EventSerializer` 类 | 与 Outbox Relay 端口不一致、重发失败 | 复用 `io.pragmatic.ddd.rocketmq.Fastjson2EventSerializer` |
| `consumer-group` 写成与 topic 同名 | rebalance 抢队列、消费丢失 | 消费组与汇聚 topic 区分命名 |
| 按 topic 拆分同消费组的 Consumer | Remoting 同组重复注册启动失败；gRPC 订阅关系不一致、部分队列无人消费 | 每个消费组一个 Consumer 订阅全部 topic（框架默认行为），topic 分流只改 `ConfigurableTopicResolver` |
| 业务代码里手动 `producer.shutdown()` | 管理器 `externalProducer` 守卫下二次关闭或提前关闭 | Producer 生命周期交 `@Bean(destroyMethod="shutdown")` |
| 把 `name-server` 写死生产地址 | 环境切换需改代码、易误提交 | 经 `environment.getProperty` 注入，yml 覆盖 |
| 在第一个订阅者之后才声明扇出根 | 启动期 `IllegalStateException` | `registerFanoutRoot` 放到该事件所有订阅者之前 |
| 业务订阅者用 `__dispatch__` / `_root_` 作别名 | 与框架分发节点 / 虚拟根冲突，注册即报错 | 保留别名仅供框架内部使用 |

## 下一步

- [事件管理器装配与选择](./event-manager-config.md)：`IEventManager` 二选一装配原则与本地线程池实现
- [Outbox 链路装配](./outbox-config.md)：事务性发件箱与 `IEventSerializer` 共用端口
- [事件建模指南](./event-modeling.md)：事件携带聚合标识与判断所需值、判断直接用与写入回源分级、`buildEvent` 工厂的建模规范
- [投影读模型代码落地指南](./projection-design.md)：事件订阅落地（`OrderEventSubscriberRegistry`）
- [聚合目录落地骨架](./aggregate-structure.md)：应用级配置与聚合级配置的位置划分
- [核心：领域事件](../core/domain-events.md)：`IEventManager` / `ITopicResolver` 端口

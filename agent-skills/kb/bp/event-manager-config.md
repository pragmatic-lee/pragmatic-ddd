# BP 卡：事件管理器装配与选择（event-manager-config）

> 源：`documentation/best-practices/event-manager-config.md` · 派生时间：2026-12-19（三实现互斥、补 Kafka 对比） · 框架版本：3.1.0-SNAPSHOT
> **版本边界**：`registerFanoutRoot` 自 `3.0.0` 起可用（`v3.0.0` 已发布）；`2.2.0` 坐标下不可用。

## 1. 本质与定位

`IEventManager` 是事件发布、注册与生命周期的**端口**（core `event.spi`），组合 `IEventPublisher`/`IEventRegistry`/`IEventLifecycle`。框架提供三种实现，装配时**互斥启用其一**：

- `RocketMqEventManager`（rocketmq 模块）：分布式，经 RocketMQ broker 收发。
- `KafkaEventManager`（kafka 模块）：分布式，经 Kafka 收发（重试 / 死信 / 延迟 topic 策略）。
- `ThreadPoolEventManager`（core `event.local` 包）：本地进程内，线程池异步。

装配原则一句话：**一个应用装配一个 `IEventManager` Bean**；同时引入多个模块时按启动条件启用其一（Spring Boot Starter 下由 `pragmatic-ddd.event.bus` 互斥切换）。事件管理器**应用级**、全聚合共享，不按聚合复制。

## 2. 三种实现对比

| 维度 | `RocketMqEventManager` | `KafkaEventManager` | `ThreadPoolEventManager` |
| --- | --- | --- | --- |
| 部署 | 需 RocketMQ broker | 需 Kafka | 纯进程内，无外部依赖 |
| 投递 | 跨实例/跨模块可靠 | 跨实例/跨模块可靠 | 仅本进程，异步线程池 |
| 持久化 | broker 持久化，至少一次 | broker 持久化，至少一次 | **纯内存，进程崩溃丢事件** |
| 重试/死信 | 支持 `RECONSUME`/`%DLQ%` | 支持重试/死信/延迟 topic | 进程内重试，崩溃即丢 |
| 单根分发 `registerFanoutRoot` | 生效：写路径压缩为 1 条分发消息，消费端扇出 | 生效（同 MQ 实现） | no-op + WARN：仍对每个根订阅者投递 |
| 适用 | 多实例、关键链路、跨模块 | 多实例、关键链路、跨模块 | 单实例、本地开发、可容忍丢失 |

选择依据：需要跨实例/跨模块可靠投递 → `RocketMqEventManager` 或 `KafkaEventManager`（按团队选型二选一）；仅进程内异步、可容忍崩溃丢失 → `ThreadPoolEventManager`。

> ⚠️ **数据丢失风险**：`ThreadPoolEventManager` 基于内存队列（`LinkedBlockingQueue` + `ScheduledThreadPoolExecutor`），进程崩溃/停机时队列中未消费与在途事件全部丢失。不用它做关键业务跨模块可靠投递。

## 3. ThreadPoolEventManager 装配（本地选项）

```java
@Bean
public IEventManager eventManager(LocalEventManagerConfig config) {
    return new ThreadPoolEventManager(config, new SubscriberOrderManager());
}

@Bean
public LocalEventManagerConfig localEventManagerConfig(Environment environment) {
    MapConfigurationSource source = new MapConfigurationSource();
    source.put("event.local.core-pool-size", environment.getProperty("event.local.core-pool-size", "4"));
    source.put("event.local.max-pool-size", environment.getProperty("event.local.max-pool-size", "8"));
    source.put("event.local.queue-capacity", environment.getProperty("event.local.queue-capacity", "1000"));
    // 其余 event.local.* 键同理
    return LocalEventManagerConfig.bind(source);
}
```

配置键（`event.local` 前缀）：`scheduler-threads` / `core-pool-size` / `max-pool-size` / `queue-capacity` / `keep-alive-seconds` / `delivery-delay-ms` / `max-retry-times` / `retry-delay-ms`。`delivery-delay-ms` 控延时事件投递延迟；`max-retry-times`/`retry-delay-ms` 控进程内失败重试（均进程内保证，崩溃即失效）。

## 4. RocketMQ / Kafka 装配

分别见 `rocketmq-config.md` / `kafka-config.md`（应用级一次装配、全聚合共享）。

## 5. 常见反模式

| 反模式 | 正确做法 |
| --- | --- |
| 业务代码同时注入 RocketMQ 与 ThreadPool 等多个事件管理器 | 互斥启用其一，一个 `IEventManager` Bean |
| 关键业务用 ThreadPool 做跨模块可靠投递 | 用 RocketMQ(+Outbox)/Kafka |
| RocketMQ 与 Kafka 同时装配且不设互斥开关 | 靠 `pragmatic-ddd.event.bus` 互斥切换，只启用一个 `IEventManager` |
| 每个聚合各配一个事件管理器 | 应用级一个 |
| 选了 ThreadPool 却期待至少一次投递 | 接受丢失，或换 RocketMQ/Kafka |

## 6. 被读于

S3 `ddd-infra-config`、S5 `ddd-aggregate-extend`、S7 `ddd-code-review`。

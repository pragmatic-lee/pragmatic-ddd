# BP 卡：Outbox 链路装配（outbox-config）

> 源：`documentation/best-practices/outbox-config.md` · 派生时间：2026-12-19（序列化器按总线路由、eager 线程池必须用有界池而非 `newCachedThreadPool()`） · 框架版本：3.1.0-SNAPSHOT

## 1. 本质与边界

`OutboxConfig` 是**纯装配类**，把框架提供的五个协作者组装成 Spring Bean；不写 SQL、不写 `@Transactional`、不持有 Mapper 接口。

| Bean | 类型 | 作用 |
| --- | --- | --- |
| `TransactionOperations` | `io.pragmatic.ddd.application.spi.TransactionOperations` | 聚合写 + outbox 写绑同一 DB 事务 |
| `IEventSerializer` | `io.pragmatic.ddd.event.spi.IEventSerializer` | 事件序列化；必须与所选事件总线共用同一实现（Relay 反序列化重发共用） |
| `IOutboxStore` | `io.pragmatic.ddd.application.outbox.spi.IOutboxStore` | outbox 行落库与认领 |
| `EagerOutboxPublisher` | `io.pragmatic.ddd.application.outbox.EagerOutboxPublisher` | 提交后主动推送（快路径） |
| `OutboxRelay` | `io.pragmatic.ddd.application.outbox.OutboxRelay` | 周期兜底轮询（慢路径） |

> ⚠️ **前置条件**：Outbox 的 SQL 在 `io/pragmatic/ddd/mybatis/outbox/OutboxMapper.xml`，starter 不自动加载；必须纳入 `SqlSessionFactory` 扫描并建 `outbox_message` 表（脚本 `io/pragmatic/ddd/mybatis/outbox/schema/outbox-schema-mysql.sql`）。缺任一项运行期报 `Mapped Statements collection does not contain value for ...`。PostgreSQL 场景的方言 XML、`databaseId`、建表脚本与参数绑定见 `postgresql-config.md`。

## 2. 命名与包结构

五个 Bean 为跨聚合**通用**装配；`SpringTransactionOperations` / `SpringOutboxStatementExecutor` 同层。**用 starter 时本段整段由 `DddOutboxAutoConfiguration` / `DddTransactionAutoConfiguration` 代劳，勿手写**（默认实现带 `@ConditionalOnMissingBean`，手写会静默覆盖）。

## 3. 落地顺序（五个 Bean）

```text
PlatformTransactionManager ─┐
                            ├─► TransactionOperations
SqlSessionTemplate ─────────┘
        │
        ├─► SpringOutboxStatementExecutor ─► IOutboxStore
        │
IEventSerializer (rocketmq 自带) ─┐
                                ├─► EagerOutboxPublisher ─┐
IOutboxStore ────────────────────┘                        ├─► OutboxRelay
IEventManager (RocketMQ) ─────────────────────────────────┘
```

### 3.1~3.5 关键约束

```java
@Bean
public TransactionOperations transactionOperations(PlatformTransactionManager tm) {
    return new SpringTransactionOperations(tm);   // 框架类（springboot.bridge），starter 下自动产出
}

@Bean
public IEventSerializer eventSerializer() {
    return new Fastjson2EventSerializer();   // ⚠️ 与所选总线共用同一实现：RocketMQ → Fastjson2EventSerializer；Kafka → KafkaEventSerializer（不可跨模块混用）
}

@Bean
public IOutboxStore outboxStore(SqlSessionTemplate tpl, TransactionOperations txOps) {
    IOutboxStatementExecutor executor = new SpringOutboxStatementExecutor(tpl);
    return new MybatisOutboxStore(executor, txOps);
}

@Bean
public EagerOutboxPublisher eagerOutboxPublisher(IOutboxStore store, IEventManager mgr) {
    ExecutorService pool = Executors.newFixedThreadPool(4);   // ⚠️ 必须有界线程池
    return new EagerOutboxPublisher(store, mgr, pool);
}

@Bean
public OutboxRelay outboxRelay(IOutboxStore store, IEventManager mgr, IEventSerializer ser) {
    ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();  // ⚠️ 必须单线程
    return new OutboxRelay(store, mgr, ser, scheduler, OutboxRelayConfig.defaultConfig());
}

@Bean
public ApplicationRunner startOutboxRelayOnReady(OutboxRelay relay) {
    return args -> relay.start();   // ⚠️ 应用就绪后再 start，不在 initMethod 启动
}
```

- **序列化器**：必须与所选事件总线共用同一 `IEventSerializer` 实现——RocketMQ 用 `io.pragmatic.ddd.rocketmq.Fastjson2EventSerializer`；Kafka 用 `io.pragmatic.ddd.kafka.KafkaEventSerializer`（不可跨模块混用）；`OutboxRelay` 反序列化重发与 `IEventManager` 共用该端口。
- **eager 线程池**：必须是有界线程池（如 `Executors.newFixedThreadPool(n)`，或带固定大小与有界队列的 `ThreadPoolExecutor`；**不要用无界的 `newCachedThreadPool()`**）；溢出任务保持 PENDING 由 `OutboxRelay` 兜底。
- `OutboxRelayConfig.defaultConfig()`：`pollInterval=5min`、`grace=30s`、`batchSize=200`、`maxAttempts=10`；亦 `OutboxRelayConfig.bind(source)`（键 `outbox.poll-interval` 等）。
- `grace` 必须 > eager 推送典型耗时，否则 Relay 与 eager 抢同批导致重复发送。

## 4. 关键机制

- 两条路径互补：eager 快路径（低延迟）+ Relay 慢路径（崩溃/抖动补偿）；都调用同一 `IEventManager.publish`，Relay 靠 `IEventSerializer.deserialize` 还原。
- `markSent` 幂等（`PENDING/PROCESSING → SENT`），重复推送安全；下游仍需自行幂等。
- SQL 与执行器解耦：`SpringOutboxStatementExecutor` 只转发 `statementKey`，SQL 在 XML 按 `OutboxStatements` 实现。

## 5. 常见反模式

| 反模式 | 正确做法 |
| --- | --- |
| 自行 new 另一套 serializer / 跨模块混用 | 与所选事件总线共用同一实现：RocketMQ 用 `Fastjson2EventSerializer`、Kafka 用 `KafkaEventSerializer` |
| `EagerOutboxPublisher` 无界线程池（如 `newCachedThreadPool()`） | `newFixedThreadPool(n)` 或带固定大小与有界队列的 `ThreadPoolExecutor` |
| `OutboxRelay` 多线程调度 | `newSingleThreadScheduledExecutor` |
| `grace` 短于 eager 耗时 | grace > eager P95 耗时 |
| SQL/`@Transactional` 写进 `OutboxConfig` | SQL 放 XML，事务走 `TransactionOperations` |

## 6. 被读于

S3 `ddd-infra-config`、S5 `ddd-aggregate-extend`、S7 `ddd-code-review`。

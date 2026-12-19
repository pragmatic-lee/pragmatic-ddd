# BP 卡：事件订阅领域服务落地模式（event-subscriber-pattern）

> 源：`documentation/best-practices/event-subscriber-pattern.md` · 派生时间：2026-12-19（补事件值分级、别名常量类与全局唯一、物化版本 `源.sync` / `aggregate.getOldVersion()`、依赖实现落位） · 框架版本：3.1.0-SNAPSHOT
> **版本边界**：`registerFanoutRoot` 自 `3.0.0` 起可用（`v3.0.0` 已发布）；`2.2.0` 坐标下不可用。

## 1. 本质与定位

`EVENT_SUBSCRIBER` 是四类领域服务中唯一**由事件总线驱动**的一类：领域层声明"某事件后做什么"，应用层实现，装配期显式注册到 `IEventRegistry`。

- 三层角色：①订阅契约（领域层 `service/`，仅接口）②订阅者实现（应用层 `service/`，`handleEvent` 编排）③订阅注册表（应用层 `subscriber/`，绑定）④基础设施：跨应用边界依赖的 `IDependency` 实现（防腐适配器）、投影器 / 物化器等被调用的构件；同应用内聚合的 `IDependency` 实现在应用层。
- 端口关系：`IEventSubscriberService<T> extends IDomainService, IHandle<T>`；`IHandle<T>.handleEvent(T)`；`IEventRegistry.registerSubscriber(...)` 6 重载 + `registerFanoutRoot(Class<T>)`；`IEventManager extends IEventPublisher, IEventRegistry, IEventLifecycle`。
- 边界：订阅者只依赖 `IHandle<T>` + 领域依赖端口，不出现 MQ / ES / Redis 客户端；不在 `handleEvent` 内同步编排多个聚合写。

## 2. 命名与包结构

```text
domain/{agg}/
├── event/      OrderPaidEvent（业务事件，buildEvent 工厂）/ OrderDataSyncEvent（继承 BaseDataSyncEvent，upsert/purge 工厂）
├── dependency/ 外部依赖端口（ISmsDependency / IUserPointsDependency）
├── projection/ 投影视图 + 目标常量（读模型型订阅者用）
└── service/    订阅契约接口（仅接口，带 @DomainService）
application/{agg}/
├── dependency/ 同应用内其他聚合的 IDependency 实现（UserDependencyAdapter 等，桥接对方应用服务）
├── service/    OrderPaidSmsNotifyHandle 等（@Component，接口名去 I）
└── subscriber/ OrderEventSubscriberRegistry（事件 → 订阅者绑定）
infrastructure/dependency/{agg}/   SmsDependencyAdapter 等（跨应用边界的 IDependency 实现）
infrastructure/persistent/{agg}/projection/  Projector / Source
```

| 元素 | 格式 | 示例 |
| --- | --- | --- |
| 事件类 | `{聚合}{动作}Event` | `OrderPaidEvent` |
| 契约接口 | `I{事件}{业务意图}Handle` | `IOrderPaidSmsNotifyHandle` |
| 实现 | 接口名去 `I` | `OrderPaidSmsNotifyHandle` |
| 注册表 | `{聚合}EventSubscriberRegistry` | `OrderEventSubscriberRegistry` |
| 别名 | kebab-case `{动作}-on-{触发事件}`，项目规范要求全局唯一、收口常量类 | `sms-notify-on-order-paid`（`sms-notify-on-order-paid` / `es-projection-on-order-data-sync`） |

> 接口名必须体现业务意图（发短信/发积分/投影到 ES），不得用 `Handler`/`Processor`/`Listener` 占位；`Handle` 作为后缀是允许且推荐的。
>
> **别名一律收口为常量类**（如 `EventSubscriberAliases`，不写字面量），项目规范要求全局唯一（框架技术上按事件判唯一，跨事件同名虽允许但排查路由时无法定位）。

> ⚠️ **订阅绑定同聚合**：注册表只登记**本聚合** `domain/{agg}/event/` 的事件、实现只来自**本聚合** `application/{agg}/service/`；不得登记其它聚合的事件或实现。`subscriber/` 只放 `{聚合}EventSubscriberRegistry`，`IHandle` 实现不放这里。
> 判定：逐行看 `registerSubscriber(别名, XxxEvent.class, 实现)` 的事件包与实现包是否都在本聚合。

## 3. 落地方式（核心）

1. **事件**：业务事件携带**聚合标识 + 订阅方判断所需的值**（如支付时刻、金额、状态；阈值 / 分支判断直接用、不必回源），**不携带整份业务快照**，写入聚合 / 物化副本仍需回源取最新值；`buildEvent(聚合)` 工厂，`operationCode`/`version` 由 `collectEvent` 回填；**数据同步事件**统一 `extends BaseDataSyncEvent`，只带聚合标识 + 同步动作，工厂为 `upsert(聚合)` / `purge(聚合)`。
2. **契约**：`@DomainService(category = EVENT_SUBSCRIBER, targetName = "<事件类名>", description = "...")`，`extends IDomainService, IHandle<XxxEvent>`，接口内不写实现。
3. **实现**：两类形态（外部联动 / 读模型副本物化）：
   - 形态 A 外部联动：**判断用事件值、写入才回源**（阈值 / 分支判断直接用事件值，如积分点数用 `event.getAmount()`；写入聚合 / 物化副本 / 对外展示当前状态前先 `findById` 取权威状态）；对外部系统或另一个聚合的写一律经 `IDependency` 端口，不直接触碰对方仓储 / 应用服务、不出现 HTTP 客户端 / 第三方 SDK；空值 / 非法 `return` 短路；外部副作用带幂等键（`bizId` = 聚合标识）。
   - 形态 B 读模型物化：一个副本一个订阅者（ES/Redis 平级）；**先按 `event.getDataSyncAction()` 分流**（`PURGE` → `源.purge(id)`；`UPSERT` → `findById` → `源.sync(aggregate)`，聚合为 `null` 转 `源.purge(id)`）；**物化版本由 `源.sync(aggregate)` 以 `aggregate.getOldVersion()` 写入**（订阅者 `findById` 拿到的是刚持久化后的聚合，其 `oldVersion` 即本次新版本，与 `event.getVersion()` 同源；不要用 save 前旧聚合实例的 `oldVersion`）。
4. **注册**：`{聚合}EventSubscriberRegistry` 在 `@Configuration` 构造期 `registerSubscriber(别名, 事件.class, 实现)`，注入 `IEventRegistry`（即 `eventManager` Bean）；别名形式 `{动作}-on-{触发事件}`（如 `es-projection-on-order-data-sync` / `redis-cache-on-order-data-sync`），收口为常量类（如 `EventSubscriberAliases`，不写字面量）。
   - **写另一个聚合**：统一在领域层声明 `IDependency` 端口（`@ExternalDependency` + `IDependency`），订阅者只注入端口；同应用内聚合的实现在应用层桥接对方应用服务（`{目标}DependencyAdapter`），外部系统的防腐适配器在基础设施层（见 `dependency-declaration.md`）。

### 3.5 单根分发（扇出根）

同一事件挂多个**平级**订阅者、且需要发布端只写 1 条 MQ 消息时，在该事件**第一个** `registerSubscriber` 之前声明：

```java
evtManager.registerFanoutRoot(OrderPaidEvent.class);
evtManager.registerSubscriber("sms-notify-on-order-paid", OrderPaidEvent.class, smsNotifyHandle);
evtManager.registerSubscriber("points-grant-on-order-paid", OrderPaidEvent.class, pointsGrantHandle);
```

| 规则 | 说明 |
| --- | --- |
| 位置 | 必须早于该事件第一个订阅者，否则抛 `IllegalStateException`；重复调用幂等 |
| 粒度 | 按事件声明，不影响同一注册表里的其它事件 |
| 顺序 / 条件 / 策略 | 扇出后逐订阅者照常生效（`dependSubscriber`、`IExecuteCondition`、`DeliveryPolicy`） |
| 实现边界 | 仅 MQ 管理器生效（`RocketMqEventManager` / `KafkaEventManager`）；`ThreadPoolEventManager` 为 no-op + WARN |
| 保留别名 | `_root_` / `__dispatch__` 业务不得占用，违反抛 `IllegalArgumentException` |
| 启动校验 | `initTopics()`（由 `start()` 触发）校验根拓扑与分发 topic，破坏即 fail-fast；无业务后继输出空扇出告警 |

## 4. 关键机制与避坑

| 约束 | 正确做法 |
| --- | --- |
| 框架**不扫描** `@Component` 的 `IHandle` | 必须经 `registerSubscriber` 显式注册，否则事件无人消费且无提示 |
| 判断用事件值、写入回源聚合 | 阈值 / 路由 / 分支判断直接用事件携带的值（不必回源）；写入聚合 / 物化副本 / 对外展示当前状态前必须 `findById` 回源；禁止把事件载荷当权威状态直接写入，禁止携带整份业务快照 |
| 事件类名即路由 key（简单类名） | 不同包下不得定义同名事件类；`registerSubscriber` 的 `Class<T>` 须与 `IHandle<T>` 的 `T` 一致 |
| 别名项目规范全局唯一 | 框架按事件判唯一（同一事件下重复别名抛 `IllegalArgumentException`）；项目规范要求全局唯一（`{动作}-on-{触发事件}`、常量类收口） |
| 写另一个聚合走端口 | 统一经 `IDependency` 端口；同应用内聚合实现在应用层桥接对方应用服务，外部系统防腐适配器在基础设施层；不直接注入对方仓储 / 应用服务 |
| 两重条件异常即 SKIP | `IExecuteCondition` 抛异常被 `AbstractEventManager` 捕获当 SKIP，不中断分发 |
| 严格顺序用 `dependSubscriber` | 不要依赖注册顺序（不构成顺序保证）；成环注册抛 `IllegalStateException` |
| 无源登记表 | 不存在「源 id → 实例」反查；订阅者直接持有目标源调 `源.sync`，`Missing Bean` 启动期失败 |
| `handleEvent` 不吞异常 | 基础设施异常上抛交重试/死信；仅业务「无需处理」用 `if` 短路 |
| 物化版本口径 | 订阅者 `findById` 后经 `源.sync(aggregate)`，由其 `oldVersion`（= 本次新版本，与 `event.getVersion()` 同源）物化；不要用 save 前旧聚合实例的 `oldVersion` |
| 同步事件动作必须分流 | 先判 `getDataSyncAction()`：`PURGE` 直接 `源.purge(id)`，不得照常 `findById → sync` |
| 同步事件聚合缺失 | 转 `源.purge(id)`（物理删后的补偿消息），不静默 `return` |
| 幂等键 | MQ 重投会重复触发，外部副作用用聚合标识作 `bizId` |
| `start()` 必须调 | RocketMQ 场景漏 `eventManager.start()` 则 Consumer 不订阅 |
| 扇出根声明位置 | 必须在该事件第一个 `registerSubscriber` 之前；事后补声明抛 `IllegalStateException` |
| 本地管理器不验证扇出 | `ThreadPoolEventManager` 对 `registerFanoutRoot` 为 no-op + WARN，扇出行为只在 MQ 管理器成立 |

## 5. 常见反模式

| 反模式 | 正确做法 |
| --- | --- |
| 以为 `@Component` 会被自动扫描注册 | 在注册表显式 `registerSubscriber` |
| 事件携带整份业务快照 | 只带判断所需的少量值；写入 / 物化前 `findById` 回源取最新值 |
| 同步事件不分动作直接 `sync` | 先判 `getDataSyncAction()`：`PURGE` → `源.purge(id)` |
| 同步事件聚合查不到静默 `return` | 转 `源.purge(id)` |
| 业务方法里手工发 `PURGE` | `PURGE` 只由 `triggerDataSyncHook` 删除路径产生 |
| 同步事件上带索引名 / key 前缀 | 一个聚合一个同步事件，存储事实归订阅者 |
| 一个契约 `instanceof` 分支处理多事件 | 一个契约一个事件类型 |
| 一个订阅者塞多个不相关动作 | 按业务意图拆分、别名独立注册 |
| 订阅者直接注入第三方 SDK / HTTP 客户端或直接注入对方仓储 / 应用服务 | 抽 `IDependency` 端口（外部系统适配器放基础设施层；同应用内聚合桥接放应用层） |
| 依赖注册顺序保证执行顺序 | 用 `dependSubscriber` 显式声明 |
| `handleEvent` try-catch 静默返回 | 基础设施异常上抛；仅业务短路用 `if` |
| 不标 `@DomainService`/`category` 错 | 标 `EVENT_SUBSCRIBER`，`targetName` 填事件类名 |
| 不同包同名事件类 | 事件类名全局唯一 |
| 物化时用 save 前旧聚合实例的 `oldVersion`（未重新 `findById`） | 订阅者 `findById` 后经 `源.sync(order)`，由其 `oldVersion`（= 本次新版本）物化 |
| 外部副作用不带幂等键 | 用聚合标识作 `bizId` |
| 订阅者内同步编排多聚合写 | 写编排放应用服务 |
| `IHandle` 实现放 `subscriber/` | 实现留 `service/`；`subscriber/` 只放 `{聚合}EventSubscriberRegistry` |
| 把别聚合的事件/实现登记进本聚合注册表 | 注册表只登记本聚合 `domain/{agg}/event/` 事件与本聚合 `service/` 实现 |
| 在第一个订阅者之后才调 `registerFanoutRoot` | 启动即 `IllegalStateException`；把调用放到该事件所有订阅者之前 |
| 业务订阅者用 `_root_` / `__dispatch__` 作别名 | 与框架保留别名冲突；用 kebab-case 业务语义别名 |
| 订阅别名写字面量 / 跨事件重名 | 常量类收口（如 `EventSubscriberAliases`），`{动作}-on-{触发事件}`，全局唯一 |
| 给无订阅者的事件声明扇出根 | 每次发布白发一条分发消息；补回订阅者或删除声明 |
| 在本地管理器上验证扇出根 | 本地为 no-op + WARN；用 MQ 实现验证 |

## 6. 被读于

S5 `ddd-aggregate-extend`、S7 `ddd-code-review`、咨询（订阅者/事件分发）。

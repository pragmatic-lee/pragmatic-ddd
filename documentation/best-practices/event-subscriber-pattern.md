# 事件订阅领域服务落地模式

> 事件订阅领域服务（`EVENT_SUBSCRIBER`）是四类领域服务中唯一**由事件总线驱动**的一类：领域层声明"某事件发生之后执行什么业务动作"，应用层提供实现，装配期显式注册到 `IEventRegistry`。
> 前置阅读：[事件建模指南](./event-modeling.md) · [领域服务落地模式](./domain-service.md)。
> 下文以订单（`Order`）的支付事件与数据同步事件为示例贯穿全文；其他模块套用时，把 `Order` 换成目标聚合、把 `Sms` / `Points` / `Es` / `Redis` 换成目标动作或目标存储即可。

## 1. 本质与定位

事件订阅领域服务由**三层角色**构成，并由应用层的一张注册表完成绑定：

| 角色 | 所在层 | 职责 |
| --- | --- | --- |
| 订阅契约 | 领域层 `domain/{agg}/service/` | 声明"关注哪个事件、要做什么业务动作"，只有接口签名 |
| 订阅者实现 | 应用层 `application/{agg}/service/` | `handleEvent` 的具体编排，可依赖仓储、外部依赖端口、投影构件 |
| 订阅注册表 | 应用层 `application/{agg}/subscriber/` | 把「事件类型 + 订阅者别名 + 订阅者实例」绑定到事件总线 |
| 基础设施 | 基础设施层 | 跨应用边界依赖的 `IDependency` 实现（防腐适配器）、投影器 / 物化器等被调用的构件；同应用内聚合的 `IDependency` 实现在应用层（见 §2.1 包结构） |

框架侧的端口关系：

```text
IDomainService (io.pragmatic.ddd.service)          标记接口，category() 读 @DomainService
  └── IEventSubscriberService<T> (service)         extends IDomainService, IHandle<T>
IHandle<T extends IDomainEvent> (event.spi)        void handleEvent(T)
IEventRegistry (event.spi)                         registerSubscriber(...) × 6 重载 + registerFanoutRoot(...)
  └── IEventManager extends IEventPublisher, IEventRegistry, IEventLifecycle
```

继承 `IEventSubscriberService<T>` 与同时写 `extends IDomainService, IHandle<T>` 是等价的（前者是无方法体的组合接口）；同一个项目内选定一种写法并保持统一。

### 1.1 与写模型、与 MQ 消费者的边界

| 对比项 | 事件订阅领域服务 | 应用服务（写路径） | MQ 消费者 |
| --- | --- | --- | --- |
| 触发源 | 已发布的领域事件 | 外部请求 / 命令 | 中间件投递的报文 |
| 能否编排多个聚合的写操作 | 不在 `handleEvent` 内同步编排 | 可以（工作单元内） | — |
| 依赖形态 | 领域依赖端口（`IDependency`）+ 仓储 | 仓储、领域服务契约 | 客户端 SDK |
| 出现的技术件 | 无（不出现 MQ / ES / Redis 客户端） | 无 | 有（框架内部封装） |

订阅者只依赖 `IHandle<T>` 与领域依赖端口，不出现投递方式（本地线程池 / RocketMQ）与存储类型（ES / Redis）相关的代码：换事件管理器实现或换副本存储时，订阅者与领域契约均不改动。

## 2. 命名与包结构

### 2.1 包结构

```text
domain/order/
├── event/        领域事件（OrderPaidEvent 走 buildEvent；OrderDataSyncEvent 继承 BaseDataSyncEvent，走 upsert / purge 工厂）
├── dependency/   外部依赖端口（ISmsDependency / IUserPointsDependency）
├── projection/   投影视图 + 目标常量（读模型型订阅者用）
└── service/      事件订阅契约（仅接口）
    ├── IOrderPaidSmsNotifyHandle.java
    ├── IOrderPaidPointsGrantHandle.java
    ├── IOrderDataSyncEsProjectionHandle.java
    └── IOrderRedisCacheHandle.java

application/order/
├── dependency/   同应用内其他聚合的 IDependency 实现（UserDependencyAdapter 等，桥接对方应用服务）
├── service/      订阅者实现（@Component，接口名去 I）
    ├── OrderPaidSmsNotifyHandle.java
    ├── OrderPaidPointsGrantHandle.java
    ├── OrderDataSyncEsProjectionHandle.java
    └── OrderRedisCacheHandle.java
└── subscriber/
    └── OrderEventSubscriberRegistry.java       事件类型 → 订阅者绑定

infrastructure/dependency/order/        SmsDependencyAdapter 等（跨应用边界的 IDependency 实现）
infrastructure/persistent/order/projection/  Projector / Source（读模型型订阅者编排的构件）
```

> `IDependency` 实现的落位按依赖目标分：同应用内聚合 → `application/{agg}/dependency/`；跨应用边界（外部系统 / 中间件）→ `infrastructure/dependency/{agg}/`（见 [外部依赖声明落地模式](./dependency-declaration.md) §4.1）。

> ⚠️ **订阅绑定同聚合**：`{聚合}EventSubscriberRegistry` 只登记**本聚合** `domain/{agg}/event/` 下的事件，实现只来自**本聚合** `application/{agg}/service/`；不得把其它聚合的事件或实现登记进本聚合注册表。注册表本身只放绑定行，`IHandle` 实现不放 `subscriber/`。
>
> 判定方法：逐行看 `registerSubscriber(别名, XxxEvent.class, 实现)`——事件类对照本聚合 `domain/{agg}/event/`、实现类对照本聚合 `application/{agg}/service/`，任一越界即违规。

### 2.2 命名规范

| 元素 | 格式 | 示例 |
| --- | --- | --- |
| 领域事件类 | `{聚合}{动作}Event` | `OrderPaidEvent`、`OrderDataSyncEvent` |
| 订阅契约接口 | `I{事件}{业务意图}Handle` | `IOrderPaidSmsNotifyHandle` |
| 订阅者实现 | 接口名去 `I` | `OrderPaidSmsNotifyHandle` |
| 订阅注册表 | `{聚合}EventSubscriberRegistry` | `OrderEventSubscriberRegistry` |
| 订阅者别名 | kebab-case：`{动作}-on-{触发事件}` | `sms-notify-on-order-paid` |
| 别名常量 | 大写 + 下划线，集中在常量类 | `EventSubscriberAliases.SMS_NOTIFY_ON_ORDER_PAID` |
| 外部依赖端口 | `I{目标系统}Dependency extends IDependency` | `ISmsDependency` |

```java
// ✅ 推荐：接口名带业务意图，实现为接口名去 I
public interface IOrderPaidSmsNotifyHandle extends IDomainService, IHandle<OrderPaidEvent> { }
public class OrderPaidSmsNotifyHandle implements IOrderPaidSmsNotifyHandle { }

// ❌ 反模式：用技术占位词命名，接口名不成领域文档
public interface IOrderPaidHandler extends IDomainService, IHandle<OrderPaidEvent> { }
public interface IOrderEventProcessor extends IDomainService, IHandle<OrderPaidEvent> { }
```

> 接口名必须体现业务意图（发短信 / 发积分 / 投影到 ES / 投影到 Redis），不得用 `Handler` / `Processor` / `Listener` 单独占位。接口名本身即领域文档。

## 3. 职责承载

| 承载 | 不承载 |
| --- | --- |
| 一个明确的业务动作（发通知、发积分、物化副本） | 多个不相关动作塞进同一个 `handleEvent` |
| 一个事件类型（`IHandle<T>` 的 `T`） | 在 `handleEvent` 内按事件子类型 `instanceof` 分支 |
| 用事件携带的值做判断 / 阈值 / 路由（不必回源） | 用事件值作为写入聚合 / 物化副本的权威状态 |
| 写入前回源聚合取权威状态（`findById`） | 事件携带整份业务快照 |
| 对另一个聚合的写经领域依赖端口 `IDependency`（同应用内聚合 / 外部系统均如此） | 直接注入第三方 SDK / HTTP 客户端；直接注入对方仓储或应用服务 |
| 读模型副本的物化编排 | 投影映射规则、存储客户端（在基础设施层） |
| 装配期的显式注册绑定 | 自扫描、自注册 |

## 4. 落地方式（核心）

按「事件 → 领域契约 → 应用层实现 → 注册表绑定」的顺序落地。

### 4.1 领域事件：带聚合标识 + 判断所需的值 + 静态工厂

```java
// domain/order/event/OrderDataSyncEvent.java —— 数据同步事件，只带聚合标识 + 同步动作
public class OrderDataSyncEvent extends BaseDataSyncEvent {

    protected OrderDataSyncEvent(String entityId, DataSyncAction action) {
        super(entityId, action);
    }

    protected OrderDataSyncEvent() {
        super();                            // Fastjson2 FieldBased 反序列化入口
    }

    public static OrderDataSyncEvent upsert(Order order) {
        return new OrderDataSyncEvent(order.getEntityId().toString(), DataSyncAction.UPSERT);
    }

    public static OrderDataSyncEvent purge(Order order) {
        return new OrderDataSyncEvent(order.getEntityId().toString(), DataSyncAction.PURGE);
    }
}
```

```java
// domain/order/event/OrderPaidEvent.java —— 业务事件，带少量路由 / 上下文 ID
@Getter
@Setter(AccessLevel.PROTECTED)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OrderPaidEvent extends BaseDomainEvent {

    private LocalDateTime paidAt;
    private BigDecimal amount;

    public OrderPaidEvent(String entityId) {
        super(entityId);
    }

    public static OrderPaidEvent buildEvent(Order order) {
        OrderPaidEvent event = new OrderPaidEvent(order.getEntityId().toString());
        event.setPaidAt(order.getPaidAt());
        event.setAmount(order.getTotalAmount().getAmount());
        return event;
    }
}
```

编写规则：

- **携带聚合标识 + 订阅方判断所需的值**（如支付时刻、金额、状态），订阅方可直接用这些值做阈值 / 分支判断、**不必为此回源**；但**不携带整份业务快照**，写入聚合 / 物化副本的数据仍须回源取最新值（见 [事件建模指南 §3](./event-modeling.md)）。
- 提供 **静态工厂**（业务事件 `buildEvent(聚合根)`、同步事件 `upsert(聚合)` / `purge(聚合)`），把「聚合 → 事件」的取值收口在事件类内部。
- 构造为 `protected` / 无参构造为 `protected`：`@NoArgsConstructor(access = PROTECTED)` 是给反序列化留的入口，业务代码一律走静态工厂。
- `operationCode` / `version` 由框架在 `collectEvent` 时回填，子类不赋值。
- **异构数据同步事件**继承 `BaseDataSyncEvent`（实现 `IDataSyncEvent`），工厂为 `upsert(聚合)` / `purge(聚合)`；`PURGE` 只由 `triggerDataSyncHook` 的删除路径产生，业务方法不得手工发。
- 事件建模的完整规范见 [事件建模指南](./event-modeling.md)。

### 4.2 领域层契约：一行接口 + `@DomainService`

```java
// domain/order/service/IOrderPaidSmsNotifyHandle.java
@DomainService(category = DomainServiceCategory.EVENT_SUBSCRIBER,
        targetName = "OrderPaidEvent",
        description = "订单支付成功后向用户发送短信通知")
public interface IOrderPaidSmsNotifyHandle
        extends IDomainService, IHandle<OrderPaidEvent> {
}
```

```java
// domain/order/service/IOrderDataSyncEsProjectionHandle.java
@DomainService(category = DomainServiceCategory.EVENT_SUBSCRIBER,
        targetName = "OrderDataSyncEvent",
        description = "订单数据同步后投影到 ES")
public interface IOrderDataSyncEsProjectionHandle
        extends IDomainService, IHandle<OrderDataSyncEvent> {
}
```

编写规则：

- **一个契约只订阅一类事件**；同一事件可以有多个订阅者（短信、积分、ES、Redis 各一个），彼此**平级、互不引用**。
- 必须标注 `@DomainService(category = EVENT_SUBSCRIBER, targetName = "<事件类名>", description = "...")`；`targetName` 填被订阅的事件名。
- 继承 `IHandle<T>` 即获得 `void handleEvent(T)`，不在接口里重复声明该方法。
- 接口内**不写任何实现、不加任何方法**；需要参数化的行为属其他三类领域服务。

> ⚠️ **重要约束**：`category()` 的分类**只来自 `@DomainService` 注解**（查找链：实现类 → 所实现接口 → 父类）。不标注则恒返回 `UNKNOWN`，`handleEvent` 的调用不受影响，但依赖分类的扫描 / 校验逻辑无法识别该服务。

### 4.3 应用层实现：两类形态

订阅者实现按业务意图分两类形态。形态 A 结构为**取标识 → 回源聚合 → 空值短路 → 执行动作**；形态 B（读模型物化）额外多一步**先判同步动作**，且聚合缺失不是短路而是转清除。

#### 形态 A：外部系统联动（副作用型）

以订单支付后发短信、发积分为例：

```java
// application/order/service/OrderPaidSmsNotifyHandle.java
@Component
public class OrderPaidSmsNotifyHandle implements IOrderPaidSmsNotifyHandle {

    private final AbstractOrderRepository orderRepository;

    private final IUserDependency userDependency;

    private final ISmsDependency smsDependency;

    public OrderPaidSmsNotifyHandle(
            AbstractOrderRepository orderRepository,
            IUserDependency userDependency,
            ISmsDependency smsDependency) {
        this.orderRepository = orderRepository;
        this.userDependency = userDependency;
        this.smsDependency = smsDependency;
    }

    @Override
    public void handleEvent(OrderPaidEvent event) {
        Long id = Long.valueOf(event.getEntityId());
        Order order = orderRepository.findById(id);
        if (order == null) {
            return;
        }
        Customer customer = order.getCustomer();
        String mobile = userDependency.getUserMobile(customer.getCustomerId().toString());
        if (mobile == null || mobile.isBlank()) {
            return;
        }
        String content = "您的订单 " + order.getEntityId()
                + " 已支付成功，实付金额 " + order.getActualAmount().getAmount() + " 元";
        smsDependency.sendSms(new SmsMessage(mobile, content));
    }
}
```

```java
// application/order/service/OrderPaidPointsGrantHandle.java
@Component
public class OrderPaidPointsGrantHandle implements IOrderPaidPointsGrantHandle {

    private static final int POINTS_PER_YUAN = 1;

    private final AbstractOrderRepository orderRepository;

    private final IUserPointsDependency userPointsDependency;

    public OrderPaidPointsGrantHandle(
            AbstractOrderRepository orderRepository,
            IUserPointsDependency userPointsDependency) {
        this.orderRepository = orderRepository;
        this.userPointsDependency = userPointsDependency;
    }

    @Override
    public void handleEvent(OrderPaidEvent event) {
        Long id = Long.valueOf(event.getEntityId());
        Order order = orderRepository.findById(id);
        if (order == null) {
            return;
        }
        Customer customer = order.getCustomer();
        int points = order.getActualAmount().getAmount().intValue() * POINTS_PER_YUAN;
        if (points <= 0) {
            return;
        }
        // bizId 用聚合标识，供下游做幂等去重
        IncreasePointsCommand command = new IncreasePointsCommand(
                customer.getCustomerId(), points, order.getEntityId().toString());
        userPointsDependency.increasePoints(command);
    }
}
```

编写规则：

- **对另一个聚合的写一律经领域依赖端口**（`IDependency` 子接口 + `@ExternalDependency`），订阅者只注入端口，不直接触碰对方仓储 / 应用服务，也不出现 HTTP 客户端、第三方 SDK。实现位置按目标分：外部系统放基础设施层防腐适配器（如 `SmsDependencyAdapter`）；同应用内其他聚合放应用层，由应用层桥接对方应用服务（见 [外部依赖声明落地模式](./dependency-declaration.md) §4.1）。
- **判断用事件值、写入才回源**：阈值 / 分支判断直接用事件携带的值（如积分点数用 `event.getAmount()`），不必回源；凡要写入聚合 / 物化副本 / 对外展示为当前状态的数据，先 `findById` 取权威状态。
- **每一步空值 / 非法值短路 `return`**：聚合不存在、手机号为空、积分为 0 直接结束，不抛业务异常打断事件分发。
- **外部副作用带幂等键**：MQ 重投会重复触发，发积分这类动作把聚合标识作为 `bizId` 传给下游。

#### 形态 B：读模型副本物化

以订单数据同步后投影到 ES、Redis 为例：

```java
// application/order/service/OrderDataSyncEsProjectionHandle.java
@Component
public class OrderDataSyncEsProjectionHandle implements IOrderDataSyncEsProjectionHandle {

    private final AbstractOrderRepository orderRepository;

    private final OrderEsSource esSource;

    public OrderDataSyncEsProjectionHandle(
            AbstractOrderRepository orderRepository,
            OrderEsSource esSource) {
        this.orderRepository = orderRepository;
        this.esSource = esSource;
    }

    /**
     * 处理订单数据同步事件：PURGE 直接清除副本；UPSERT 加载最新聚合后经「源」投影并物化，
     * 聚合已不存在时（物理删）转为清除副本。
     *
     * @param event 订单数据同步事件
     */
    @Override
    public void handleEvent(OrderDataSyncEvent event) {
        Long id = Long.valueOf(event.getEntityId());
        if (DataSyncAction.PURGE == event.getDataSyncAction()) {
            esSource.purge(id);
            return;
        }
        Order order = orderRepository.findById(id);
        if (order == null) {
            esSource.purge(id);
            return;
        }
        esSource.sync(order);
    }
}
```

```java
// application/order/service/OrderRedisCacheHandle.java —— 同一事件的另一个平级订阅者
@Component
public class OrderRedisCacheHandle implements IOrderRedisCacheHandle {
    // 结构同 OrderDataSyncEsProjectionHandle：先按动作分流，UPSERT → findById → sync，PURGE / 查不到 → purge
}
```

编写规则：

- **一个副本一个订阅者**：ES 与 Redis 是两个平级订阅者，各自驱动自己的 `Source`（写读一体，落在 `projection/replica/` 包），互不引用、互不感知。
- **先按 `event.getDataSyncAction()` 分流**：`PURGE` 直接 `源.purge(id)`，`UPSERT` 才 `findById` 后 `源.sync(order)`；聚合查不到（物理删后的补偿消息）一律转 `源.purge(id)`，不得静默 `return`——否则残留条目只能等对账 `ORPHAN` 兜底。
- **物化版本由 `源.sync(aggregate)` 以 `aggregate.getOldVersion()` 写入**。订阅者 `findById` 拿到的是刚持久化后的聚合，其 `oldVersion` 即本次新版本（等于 `event.getVersion()`，两者同源）；不要用 save 前旧聚合实例的 `oldVersion`（那是改前版本）。
- **编排收敛到 `源.sync(aggregate)`**：订阅者只做 `findById` + `sync` 两件事，project→materialize 的内部四步由源完成；投影映射与存储读写留在基础设施层，订阅者只做装配编排。
- 投影 / 源 / 检索 / 裁剪 / 对账的完整落地见 [投影读模型代码落地指南](./projection-design.md)。

### 4.4 装配绑定：`{聚合}EventSubscriberRegistry`

```java
// application/order/subscriber/OrderEventSubscriberRegistry.java
@Configuration
public class OrderEventSubscriberRegistry {

    public OrderEventSubscriberRegistry(IEventRegistry evtManager,
                                        OrderDataSyncEsProjectionHandle orderDataSyncEsProjectionHandle,
                                        OrderRedisCacheHandle orderRedisCacheHandle,
                                        OrderPaidSmsNotifyHandle orderPaidSmsNotifyHandle,
                                        OrderPaidPointsGrantHandle orderPaidPointsGrantHandle) {

        evtManager.registerSubscriber("es-projection-on-order-data-sync", OrderDataSyncEvent.class, orderDataSyncEsProjectionHandle);
        evtManager.registerSubscriber("redis-cache-on-order-data-sync", OrderDataSyncEvent.class, orderRedisCacheHandle);

        evtManager.registerFanoutRoot(OrderPaidEvent.class);   // 必须早于该事件的第一个订阅者
        evtManager.registerSubscriber("sms-notify-on-order-paid", OrderPaidEvent.class, orderPaidSmsNotifyHandle);
        evtManager.registerSubscriber("points-grant-on-order-paid", OrderPaidEvent.class, orderPaidPointsGrantHandle);
    }
}
```

别名一律收口为**常量类**（不写字面量）：

```java
public final class EventSubscriberAliases {
    public static final String ES_PROJECTION_ON_ORDER_DATA_SYNC = "es-projection-on-order-data-sync";
    public static final String REDIS_CACHE_ON_ORDER_DATA_SYNC = "redis-cache-on-order-data-sync";
    public static final String SMS_NOTIFY_ON_ORDER_PAID = "sms-notify-on-order-paid";
    public static final String POINTS_GRANT_ON_ORDER_PAID = "points-grant-on-order-paid";

    private EventSubscriberAliases() {
    }
}
```

编写规则：

- **注册表只做绑定，不做业务**：一行一条 `registerSubscriber`，不在这里写判断、不在这里拼装参数。
- **注入 `IEventRegistry`**：`IEventManager` 继承 `IEventRegistry`，装配的 `eventManager` Bean 可直接按 `IEventRegistry` 注入。
- **在 `@Configuration` 构造期注册**：Spring 先构造配置类 Bean，再由 `ApplicationRunner` 调 `eventManager.start()`（RocketMQ 场景），注册天然早于消费启动。
- **一个聚合一张注册表**：不建全局注册表，也不按业务动作拆多张。
- 需要顺序保证时用 `dependSubscriber` 重载；需要按内容过滤时用 `IExecuteCondition` 重载（见 §5）。
- 若某事件订阅者多、发布端 MQ 写消息条数需要恒定，用 `registerFanoutRoot(事件类)` 并把调用放在该事件所有 `registerSubscriber` 之前（见 §4.5）。

### 4.5 单根分发（扇出根）：把 N 条写消息压成 1 条

**什么时候用**：同一事件挂了多个**平级**订阅者（如 `OrderPaidEvent` 同时触发短信、积分、广播），且希望发布端只写一条 MQ 消息——例如写路径受 outbox / 发送成本约束，或对"一次事件 = 一条消息"有可观测性要求。

**怎么写**（继续用 `Order` 示例，规则对任意聚合通用）：

```java
// ✅ 推荐：同一事件内，registerFanoutRoot 放在第一个 registerSubscriber 之前
evtManager.registerFanoutRoot(OrderPaidEvent.class);
evtManager.registerSubscriber("sms-notify-on-order-paid", OrderPaidEvent.class, smsNotifyHandle);
evtManager.registerSubscriber("points-grant-on-order-paid", OrderPaidEvent.class, pointsGrantHandle);

// ❌ 反模式：先注册订阅者再声明扇出根 —— 启动期直接抛 IllegalStateException
evtManager.registerSubscriber("sms-notify-on-order-paid", OrderPaidEvent.class, smsNotifyHandle);
evtManager.registerFanoutRoot(OrderPaidEvent.class);
```

**注册后的拓扑**：框架插入一个内部节点 `__dispatch__`，把它作为该事件唯一根订阅者；无真依赖的业务订阅者挂到它下面，发布端只写一条分发消息，消费端再扇出到各订阅者。声明了 `dependSubscriber` 的真依赖链保持原样。

| 规则 | 说明 |
| --- | --- |
| 位置 | `registerFanoutRoot` 必须早于该事件的第一个 `registerSubscriber`；重复调用幂等 |
| 粒度 | 按事件声明，不影响同一注册表里的其它事件（如 `OrderDataSyncEvent` 仍按原样各发各的） |
| 顺序 / 条件 | 依赖链、`IExecuteCondition`、`DeliveryPolicy` 在扇出后逐订阅者照常生效 |
| 实现边界 | 仅 MQ 事件管理器（`RocketMqEventManager` / `KafkaEventManager`）生效；本地 `ThreadPoolEventManager` 为 no-op + WARN |
| 保留别名 | `_root_` 与 `__dispatch__` 为框架保留别名，业务注册即抛 `IllegalArgumentException` |
| 启动校验 | `initTopics()`（由 `start()` 触发）校验扇出根拓扑与分发 topic，破坏即 fail-fast；无业务后继会输出空扇出告警 |

> ⚠️ **重要约束**：不要给 `__dispatch__` 手写 `registerSubscriber`，也不要把业务订阅者命名为 `_root_` / `__dispatch__`——两者都是框架保留别名。启动日志会打印事件 → topic 概览（扇出根事件带 `[SINGLE_ROOT]` 标记）与扇出拓扑，可用它核对实际生效的分发结构。

## 5. 关键机制与避坑

### 5.1 注册是显式的，框架不扫描

> ⚠️ **重要约束**：框架**不扫描** `@Component` 的 `IHandle` 实现，也没有 Spring Boot 自动装配模块做这件事。订阅者必须经 `IEventRegistry.registerSubscriber(...)` 显式注册，否则事件发布后 `handleEvent` 不会被调用，且**没有任何日志或异常提示**。
>
> 判定方法：在注册表里数一遍 `registerSubscriber` 的条数，与订阅者实现类的数量比对。

### 5.2 判断用事件值，写入回源聚合

**按用途分级**，不是一律回源：

- **判断 / 阈值 / 路由**：直接用事件携带的值（如 `amount`、`status`），无需 `findById`。事件值表达"发生当时的事实"，MQ 延迟顶多导致少判 / 多判一次，配合幂等即可。
- **写入 / 物化 / 对外展示当前状态**：必须 `findById` 取聚合根最新值。事件从产生到处理可能跨越任意时长（MQ 积压、延迟投递、消费重试），用当时的值覆盖当前状态才是要防的。

> ⚠️ **重要约束**：禁止把事件载荷当作权威状态直接写入。事件可携带判断所需的少量状态 / 属性值，但不可携带整份业务快照。

### 5.3 事件类名即路由 key

`registerSubscriber` 以 `subscribedToEventType().getSimpleName()` 注册，`publish` 以 `event.getClass().getSimpleName()` 路由。

> ⚠️ **重要约束**：不同包下的两个事件**不得同名**（简单类名相同会串事件，路由到同一订阅者集合）。注册时传入的 `Class<T>` 必须与 `IHandle<T>` 的 `T` 一致，否则编译期通过、运行期永不触发。

### 5.4 别名在同一事件下唯一

订阅者表是两级映射 `Map<事件名, Map<别名, SubscriberInfo>>`，因此：

> ⚠️ **重要约束**：别名唯一性是**按事件**判定的，同一事件下重复注册同一别名抛 `IllegalArgumentException("<alias> is duplication")`。框架技术上跨事件允许同名，但**项目规范要求全局唯一**（按 `{动作}-on-{触发事件}` 命名、用常量类收口）——`IEventManager.allEvents()` 按事件分组返回别名列表，同名别名在排查事件分发与 topic 路由时无法直接定位。

### 5.5 两重条件判定，异常一律视为 SKIP

`IExecuteCondition` 有两条判定：`switchStatus(alias)`（订阅者级开关，可按配置中心动态启停）与 `status(event)`（事件级条件，按内容过滤）。缺省实现返回 `EXECUTE`。

> ⚠️ **重要约束**：条件实现抛任何异常都会被 `AbstractEventManager` 捕获并当作 `SKIP`，**不会上抛、不会中断事件分发**。条件逻辑里的 bug 表现为「订阅者静默不执行」，排查时优先检查条件实现而不是事件发布链路。

### 5.6 顺序、传播与依赖

- `publish(event)` 只触发**根订阅者**（无 `dependSubscriber` 的），依赖订阅者由传播机制按序触发。
- `publish(event, alias)` 只触发指定别名的订阅者；`publish(event, alias, true)` 不再向后传播依赖。
- 依赖登记成环时注册即抛 `IllegalStateException("Cyclic dependency detected: ...")`。

> ⚠️ **重要约束**：需要严格顺序（如「预校验 → 扣减 → 通知」）时用 `dependSubscriber` 重载显式声明，**不要依赖注册顺序**——注册顺序不构成执行顺序保证。

### 5.7 未登记构件的两种行为

| 调用 | 结果 | 原因 |
| --- | --- | --- |
| `源.getReducer(目标子投影类型)` | 返回 `null` | 裁剪器可选；由调用方决定是否抛 `ProjectionReducerNotFoundException` |

框架不再提供「源 id → 源实例」的登记表（原 `ProjectorRegistry` 已删除），因此**不存在按 id 反查源、也不存在「源未登记」分支**——订阅者构造注入什么源就写什么源，`Missing Bean` 在 Spring 启动期即失败而非静默降级。读模型型订阅者直接持有目标源并调用 `源.sync(aggregate)` 即可；`sync` 内部对投影为 `null` 做短路跳过，但**不要**把它当正常情况静默——副本会持续落后，应配合启动自检暴露。

### 5.8 幂等与版本

- 事件可能被重复投递（MQ 重投、消费重试）。外部副作用必须带幂等键（示例用订单标识作 `bizId`）。
- 副本物化用 External 版本：由 `源.sync(aggregate)` 取 `aggregate.getOldVersion()` 写入（订阅者 `findById` 后的 `oldVersion` 即本次新版本，与 `event.getVersion()` 同源），落后版本会被存储拒绝并抛冲突异常，由 [对账补偿](./projection-design.md) 兜底。
- 顺序颠倒的事件（先到版本大、后到版本小）会被存储拒绝，不会写脏副本。

### 5.9 投递策略与生命周期

- `DeliveryPolicy.DELAYED` 由调度器延迟提交，适合无需实时响应的订阅者；`IMMEDIATE` 为默认。
- RocketMQ 场景下 `eventManager.start()` 必须执行（示例由 `ApplicationRunner` 触发），漏掉则 Consumer 不订阅、事件无人消费。装配见 [RocketMQ 配置设计原则](./rocketmq-config.md) 与 [事件管理器装配与选择](./event-manager-config.md)。

### 5.10 异常不要吞

> ⚠️ **重要约束**：`handleEvent` 内不要 `try-catch` 后静默返回。基础设施异常上抛后由事件管理器按 `DeliveryPolicy` 与重试策略处理（RocketMQ 场景返回 `RECONSUME_LATER`，重试耗尽进死信）。吞掉异常会让副本落后或动作丢失，且对账路径无法感知。
>
> 例外：业务上「无需处理」的判断（手机号为空、积分为 0）用 `if` 短路 `return`，这是**正常的空值处理**，不是吞异常。读模型型订阅者是唯一例外：聚合查不到时必须转 `源.purge(id)`，不能静默返回。

### 5.11 单根分发的三个硬约束

> ⚠️ **重要约束**：`registerFanoutRoot` 必须在目标事件的**第一个订阅者之前**调用，否则注册即抛 `IllegalStateException`。技术原因：依赖改写发生在注册期，事后补注册无法重排已登记的边。同一注册表里只影响声明过的事件，其它事件保持原样。

> ⚠️ **重要约束**：`_root_` 与 `__dispatch__` 是框架保留别名，业务注册即抛 `IllegalArgumentException`。`__dispatch__` 由框架作为内部分发节点持有，`allEvents()` 对外不可见；本地管理器只保留 `_root_`，`registerFanoutRoot` 在本地为 no-op + WARN，因此**不要在本地管理器上验证扇出行为**。

> ⚠️ **重要约束**：MQ 管理器在 `start()` 时校验扇出拓扑（根必须恰为 `__dispatch__`）与分发 topic（`resolveForType` 必须非空），任一不满足即 fail-fast。若声明了扇出根却没有业务订阅者，启动期会输出空扇出告警——这种配置下每次发布仍会白发一条消息，应在注册表中删除该声明或补回订阅者。

## 6. 常见反模式

| 反模式 | 问题 | 正确做法 |
| --- | --- | --- |
| 以为 `@Component` 会被自动扫描注册 | 事件发布后 `handleEvent` 从不触发，无日志无异常 | 在 `{聚合}EventSubscriberRegistry` 里显式 `registerSubscriber` |
| 事件携带整份业务快照 | 延迟处理后用旧数据覆盖新副本 / 旧状态发通知 | 只带判断所需的少量值；写入 / 物化前 `findById` 回源取最新值 |
| 一个契约/实现内 `instanceof` 分支处理多个事件 | 契约失去单一意图，分类判定失效 | 一个契约一个事件类型，多事件就多个契约 |
| 一个订阅者里塞多个不相关动作 | 任一动作失败拖垮其余；无法单独启停 | 按业务意图拆分，用别名独立注册、独立开关 |
| 订阅者里直接注入第三方 SDK / HTTP 客户端 | 领域意图与技术件耦合，无法替换实现、无法单测 | 抽 `IDependency` 领域端口，适配器放基础设施层 |
| 依赖注册顺序保证执行顺序 | 注册顺序不构成顺序保证 | 用 `registerSubscriber(..., dependSubscriber)` 显式声明依赖 |
| `handleEvent` 里 `try-catch` 静默返回 | 副本落后 / 动作丢失被掩盖，对账失效 | 基础设施异常上抛；仅业务「无需处理」用 `if` 短路 |
| 不标 `@DomainService` 或 `category` 标错 | `category()` 返回 `UNKNOWN`，丢失分类元信息 | 标注 `EVENT_SUBSCRIBER`，`targetName` 填事件类名 |
| 不同包下定义同名事件类 | 简单类名即路由 key，串事件 | 事件类名全局唯一 |
| 物化时用 save 前旧聚合实例的 `oldVersion`（未重新 `findById`） | 写入改前版本，副本版本落后 | 订阅者 `findById` 后经 `源.sync(order)`，由其 `oldVersion`（= 本次新版本）物化 |
| 同步事件不判动作直接 `sync` | `PURGE` 被当成普通更新，删掉的聚合残留副本 | 先判 `getDataSyncAction()`：`PURGE` → `源.purge(id)` |
| 同步事件聚合查不到就 `return` | 物理删后的残留条目只能等对账兜底 | 转 `源.purge(id)` |
| 业务方法里手工发 `PURGE` | 动作语义脱离持久化事实，可能误删副本 | `PURGE` 只由 `triggerDataSyncHook` 删除路径产生 |
| 外部副作用不带幂等键 | MQ 重投导致重复发短信 / 重复加积分 | 用聚合标识作 `bizId` 传给下游 |
| 在 `handleEvent` 内同步编排多个聚合的写操作 | 跨聚合事务、锁竞争 | 写编排放应用服务；订阅者只做自己那一个动作 |
| `IHandle` 实现类放进 `application/{agg}/subscriber/` | 目录名即语义失效；实现与绑定混放，按类型定位不到 | 实现留 `application/{agg}/service/`，`subscriber/` 只放 `{聚合}EventSubscriberRegistry` |
| 把其它聚合的事件或实现登记进本聚合注册表 | 注册表退化成跨聚合总线，聚合边界失效 | 注册表只登记本聚合 `domain/{agg}/event/` 的事件与本聚合 `service/` 的实现 |
| 在第一个订阅者之后才调 `registerFanoutRoot` | 启动即 `IllegalStateException`，依赖边无法重排 | 把调用放在该事件所有 `registerSubscriber` 之前 |
| 业务订阅者用 `_root_` / `__dispatch__` 作别名 | 与框架保留别名冲突，注册即抛 `IllegalArgumentException` | 用 kebab-case 业务语义别名 |
| 给无订阅者的事件声明扇出根 | 每次发布白发一条分发消息，启动期空扇出告警 | 补回业务订阅者，或删除该 `registerFanoutRoot` 声明 |
| 在本地管理器上验证扇出根行为 | 本地实现为 no-op + WARN，结论与 MQ 环境不符 | 用 MQ 实现验证；本地仅验证订阅注册与业务逻辑 |

## 7. 下一步

- [事件建模指南](./event-modeling.md)：事件携带标识与判断值、判断直接用与写入回源分级、`buildEvent` 工厂、即时/延迟事件
- [领域服务落地模式](./domain-service.md)：四类契约的分类判定与通用落地步骤
- [投影读模型代码落地指南](./projection-design.md)：读模型型订阅者的 Projector / 源（Source）/ 对账
- [事件管理器装配与选择](./event-manager-config.md)：`IEventManager` 二选一装配与本地线程池实现
- [RocketMQ 配置设计原则](./rocketmq-config.md)：应用级装配与聚合侧只注册订阅的分工
- [核心：领域服务](../core/domain-service.md)：四类契约与 `@DomainService` 注解机制
- [核心：领域事件](../core/domain-events.md)：`IEventRegistry` 六个重载、`registerFanoutRoot`、条件判定与依赖传播

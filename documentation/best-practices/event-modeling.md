# 事件建模指南

> 本文档介绍使用 Pragmatic DDD 进行领域事件建模的最佳实践。

## 1. 事件的本质

领域事件代表一个**已发生、不可改变**的领域事实。事件不是命令，不是请求，而是对过去发生的事情的记录。

核心特征：

- **不可变**：事件一旦产生，其内容不可修改
- **过去式**：描述"已发生"的事情
- **轻量**：携带聚合标识与订阅方判断所需的少量状态 / 属性值；权威数据由订阅方在写入时反查聚合根获取

## 2. 事件命名规范

事件名使用**过去式**，描述"发生了什么"：

```java
// ✅ 推荐：过去式
OrderCreatedEvent          // 订单已创建
OrderCancelledEvent        // 订单已取消
PaymentReceivedEvent       // 支付已收到
InventoryDeductedEvent     // 库存已扣减

// ❌ 反模式：命令式
CreateOrderEvent           // 像命令，不是事件
CancelOrderEvent           // 语义不清
```

## 3. 事件携带的数据

事件携带**聚合标识**，并可携带订阅方判断所需的**少量状态 / 属性值**（如支付金额、支付时刻、订单状态）。事件表达「已发生且不可变」的领域事实，回答两个问题：**发生了什么、作用于哪个聚合**。

**带值是为了简化判断，不是提供权威状态**。事件里的值是**事件发生当时**的事实，用途分两类：

| 用途 | 能否直接用事件值 | 说明 |
| --- | --- | --- |
| 阈值 / 路由 / 分支判断（如按金额决定积分点数、按状态过滤是否处理） | **可以，不必回源** | 判断依据是"当时的事实"，MQ 延迟顶多导致少判 / 多判一次，配合幂等即可 |
| 写入聚合 / 物化副本 / 对外作为"当前状态"展示 | **必须回源 `findById`** | 事件处理可能隔很久（积压、重试），旧值覆盖新状态才是要防的 |

```java
// ✅ 推荐：事件带判断所需的值 + 聚合标识
@Getter
@Setter(AccessLevel.PROTECTED)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OrderPaidEvent extends BaseDomainEvent {
    private BigDecimal amount;        // 订阅方据此算积分点数，无需回源

    public OrderPaidEvent(String entityId) {
        super(entityId);
    }

    public static OrderPaidEvent buildEvent(Order order) {
        OrderPaidEvent event = new OrderPaidEvent(order.getEntityId().toString());
        event.setAmount(order.getTotalAmount().getAmount());
        return event;
    }
}

// ✅ 判断用事件值（不回源）；写入前才回源取权威状态
public void handle(OrderPaidEvent event) {
    int points = event.getAmount().intValue();      // 判断 / 计算直接用事件值
    Order order = orderRepository.findById(Long.valueOf(event.getEntityId())).orElseThrow();
    // 基于 order 最新状态做写入 / 回写
}
```

```java
// ❌ 反模式：事件携带整份业务快照
public class OrderCancelledEvent extends BaseDomainEvent {
    private final String customerId;
    private final long refundAmount;
    private final String cancelReason;
    private final List<OrderItemSnapshot> items;   // 快照膨胀、易过期
}
```

::: tip 带值用于判断，写入必须回源
事件可携带订阅方判断所需的少量状态 / 属性值（如 `amount`、`status`），让订阅逻辑不必每次回源；但**不要携带整份业务快照**（会过期、随业务字段增长而膨胀）。凡是要写入聚合 / 物化副本 / 对外展示为当前状态的数据，一律 `findById` 取聚合根最新值。
:::

## 4. 事件的构造方式：buildEvent 静态工厂

事件实例统一通过 `buildEvent(聚合类型)` 静态工厂构造，入参是**当前聚合对象**，而不是零散原始值。聚合根在业务方法里只写 `collectEvent(OrderPaidEvent.buildEvent(this))`，事件字段的提取集中在一处，聚合字段变化时只改工厂。

参考示例（`examples/order-example` 的 `OrderPaidEvent`）：

```java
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

**Lombok 约定**（与聚合根 / 值对象一致）：

- `@Getter` + `@Setter(AccessLevel.PROTECTED)`：事件字段对外只读，写入仅限 `buildEvent` 工厂与框架反序列化。
- `@NoArgsConstructor(access = AccessLevel.PROTECTED)`：供持久化 / 反序列化框架（Fastjson2）重建对象。
- 构造：`Event(String entityId)` 调 `super(entityId)` 把聚合标识交给 `BaseDomainEvent`；`entityId` / `eventId` / `occurredOn` 由基类承载，`operationCode` / `version` 由框架在 `collectEvent` 时回填。
- **禁用 `@Data` / `@Builder`**：事件等同性不承载业务含义、按对象身份区分；`@Builder` 无法把聚合标识传给基类构造。

**要点**：

- 工厂入参是聚合对象（业务方法里传 `this`），`buildEvent` 内先 `new Event(entityId)`、再 `set` 必要字段，避免在业务方法里拼零散参数。
- 事件字段承载「定位聚合 + 判断所需的状态 / 属性值」，不携带整份业务快照；写入用数据仍由订阅方回源取（见 §3）。

**例外：异构数据同步事件的工厂**

异构同步事件（`IDataSyncEvent`）不用 `buildEvent`，而是继承 `BaseDataSyncEvent` 并按动作提供两个工厂：

| 工厂 | 用途 | 写入动作 |
| --- | --- | --- |
| `{聚合}DataSyncEvent.upsert(聚合)` | 新增 / 变更 | `DataSyncAction.UPSERT` |
| `{聚合}DataSyncEvent.purge(聚合)` | 删除（副本清除） | `DataSyncAction.PURGE` |

```java
public class OrderDataSyncEvent extends BaseDataSyncEvent {
    public static OrderDataSyncEvent upsert(Order order) {
        return new OrderDataSyncEvent(order.getEntityId().toString(), DataSyncAction.UPSERT);
    }

    public static OrderDataSyncEvent purge(Order order) {
        return new OrderDataSyncEvent(order.getEntityId().toString(), DataSyncAction.PURGE);
    }
}
```

> ⚠️ **重要约束**：`PURGE` 只能由 `triggerDataSyncHook` 的删除态分支产生，业务方法内只调 `upsert`。详见 [核心：领域事件](../core/domain-events.md) 与 [投影读模型代码落地指南](./projection-design.md)。

## 5. 即时事件 vs 延迟事件

选择依据以**构造期 ID 是否确定**为主：

- **ID 由持久化后生成（自增主键、仓储回填雪花 ID）→ 延迟事件**：构造期 `getEntityId()` 还是 `null`，用 `collectEvent(Supplier<IDomainEvent>)`，`Supplier` 在事件真正发布时才执行，届时读到真实 ID。
- **ID 由业务传入（UUID / 雪花 ID）→ 即时事件**：事件内容在业务方法中已确定，直接构造。

```java
// 即时事件：ID 已确定，业务方法中直接经 buildEvent 构造
this.collectEvent(OrderCancelledEvent.buildEvent(this));

// 延迟事件：ID 构造期未知，发布时才经 buildEvent 构造、读真实 ID
this.collectEvent(() -> OrderCreatedEvent.buildEvent(this));
```

> ⚠️ **重要约束**：事件一律经 `buildEvent(聚合)` 静态工厂构造（见 §4）。延迟事件写 `() -> XxxEvent.buildEvent(this)`，不要在业务方法里手写 `new Event(...)` 拼零散参数——ID 后生成场景会定格错误的 `entityId`。延迟事件的完整时序见 [应用层落地模式](./application-collaboration.md)。

选择依据：

| 场景 | 推荐 |
| --- | --- |
| 构造期拿不到确定 ID（自增主键、仓储回填雪花 ID） | 延迟事件（强制） |
| 事件内容在业务方法中已确定、ID 已有 | 即时事件（默认） |
| Supplier 内包含 IO / 大对象构建（开销明确大于普通字段赋值） | 可延迟事件；否则一律即时 |

> 除"ID 后生成必须延迟"外，其余场景**默认即时**；只有 Supplier 内确有可判定的 IO / 大对象构建开销时才延迟，不要凭"可能不被发布"这类模糊理由延迟。

## 6. 事件粒度

一个业务操作可产生多个事件，每个事件表达一个**独立的领域事实**。前提是**这些事实都属于本聚合**——聚合只发布自己身上发生的事实，别的聚合的变化（库存扣减、积分发放）由各自聚合产生自己的事件，不由本聚合代发：

```java
public void pay() {
    this.status = "PAID";
    this.paidAt = LocalDateTime.now();
    this.recordOperation(OrderOperationRegistry.PAY);

    // 一个操作产生本聚合的多个事件
    this.collectEvent(OrderPaidEvent.buildEvent(this));
    this.collectEvent(OrderPaymentRecordedEvent.buildEvent(this));
}
```

> ❌ **不要替别的聚合发事实**：`Order.pay()` 内 `collectEvent(InventoryDeductedEvent.buildEvent(this))` 会把事件的 `entityId` 指向订单，而事实本应归属库存聚合——库存扣减由库存聚合自行产生并发布 `InventoryDeductedEvent`、积分发放由用户/积分聚合自行发布，订单侧用订阅者响应 `OrderPaidEvent` 去驱动（见 [事件订阅领域服务落地模式](./event-subscriber-pattern.md)）。

不要把多个事实合并成一个"大事件"：

```java
// ❌ 反模式：一个事件塞多个事实
this.collectEvent(OrderPaidAndConfirmedEvent.buildEvent(this));

// ✅ 推荐：拆分为独立事件（均属本聚合）
this.collectEvent(OrderPaidEvent.buildEvent(this));
this.collectEvent(OrderPaymentRecordedEvent.buildEvent(this));
```

## 7. 事件与操作的关系

操作（`EntityOperation`）是"做了什么"，事件（`IDomainEvent`）是"发生了什么"：

```java
public void cancel() {
    this.status = "CANCELLED";
    this.recordOperation(OrderOperationRegistry.CANCEL);  // 操作：取消

    // 事件：订单已取消（operationCode 自动取 "CANCEL"）
    this.collectEvent(OrderCancelledEvent.buildEvent(this));
}
```

- 一个操作可产生零到多个事件
- 事件的 `operationCode` 自动归属到最近一次操作
- 订阅者可据 `operationCode` 判断事件来源

---

下一步：

- [Outbox 链路装配](./outbox-config.md)
- [领域事件](../core/domain-events.md)

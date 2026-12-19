# BP 卡：事件建模指南（event-modeling）

> 源：`documentation/best-practices/event-modeling.md` · 派生时间：2026-12-19（事件值分级：判断直接用、写入回源；不替其他聚合发事实；默认即时事件） · 框架版本：3.1.0-SNAPSHOT

## 1. 事件的本质

领域事件代表一个**已发生、不可改变**的领域事实。核心特征：

- **不可变**：内容不可修改。
- **过去式**：描述"已发生"的事情。
- **轻量**：携带聚合标识与订阅方判断所需的少量状态/属性值；权威数据由订阅方在写入时反查聚合根获取。

## 2. 事件命名规范

事件名用**过去式**：

```java
// ✅ 推荐
OrderCreatedEvent / OrderCancelledEvent / PaymentReceivedEvent / InventoryDeductedEvent
// ❌ 反模式（命令式）
CreateOrderEvent / CancelOrderEvent
```

## 3. 事件携带的数据

事件携带**聚合标识 + 订阅方判断所需的少量状态/属性值**（如支付金额、支付时刻、订单状态），**不携带整份业务快照**。带值是为了简化判断，不是提供权威状态：

| 用途 | 能否直接用事件值 | 说明 |
| --- | --- | --- |
| 阈值 / 路由 / 分支判断（如按金额决定积分点数、按状态过滤是否处理） | **可以，不必回源** | 判断依据是"当时的事实"，MQ 延迟顶多导致少判 / 多判一次，配合幂等即可 |
| 写入聚合 / 物化副本 / 对外作为"当前状态"展示 | **必须回源 `findById`** | 事件处理可能隔很久（积压、重试），旧值覆盖新状态才是要防的 |

```java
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

// 判断用事件值（不回源）；写入前才回源取权威状态
public void handle(OrderPaidEvent event) {
    int points = event.getAmount().intValue();      // 判断 / 计算直接用事件值
    Order order = orderRepository.findById(Long.valueOf(event.getEntityId())).orElseThrow();
    // 基于 order 最新状态做写入 / 回写
}
```

> 事件可携带判断所需的状态/属性值（如 `amount`、`status`），但**不要携带整份业务快照**（会过期、随业务字段增长而膨胀）。凡是要写入聚合 / 物化副本 / 对外展示为当前状态的数据，一律 `findById` 取聚合根最新值。

## 4. 构造方式：buildEvent 静态工厂

事件统一经 `buildEvent(聚合类型)` 静态工厂构造，入参是**当前聚合对象**（业务方法传 `this`），字段提取集中一处。

**Lombok 约定**（与聚合根/值对象一致）：

- `@Getter` + `@Setter(AccessLevel.PROTECTED)`：字段对外只读，写入仅限 `buildEvent` 与反序列化。
- `@NoArgsConstructor(access = AccessLevel.PROTECTED)`：供持久化/反序列化重建。
- 构造：`Event(String entityId)` 调 `super(entityId)`；`entityId`/`eventId`/`occurredOn` 由基类承载，`operationCode`/`version` 由 `collectEvent` 回填。
- **禁用 `@Data`/`@Builder`**（事件等同性不承载业务含义；`@Builder` 无法把聚合标识传基类构造）。

**例外——异构数据同步事件**：不用 `buildEvent`，继承 `BaseDataSyncEvent` 并提供 `upsert(聚合)` / `purge(聚合)` 两个工厂（对应 `DataSyncAction.UPSERT` / `PURGE`）。`PURGE` 只由 `triggerDataSyncHook` 删除态分支产生，业务方法内只调 `upsert`。

## 5. 即时事件 vs 延迟事件

| 场景 | 推荐 |
| --- | --- |
| 构造期拿不到确定 ID（自增主键、仓储回填雪花 ID） | 延迟事件（强制） |
| 事件内容在业务方法中已确定、ID 已有 | 即时事件（默认） |
| Supplier 内包含 IO / 大对象构建（开销明确大于普通字段赋值） | 可延迟事件；否则一律即时 |

```java
this.collectEvent(OrderCancelledEvent.buildEvent(this));   // 即时（ID 已确定）
this.collectEvent(() -> OrderCreatedEvent.buildEvent(this)); // 延迟（ID 构造期未知）
```

> ⚠️ 除"ID 后生成必须延迟"外，其余场景**默认即时**；只有 Supplier 内确有可判定的 IO / 大对象构建开销时才延迟，不要凭"可能不被发布"这类模糊理由延迟。事件一律经 `buildEvent(聚合)` 构造；延迟事件写 `() -> XxxEvent.buildEvent(this)`，勿在业务方法里手写 `new Event(...)` 拼零散参数——ID 后生成场景会定格错误 `entityId`。

## 6. 事件粒度

一个操作可产生多个事件，每个表达一个**独立领域事实**。前提是**这些事实都属于本聚合**——聚合只发布自己身上发生的事实，别的聚合的变化（库存扣减、积分发放）由各自聚合产生自己的事件，不由本聚合代发；订单侧用订阅者响应 `OrderPaidEvent` 去驱动（见 `event-subscriber-pattern.md`）。不要合并成"大事件"。

## 7. 事件与操作的关系

- 操作（`EntityOperation`）是"做了什么"，事件（`IDomainEvent`）是"发生了什么"。
- 一个操作可产生零到多个事件；事件 `operationCode` 自动归属最近一次操作；订阅者可据 `operationCode` 判断来源。

## 8. 被读于

S4 `ddd-aggregate-create`、S5 `ddd-aggregate-extend`、S7 `ddd-code-review`。

# BP 卡：聚合业务规则（OrderRule 范式）（order-rule-pattern）

> 源：`documentation/best-practices/order-rule-pattern.md` · 派生时间：2026-12-19（`{Agg}Rule` + `public void init()`、容器可注本聚合仓储供 `supplyOldEntity`、模板已内置校验） · 框架版本：3.1.0-SNAPSHOT

## 1. 本质与定位

业务规则表达聚合内部的**不变量约束**——聚合生命周期任意时刻都必须成立的条件（如「订单金额必须为正数」）。`EntityRule<T>` 把不变量组合成可校验单元，由应用层在状态变更后触发，违反时收集为 `BrokenRule` 并抛 `BrokenRuleException`。

- 规则容器只声明不变量，不在业务方法内联校验；校验由 `EntityRule` 统一触发（走 `execute()` 时由模板第 2 步自动完成校验与抛异常）。
- 规则只校验聚合自身，不发起跨聚合/跨服务调用；需外部数据时经构造器注入领域服务契约；如需新旧对比（`supplyOldEntity`）可再注入**本聚合**仓储读取旧快照（唯一允许注入仓储的用途，不得注入其他聚合仓储）。
- 规则容器**无状态**，可作为单例多线程安全共享。

## 2. 命名与包结构

```text
domain/order/
├── model/Order.java            extends AggregateRoot<Long>
├── rule/
│   ├── OrderRule.java          extends EntityRule<Order>
│   └── OrderRuleRegistry.java  extends BrokenRuleRegistry
└── service/IOrderCustomerPermissionService.java
```

| 类型 | 命名 | 示例 |
| --- | --- | --- |
| 规则容器 | `{聚合}Rule` extends `EntityRule<{聚合}>` | `OrderRule` |
| 错误码注册表 | `{聚合}RuleRegistry` extends `BrokenRuleRegistry` | `OrderRuleRegistry` |
| 外部校验契约 | `I{聚合}{校验目标}Service` extends `IDomainService` | `IOrderCustomerPermissionService` |

## 3. 落地方式（核心）

### 3.1 错误码注册表

继承 `BrokenRuleRegistry`，`public static final MessageCode` 集中声明不变量码（**带聚合前缀 + 全大写下划线**，如 `ORDER_AMOUNT_POSITIVE`），**类必须 `public`**，暴露 `INSTANCE` 单例（详见 `registry-design.md`）。

### 3.2 外部校验契约（按需）

仅当不变量需查库/RPC/依赖其他聚合时，在 `service` 包声明契约（继承 `IDomainService`），由应用层实现，规则容器只持接口引用：

```java
@DomainService(category = DomainServiceCategory.BUSINESS_RULE,
        targetName = "Order",
        description = "校验下单用户是否生效且具备下单资格")
public interface IOrderCustomerPermissionService extends IDomainService {
    RuleCheckResult verifyOrderCreatePermission(Customer customer);
}
```

### 3.3 规则容器

**命名统一 + 初始化推荐写法**：规则容器 `{聚合}Rule extends EntityRule<{聚合}>`、注册表 `{聚合}RuleRegistry extends BrokenRuleRegistry` 的命名全库统一。初始化**推荐**把全部不变量放在覆写的 **`public void init()`** 中 `addRule`，构造器主动调一次 `init()` 完成首次注册。`init()` 是框架钩子（`IRuleBuild` 的 public 方法，`EntityRule.reset()` 清空规则后调用它重建）：若改用私有 `registerRules()`、`init()` 降为 `protected` 或构造器未调 `init()`，构造后规则仍齐全，但 `reset()` 后规则集为空、校验被绕过。评审对这类初始化写法只记建议项、不阻断（硬约束 20 提醒部分）；确认不触发 `reset()` 可保留现状。

构造器注入所需外部契约；如需新旧对比（`supplyOldEntity`），可再注入**本聚合仓储** `Abstract{Agg}Repository`（或项目自选的 `I{Agg}Repository` 端口）读取旧快照——这正是规则容器唯一允许注入仓储的用途，不要注入其他聚合的仓储。内部不变量用 `EntityRule.of(order -> ...)` 适配（不关心旧实体）；需外部数据调用注入契约。

```java
public class OrderRule extends EntityRule<Order> {

    private final IOrderCustomerPermissionService customerPermissionService;
    private final AbstractOrderRepository orderRepository;   // 仅用于 supplyOldEntity 旧快照

    public OrderRule(IOrderCustomerPermissionService customerPermissionService,
                     AbstractOrderRepository orderRepository) {
        super();
        this.customerPermissionService = customerPermissionService;
        this.orderRepository = orderRepository;
        this.init();                       // 首次注册（框架 reset() 时也会调 init() 重建）
    }

    @Override
    public void init() {                   // 框架钩子，推荐 public（reset() 依赖它重建）
        this.addRule(
                EntityRule.of(order -> RuleCheckResult.of(
                        order.getTotalAmount() != null
                                && order.getTotalAmount().getAmount().compareTo(BigDecimal.ZERO) > 0)),
                OrderRuleRegistry.ORDER_AMOUNT_POSITIVE);

        this.addRule(
                EntityRule.of(order -> RuleCheckResult.of(!order.getOrderItems().getAllItems().isEmpty())),
                OrderRuleRegistry.ORDER_AT_LEAST_ONE_ITEM);

        this.addRule(
                EntityRule.of(order -> this.verifyCustomer(order.getCustomer())),
                OrderRuleRegistry.ORDER_CUSTOMER_QUALIFIED,
                IActiveRuleCondition.of(order -> order.getStatus() == OrderStatus.CREATED
                        ? ActiveStatus.ACTIVE
                        : ActiveStatus.INACTIVE));
    }

    @Override
    protected boolean requireOldEntity() {
        return true;
    }

    @Override
    protected Order supplyOldEntity(Order currentModel) {
        if (currentModel.getEntityId() == null) {
            return null;
        }
        return this.orderRepository.findById(currentModel.getEntityId());
    }

    private RuleCheckResult verifyCustomer(Customer customer) {
        return this.customerPermissionService.verifyOrderCreatePermission(customer);
    }
}
```

> 构造器注入**领域服务契约 + 本聚合仓储**（仓储仅供 `supplyOldEntity` 读取旧快照；没有新旧对比规则时可省略仓储参数）。不要注入其他聚合的仓储或 RPC。
>
> 契约实现（应用层）**只负责取数并转换为 `RuleCheckResult`，不重复判定不变量**——判定逻辑（该不该拒绝）仍在规则容器的 `addRule` Lambda 里；否则同一不变量两处判断，规则容器失去单一来源。

编写规则三条：

- **内部不变量**：`EntityRule.of(order -> RuleCheckResult.of(...))` 纯函数、无副作用。
- **带参失败消息**：`RuleCheckResult.fail(Object[] params)` 携参，与 `MessageCode` 描述 `%s` 占位符经 `String.format` 组合。
- **派生判断**：集合判断抽私有方法用 Stream 表达。

### 3.4 激活条件（IActiveRuleCondition）

某些不变量只在特定上下文参与校验。`addRule` 三参重载的 `IActiveRuleCondition` 声明上下文（规则编排层元数据，不写在被注入契约实现里）。两类职责：

- `status(newModel, oldModel)`：基于模型内容判断（纯函数），主战场。
- `switchStatus(messageCode)`：基于规则标识读外部开关（默认 `ACTIVE`）。

| 依据 | 写法 |
| --- | --- |
| 基于聚合状态 | `IActiveRuleCondition.of(order -> order.getStatus() == CREATED ? ACTIVE : INACTIVE)` |
| 基于新旧对比 | `IActiveRuleCondition.of((order, old) -> old != null ? ACTIVE : INACTIVE)` |
| 基于操作（Operation）⭐ | `order.hasOperation(CANCEL)` / `hasAnyOperation(PAY, CANCEL)` / `hasExceptOperation(ADD_ITEM, REMOVE_ITEM)` |

`hasOperation*` 语义（来自 `io.pragmatic.ddd.operation`）：

| 方法 | 含义 |
| --- | --- |
| `hasOperation(op)` | 当前因果操作 == `op` |
| `hasAnyOperation(op...)` | 当前因果操作 ∈ 集合 |
| `hasExceptOperation(op...)` | 当前因果操作存在且 ∉ 集合（黑名单 gate，含将来新增码；未记录操作时返回 `false`） |

> ⚠️ 一次工作单元只记一个操作——记第二个不同 `code` 抛 `MultipleOperationsException`；`hasAllOperations(...)` 已移除。`hasExceptOperation` 对**所有操作生效**（含新增），未记录操作时返回 `false`（保守不激活）；操作集合小且稳定时用 `hasAnyOperation` 列全（白名单）更安全。
> ⚠️ 基于 Operation 激活依赖聚合根已 `recordOperation(...)`；若 `operationRegistry()` 返回 `null`，调用 `hasOperation` 抛 `OperationException`，切勿对未启用操作的聚合用此激活。

### 3.5 聚合根接入

```java
public class Order extends AggregateRoot<Long> {
    @Override
    protected BrokenRuleRegistry brokenRuleRegistry() {
        return OrderRuleRegistry.INSTANCE;
    }
    // 业务方法内不内联校验，交由规则容器统一触发
}
```

### 3.6 应用层触发

**主路径：交给执行器模板触发，不要手动调**。规则容器由调用方构造后传给 `execute()`——模板第 2 步会自动 `satisfiesRule` 并在违反时抛异常，应用服务方法里**不要再手动调** `aggregate.satisfiesRule(rule)` 或 `throwBrokenRule*Exception()`（重复调用会双重校验，违反状态与事件被处理两次）：

```java
OrderRule orderRule = new OrderRule(orderCustomerPermissionService, orderRepository);
Order order = new Order(command);
super.execute(order, orderRule, orderRepository, t -> {});   // 校验 → 落库 → 发事件
```

**仅非模板路径才自行两步**（如只读试算、不经过 `execute()` / `UnitOfWork` 的调用）：

```java
// 非模板路径：收集违反 + 显式抛异常两步，缺一不可
if (!order.satisfiesRule(orderRule)) {
    order.throwBrokenRuleAggregateException();   // 含全部违反
}
```

> ⚠️ 校验与抛异常是两步操作——先 `satisfiesRule` 收集违反，再 `throwBrokenRuleException()` / `throwBrokenRuleAggregateException()`；不调用抛异常方法，流程不会中断。走 `execute()` 时这两步由模板第 2 步完成。

## 4. 关键机制与避坑

- **failFast 与短路**：`EntityRule` 默认 `failFast=true`，遇首条失败即中止；需一次性返回全部字段错误时用 `new EntityRule<>(false)` 收集全部违反。
- **内部不变量 vs 外部依赖校验**：仅访问聚合自身字段 → `EntityRule.of(...)` 直接写；需查库/RPC/依赖其他聚合 → 声明 `I{聚合}{目标}Service` 契约 + 注入实现。
- **带旧数据对比**：覆盖 `requireOldEntity()` 返回 `true` 并实现 `supplyOldEntity(order)`，规则 Lambda 第二参 `old` 即旧实体快照；`old` 为 `null` 代表新建，规则内必须空判断；`supplyOldEntity` 每次 `satisfiesRule` 执行一次；其数据来源可注入**本聚合** `Abstract{Agg}Repository`（或项目自选的 `I{Agg}Repository` 端口）的 `findById`（容器唯一允许注入仓储的用途，不要注入其他聚合仓储或 RPC）。
- **无状态与线程安全**：构造后不变更字段，`EntityRule.of` 的 Lambda 无状态，可 `@Component` 单例共享，无需 `prototype`。
- **规则校验入口边界**：走 `execute()` / `UnitOfWork` 时模板已自动完成「校验 → 抛异常」，应用服务不得重复调用 `satisfiesRule` / `throwBrokenRule*Exception()`；只有非模板路径（如只读试算）才自行两步。

## 5. 常见反模式

| 反模式 | 正确做法 |
| --- | --- |
| 注册表类包级私有 | 类必须 `public` |
| 业务方法内联 `if (!amount>0) throw` | 不变量集中 `OrderRule.init()` |
| 规则容器里 `@Autowired` 其他聚合仓储 / RPC | 经构造器注入领域服务契约（本聚合仓储仅可按需注入用于 `supplyOldEntity`） |
| `init()` 写成 `protected` / 另造私有 `registerRules()` | 推荐框架钩子 `public void init()` + 构造器调一次（`reset()` 时也会重建）；违反仅记建议项、不阻断，确认不触发 `reset()` 可保留现状 |
| 走 `execute()` 的用例又手动调 `satisfiesRule` / 抛异常 | 模板已内置校验与抛异常，应用服务只传规则容器、不再手动调用；仅非模板路径才自行两步 |
| 外部校验契约实现里重复判定不变量 | 契约实现只取数并转换为 `RuleCheckResult`，判定逻辑留在规则容器 `addRule` |
| 激活条件写在契约实现里 | 在 `addRule(..., IActiveRuleCondition)` 声明 |
| 同一注册表内 `localCode` 重复 | 每个不变量码唯一 |
| 收集违反不调抛异常方法 | 收集后显式 `throwBrokenRule*Exception()` |

## 6. 被读于

S4 `ddd-aggregate-create`、S5 `ddd-aggregate-extend`、S7 `ddd-code-review`。

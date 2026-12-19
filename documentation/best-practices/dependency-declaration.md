# 外部依赖声明落地模式

> 本文档介绍 Pragmatic DDD 中外部依赖声明（`@ExternalDependency` / `IDependency` / `DependencyType`）的落地方式：领域层如何声明「依赖了哪个外部目标」、防腐适配器（ACL）如何实现、应用层如何消费，以及约束与反模式。前置阅读：[核心：外部依赖声明](../core/dependency.md)。

## 1. 本质与定位

外部依赖声明（`io.pragmatic.ddd.dependency`）是**领域层的元数据声明**：描述「本聚合依赖了哪个外部目标（聚合 / 系统）」，而**不负责真正的远程调用**。它与 `@DomainService` 对称——一个声明「我需要什么能力」，一个声明「我依赖什么外部聚合 / 系统」（见 [领域服务落地模式](./domain-service.md)）。

真正的调用、协议转换、异常分类由**防腐适配器（ACL）**在基础设施层实现，二者职责不可混用：

| 维度 | 外部依赖声明（领域层） | 防腐适配器（基础设施层） |
| --- | --- | --- |
| 形态 | `@ExternalDependency` + `IDependency` 接口 | `@Component` 实现领域端口 |
| 职责 | 声明「依赖了什么」 | 封装「怎么调用外部」 |
| 是否远程调用 | 否 | 是 |

> 声明即血缘：即便运行期不强制校验，声明仍是架构可视化 / 依赖分析的唯一来源，遵循「先定义后实现」——即使目标聚合 / 系统尚未就绪，也先声明端口，适配器打桩。

> 实现落位分两种情况：跨应用边界的依赖放基础设施层（ACL），同一应用内的另一个聚合放应用层，详见 §4.1。不要因为 ACL 在基础设施层，就认为所有 `IDependency` 实现都放基础设施层。

## 2. 命名与包结构

### 2.1 包结构

```text
domain/order/
└── dependency/   外部依赖端口声明（IUserDependency 等，继承 IDependency 并标 @ExternalDependency）

infrastructure/order/
└── dependency/   跨应用边界依赖的实现（UserGatewayAdapter 等，@Component 实现领域端口）

application/order/
└── dependency/   同应用内其他聚合依赖的实现（UserDependencyAdapter 等，@Component 实现领域端口）
```

> 实现放哪一层见 §4.1 的决策表：跨应用边界放基础设施层，同应用内聚合放应用层。

### 2.2 命名规范

| 元素 | 格式 | 示例 |
| --- | --- | --- |
| 依赖声明接口 | `I{目标}Dependency`（继承 `IDependency`，标 `@ExternalDependency`） | `IUserDependency` |
| 外部系统依赖接口 | `I{目标系统}ClientDependency`（`type = EXTERNAL_SYSTEM`） | `IPaymentGatewayDependency` |
| `targetName` | 小写下划线 / 连字符，全局唯一，与适配器指向的外部目标一致 | `user`、`payment-gateway` |
| 跨应用边界依赖的实现类 | `{目标}GatewayAdapter` / `{目标}ClientAdapter`（`@Component`，基础设施层） | `UserGatewayAdapter` |
| 同应用内聚合依赖的实现类 | `{目标}DependencyAdapter`（`@Component`，应用层，桥接另一聚合的应用服务） | `UserDependencyAdapter` |

> 接口名必须体现业务意图；接口名以 `I` 开头，供架构扫描统一识别。

## 3. 数据 / 职责承载

| 承载 | 不承载 |
| --- | --- |
| 声明元数据（`targetName` / `type` / `description`） | 远程调用、协议转换、异常分类（归 ACL） |
| 端口接口方法签名（声明「能取什么 / 能做什么」） | 运行期可用性保证（声明不强制校验） |
| 业务意图描述（`description` 解释依赖目的） | 外部契约对象（对方 `Request` / `Response` / DTO / SDK 对象）进入领域模型 |

> 端口由应用层服务 / 事件订阅者通过构造注入消费；领域模型**不持有远程状态、不承载外部契约对象**（对方 `Request` / `Response` / DTO / SDK 对象）。
>
> 外部返回值须先经 ACL 的「响应转换」产出**本上下文的领域值**（基本类型 / `String` / 值对象 / 枚举），之后方可作为聚合字段持久化——**持久化的是转换后的领域值，不是外部响应本身**（见 [core/dependency.md §3.4](../core/dependency.md)）。

## 4. 落地方式（核心）

以下以 `Order` 聚合为例演示**示例写法**。落地时请把 `Order` / `User` / `PointsService` 等替换为你自己的聚合名与外部目标——命名规范（§2.2）与反模式（§6）均为聚合无关规则，可原样套用。

### 4.1 实现落位决策：写什么、放在哪

`IDependency` 接口只负责**声明"依赖外部的什么能力 / 数据"**（契约），真正的实现不放在领域层。写实现类时遵守两条：**内容要薄**、**位置按依赖目标选**。

**内容边界：只做简单封装与转发**

实现类里只把请求转给真正的目标方，**不含业务计算、不含领域规则判断、不做复杂编排**。业务逻辑属于调用方（应用层服务 / 聚合充血方法）或 ACL 的响应转换环节，不塞进依赖实现里。

**落位决策：按"够到依赖目标的方式"选层**

| 依赖目标 | 实现位置 | 原因 |
| --- | --- | --- |
| 跨出本应用边界、需借助外部技术设施：外部系统 / 第三方开放 API、微服务间远程 API、中间件能力（发 MQ 消息、安排定时任务、缓存 / 搜索 / 对象存储等） | 基础设施层 | 只需依赖领域层声明的 `IDependency` 契约即可达成，符合依赖倒置，包依赖方向从外向内 |
| 同一应用内的另一个聚合 | 应用层 | 聚合能力通常经应用服务暴露；放基础设施层会迫使基础设施层反向依赖应用层、打破包依赖结构。应用层天然承担跨聚合编排，由它桥接转发，依赖方向才合理 |

> ⚠️ **情况二不放基础设施层的原因**：放基础设施层意味着基础设施层反过来依赖应用层，整个应用的包依赖关系发生变化，结构被破坏。放应用层则把这种跨聚合转发收拢在本就承担编排职责的层里，聚合边界与依赖方向都保持合理。

**不属于 `IDependency`：已有专门概念承载的依赖**

| 依赖 | 承载概念 | 说明 |
| --- | --- | --- |
| 写数据库 / 读写自身存储 | 仓储（Repository） | 有独立的端口与实现约定，不走 `IDependency` |
| 数据异构到 ES | 投影 / 投影器（Projection / Projector） | 属于读模型同步链路，不走 `IDependency` |

> 这两类已有专门抽象和职责边界，再塞进 `IDependency` 会造成概念重叠、职责混淆、依赖可视化语义失真。

**读另一个聚合的数据：三类场景怎么选**

`IDependency` 既声明"依赖什么能力"，也声明"依赖什么数据"——读另一个聚合数据的写法取决于用途，不是一律走 `IDependency`：

| 场景 | 走法 | 依据 |
| --- | --- | --- |
| 写侧业务逻辑要另一个聚合的数据做决策（如按用户等级算折扣） | `IDependency` 端口，方法返回领域值；实现落位仍按 §4.1 决策表 | 本文 §4.2 的 `IUserDependency` 即为读依赖示例 |
| 规则校验要查另一个聚合（如校验下单资格） | `IDomainService` 契约（`BUSINESS_RULE` 类），由应用层实现，规则容器只持接口引用 | [聚合业务规则 §4.2](./order-rule-pattern.md) |
| 查询展示要合并另一个聚合的数据（如订单列表显示客户名） | 投影 / 读源；JOIN 其它聚合业务表默认不允许，确需时用独立根接口 `I{Agg}ViewProjection`，不进本聚合投影体系 | [投影读模型 §4.15.9](./projection-design.md) |

> 前提：聚合之间只持有对方的 ID、不持有领域对象引用（见 [聚合设计原则 §1.2](./aggregate-design.md)）。读到的对方数据以领域值（基本类型 / `String` / 值对象 / 枚举）承载，不把对方聚合对象或外部契约对象引入本聚合。

**"直注组件"还是"走 `IDependency`"：一条判别主线**

同一应用服务里既可能直接注入某聚合的仓储 / Factory（工作单元），又可能对另一聚合走 `IDependency` 端口。这不是矛盾，判断依据只有一条——**本用例中对方聚合是否要被写（改状态）**：

| 本用例中对方聚合 | 走法 | 原因 |
| --- | --- | --- |
| **要写，且要求同一事务** | 工作单元：本服务直接注入对方仓储 / Factory / Updater / 规则，统一 `register` + `commit`（见 [应用层落地模式 §4.9](./application-collaboration.md)） | 必须直接持有对方仓储才能 `save`，事务才能统一；这是"联合写"的特权 |
| **不写，只取它的数据 / 能力为我所用** | `IDependency` 端口（写侧决策）/ `IDomainService`（规则校验）/ 投影读源（查询展示），按上面三类场景选 | 用端口声明依赖、解耦对方内部结构变化，架构血缘可追踪 |

对照：

- 支付订单 + 扣减库存 → 两个都写 → 工作单元直注；
- 下单按用户等级算折扣（用户不变）→ 只读 → `IUserDependency`；
- 规则校验下单资格 → 只读 → `IDomainService`；
- 销售单推采购单（异步，销售单已完成不再改）→ 只读销售单数据 → `ISalesOrderDependency`。

> "只读却直接注入对方仓储"不是不行，但会丢掉依赖声明（架构血缘）与解耦边界（对方仓储变化直接侵入你的应用服务），因此约定：只读一律走端口。

### 4.2 领域层声明端口

在 `domain/order/dependency/` 下定义接口，继承 `IDependency` 并标注 `@ExternalDependency`。`targetName` 必填且全局唯一；`type` 默认 `AGGREGATE`，跨系统边界显式声明 `EXTERNAL_SYSTEM`：

```java
package io.pragmatic.ddd.example.order.domain.order.dependency;

@ExternalDependency(
        targetName = "User",
        type = DependencyType.AGGREGATE,
        description = "用户聚合：提供用户等级以决定订单金额折扣，并提供用户是否生效且具备下单资格的判定"
)
public interface IUserDependency extends IDependency {

    int getUserLevel(String userId);

    String getUserMobile(String userId);

    boolean isUserQualified(String userId);
}
```

> 这是**读依赖的标准写法**：端口方法只返回领域值（基本类型 / `String` / 值对象 / 枚举），不返回对方聚合对象或外部契约对象。消费方构造注入端口后取值使用，例见 §4.4。三类"读另一个聚合数据"场景的完整对照见 §4.1。

### 4.3 跨应用边界依赖的实现（基础设施层）

适用于**跨出本应用边界的依赖**（情况一，见 §4.1）。下例假设用户能力由另一系统 / 微服务提供；若用户聚合与本聚合同处一个应用，实现应放应用层（见 §4.1）。在 `infrastructure/dependency/order/` 用 `@Component` 实现领域端口，封装「怎么调用外部」。目标未就绪时先打桩，运行期不强制校验：

```java
package io.pragmatic.ddd.example.order.infrastructure.dependency.order;

@Component
public class UserGatewayAdapter implements IUserDependency {

    @Override
    public int getUserLevel(String userId) {
        return 0;                       // 打桩：真实场景查询用户聚合 / 用户服务
    }

    @Override
    public String getUserMobile(String userId) {
        return "13800000000";           // 打桩
    }

    @Override
    public boolean isUserQualified(String userId) {
        return true;                    // 打桩
    }
}
```

### 4.4 应用层消费端口

应用层服务构造注入端口，**领域模型不感知远程调用**。下例用用户等级计算折扣：

```java
@Service
public class OrderTotalAmountCalculator implements IOrderTotalAmountCalculator {

    private final IUserDependency userDependency;

    public OrderTotalAmountCalculator(IUserDependency userDependency) {
        this.userDependency = userDependency;
    }

    @Override
    public Money calculate(List<OrderItem> items, Order entity) {
        int level = userDependency.getUserLevel(String.valueOf(entity.getCustomer().getCustomerId()));
        BigDecimal rate = discountRateOf(level);          // 等级→折扣率映射内聚于此
        return items.stream()
                .map(OrderItem::getSubtotal)
                .reduce(Money.ZERO, Money::add)
                .multiply(rate);
    }
}
```

### 4.5 外部系统写依赖 + 幂等

对**写外部**（如发放积分），声明端口后，适配器继承 `AbstractIdempotentWriteGateway`，以业务幂等键（`bizId`）保证重复事件不重复发放：

```java
@ExternalDependency(targetName = "PointsService", type = DependencyType.EXTERNAL_SYSTEM,
        description = "积分服务：按业务幂等键为指定用户增加积分")
public interface IUserPointsDependency extends IDependency {
    void increasePoints(IncreasePointsCommand command);   // command 携带 bizId 幂等键
}
```

```java
@Component
public class UserPointsDependencyAdapter
        extends AbstractIdempotentWriteGateway<IncreasePointsCommand, Void, PointsRequest, PointsResponse, String>
        implements IUserPointsDependency {

    @Override
    public void increasePoints(IncreasePointsCommand command) {
        write(command);                                    // 先查后写，bizId 命中则短路
    }

    @Override
    protected String uniqueKey(IncreasePointsCommand param) {
        return param.bizId();
    }
    // toExternalRequest / doWrite / queryByKey 等钩子封装真实调用与幂等查询
}
```

> **外部返回值转换后可入领域**：上面 `increasePoints` 是 `void`；若外部调用会返回标识符（如库存预占返回预占单号、支付返回流水号、实名认证返回认证流水号），同样由端口以**领域类型**返回。ACL 在 `toDomainResult` 完成响应转换后，该标识可作为聚合字段随本聚合事务落库：
>
> ```java
> @ExternalDependency(targetName = "inventory", type = DependencyType.EXTERNAL_SYSTEM,
>         description = "库存系统：按订单预占库存并返回预占单号")
> public interface IInventoryDependency extends IDependency {
>     /** 预占库存，返回预占单号（已由 ACL 转为领域值，可直接进聚合并持久化）。 */
>     String reserve(String sku, int qty);
>     /** 释放预占（逆向操作，须幂等）。 */
>     void release(String reserveNo);
> }
>
> // 聚合仅将其当作普通字段持有，不感知其来自远程
> public class Order extends AggregateRoot<Long> {
>     private String inventoryReservationNo;   // 预占单号：后续核销 / 释放 / 对账的依据
> }
> ```
>
> 单值标识符直接用 `String` / 基本类型承载即可，无需包装为值对象；仅当外部产物是复合结构（多字段组合）时才用值对象表达。

### 4.6 装配

端口与适配器均交由 Spring 管理：适配器 `@Component` 后即可被应用层按类型注入，无需额外 `@Bean`；`@ExternalDependency` 仅作元数据，不参与运行期装配。

## 5. 关键机制与避坑

- **`targetName` 必填、全局唯一**：是依赖关系的唯一标识，须与防腐适配器指向的外部目标一致（见 [core/dependency.md §2.1/§6](../core/dependency.md)）。声明叫 `inventory`、适配器指向 `stock`，架构血缘 / 可视化无法关联。
- **运行期不强制校验**：声明未实现 / 不可用也不会报错，不能当作「可用性保证」；端口注入缺失由容器负责（见 [core/dependency.md §3.3](../core/dependency.md)）。
- **仅标记「依赖了什么」**：远程调用、协议转换、异常分类归 ACL，禁止塞进依赖接口（见 [core/dependency.md §3.3](../core/dependency.md)）。
- **接口以 `I` 开头、继承 `IDependency`**：供架构扫描统一识别。
- **实现内容只做封装转发**：实现类不含业务计算、领域规则与复杂编排，业务逻辑归调用方或 ACL 转换环节（见 §4.1）。
- **实现位置按依赖目标选**：跨应用边界 → 基础设施层，同应用内聚合 → 应用层；写库归仓储、ES 异构归投影，不走 `IDependency`（见 §4.1）。
- **读另一个聚合数据按用途选路**：写侧决策用 `IDependency`，规则校验用 `IDomainService`（`BUSINESS_RULE`），查询展示用投影读源（跨表 JOIN 时才用 `I{Agg}ViewProjection`），三类对照见 §4.1。
- **`type` 默认 `AGGREGATE`**：跨系统边界显式声明 `EXTERNAL_SYSTEM`（见 [core/dependency.md §2.3](../core/dependency.md)）。
- **端口消费在应用层**：端口由应用层服务 / 事件订阅者构造注入消费；外部调用经事件订阅者 / 应用服务触发（见 [事件订阅领域服务落地模式](./event-subscriber-pattern.md)），**不进本聚合数据库事务**，避免外部不可用导致本地事务回滚风暴。
- **外部派生值可入领域**：被禁止进入领域模型的是**外部契约对象**（对方 `Response` / DTO），不是数据本身。外部返回值经 ACL 转换为领域值后，可作为聚合字段随本聚合事务落库（见 [core/dependency.md §3.4](../core/dependency.md)）。

> ⚠️ **`targetName` 不一致是高频坑**：声明与实现用同一全局唯一 `targetName`，否则依赖可视化 / 架构分析无法把声明与实现关联起来。

## 6. 常见反模式

| 反模式 | 问题 | 正确做法 |
| --- | --- | --- |
| 领域层直接写 HTTP / RPC 调用 | 违反分层与依赖倒置，领域模型耦合远程细节 | 定义 `I{目标}Dependency` 端口 + 基础设施 ACL 适配器 |
| 把外部契约对象（对方 `Response` / DTO）直接作为聚合字段 | 外部契约污染领域，对方改版本即破坏本聚合 | ACL `toDomainResult` 转为领域值后再入聚合（见 [core/dependency.md §3.4](../core/dependency.md)） |
| `targetName` 命名与适配器目标不一致 | 架构血缘 / 可视化关联失败 | 声明与实现用同一全局唯一 `targetName` |
| 把 `@ExternalDependency` 当运行时可用性保证 | 实则不校验，误以为缺依赖会被拦截 | 端口注入缺失由容器负责，声明只管血缘 |
| 把调用行为 / 异常分类写进依赖接口 | 声明与调用职责混用 | 接口只定义方法签名；实现侧封装转换与 `AclExceptions` |
| 只写 ACL 适配器不声明 | 失去架构血缘与依赖分析 | 先定义 `I{目标}Dependency` 端口，再实现适配器 |
| 一个接口塞多个目标 / 多个外部系统 | 血缘无法细分、难以替换 | 一目标一端口（一接口一职责） |
| 写外部不幂等 | 重复事件导致积分重复发放等 | 继承 `AbstractIdempotentWriteGateway`，以 `bizId` 先查后写 |
| 把业务计算 / 领域规则写进依赖实现 | 实现变厚、职责混淆，难以替换与测试 | 实现只做封装转发，业务逻辑归调用方或 ACL 转换环节（见 §4.1） |
| 把同应用内聚合依赖的实现放基础设施层 | 基础设施层反向依赖应用层，包依赖结构被破坏 | 放应用层，由应用层桥接转发（见 §4.1） |
| 用 `IDependency` 表达写库 / ES 异构 | 与仓储 / 投影概念重叠，语义失真 | 写库用仓储，ES 异构用投影（见 §4.1） |

## 7. 下一步

- [领域服务落地模式](./domain-service.md)：`@DomainService` 与 `@ExternalDependency` 对称——一个声明能力，一个声明外部依赖
- [事件订阅领域服务落地模式](./event-subscriber-pattern.md)：订阅者如何经领域端口（`IDependency`）触发外部写
- [聚合设计原则](./aggregate-design.md)：聚合边界与 ID 引用
- [核心：外部依赖声明](../core/dependency.md)：`@ExternalDependency` / `IDependency` / `DependencyType` 全量机制与约束
- [核心：防腐层（ACL）](../core/acl.md)：`AbstractQueryGateway` / `AbstractWriteGateway` / `AbstractIdempotentWriteGateway` / `ExternalCall` / `AclExceptions`
- [MyBatis 集成](../integration/mybatis.md)：端口与适配器的装配

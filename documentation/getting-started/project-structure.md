# 推荐项目结构

> 本文介绍使用 Pragmatic DDD 框架时的**推荐项目分包方式**，帮助你把代码落到正确的层与包中。
> 分包以**聚合（Aggregate）**为第一级目录，按四层模型（领域 / 应用 / 基础设施 / 用户接口）组织。

## 1. 概述

### 1.1 这份文档讲什么

当你引入 `pragmatic-ddd` 框架后，本框架要求业务代码按四层模型组织。本文说明每一层**放什么、怎么分包、有哪些使用边界**，让你在新建聚合或模块时有可直接照抄的结构。

### 1.2 四层模型与依赖方向

| 层 | 职责 | 你在该层主要编写的内容                                                                                      | 不要在该层放的东西 |
|----|------|-------------------------------------------------------------------------------------------------------------|--------------------|
| 领域层 Domain | 业务原子零件与契约 | 聚合/实体/值对象、仓储接口、领域事件、规则、投影、领域服务接口、外部依赖**声明**、参数对象                  | SQL/ORM、RPC、MQ 发送、事务、框架配置、协议 DTO、Input |
| 应用服务层 Application | 编排领域逻辑、汇聚依赖 | Input、WriteService/ReadService、Factory/Updater/Resolver、四类原子领域服务**实现**、规则组装、事件订阅登记 | 直接 `new` 基础设施实现、聚合根业务行为、SQL/ORM |
| 基础设施层 Infrastructure | 技术实现，落地领域层契约 | Repository、投影源（Source）/ 物化器、DAO/Mapper、ACL 网关、配置源                                            | 业务逻辑、领域规则、状态判定 |
| 用户接口层 UI | 协议适配与参数转换 | Controller、协议 Request/Response、双向转换                                                                 | 业务编排、聚合调用、仓储直连 |

```text
依赖方向：UI → Application → Domain ← Infrastructure
（基础设施层实现领域层定义的接口，即依赖倒置）
```

### 1.3 标准目录结构（总览）

```text
com/yourcompany/{module}/
├── api/{agg}/            # UI：cmd/ query/ dto/（协议 Request / Response）
├── controller/{agg}/     # UI：{Agg}Controller
├── application/{agg}/    # Application
│   ├── {Agg}WriteService.java      # 命令应用服务（外层）
│   ├── {Agg}ReadService.java       # 查询应用服务（外层）
│   ├── input/            # {Action}Input（业务语义入参）
│   ├── service/          # 四类原子领域服务实现（每文件一能力）
│   ├── rule/             # {Agg}RuleAssembler（规则表组装）
│   ├── subscriber/       # {Agg}EventSubscriberRegistry（事件订阅登记）
│   └── factory/ updater/ resolver/
├── domain/{agg}/         # Domain（无 acl/ 包）
│   ├── model/ projection/ repository/          # projection/ 内含 replica/ 子目录（副本：版本 / 补偿契约）
│   ├── rule/ event/ dependency/ service/
│   ├── config/ operation/ param/
└── infrastructure/                 # Infrastructure（类型优先：persistent / dependency / config）
    ├── persistent/{agg}/             # 持久化：repository/ + projection/（projection/ 内含 projector/ searcher/ reducer/ replica/）
    ├── dependency/{agg}/             # 防腐网关（外部依赖 ACL 执行模板），跨聚合共享的放 dependency/shared/
    └── config/                       # 技术配置：通用放外层，绑定聚合的放 config/{agg}/
```

> ⚠️ **分包维度**：领域层/应用层以聚合 `{agg}` 为第一级目录（如 `order/`、`product/`），让单个聚合的契约与编排内聚成块；**基础设施层以类型（`persistent`/`dependency`/`config`）为第一级、聚合为第二级**，便于把通用技术配置与跨聚合共享适配器抽成单一来源。基础设施层下的叶子包（`repository/`、`projection/`、`dependency/`、`config/`）仍与领域层同名镜像。不同聚合之间不共享包或实体；聚合间通信优先使用领域事件。

---

## 2. 各层包结构与职责

### 2.1 领域层（Domain）

**路径**：`domain/{agg}/`
**依赖说明**：只依赖 JDK 与框架核心抽象（`pragmatic-ddd-core`），不依赖 Spring / MyBatis / MQ 等具体技术。

#### 2.1.1 分包与契约

> 本表只作导览；某个类该落哪个包的**判据**以 [聚合目录落地骨架](../best-practices/aggregate-structure.md) §3.1 落点判据表为唯一权威（硬约束 15）。

| 包 | 你放的内容 | 继承/注解的框架类型 | 说明 |
|----|-----------|---------------------|------|
| `model/` | 聚合根、实体、值对象、`enums/`、`valueobject/` | `AggregateRoot` | 业务数据与行为载体 |
| `repository/` | `I{Aggregate}Repository` | `IRepository<ID,T>` | 写模型持久化契约（仅接口） |
| `projection/` | `{Agg}Projection`（sealed 基类）、具体投影、`I{Agg}{Store}Source`（源端口）、`query/` 条件族 | `IAggregateProjection`、`IProjectionByIdSearcher` / `IOneQuerySearcher` / `IListQuerySearcher` / `IPagedQuerySearcher` | 读模型视图 + 源端口 + 查询条件族。源端口按需 `extends` 查询族，声明「这份副本能被怎么查」；**对账能力由源实现 `IReadModelReplica`，不另下沉领域接口** |
| `rule/` | `{Agg}Rule`、`{Agg}RuleRegistry` | `EntityRule`、`BrokenRuleRegistry` | 规则容器（`extends EntityRule`，规则在 `public init()` 中注册）+ 消息码注册表 |
| `event/` | `{Agg}{Action}Event` | `IDomainEvent` | 领域业务事实（事件定义） |
| `dependency/` | `I{External}Dependency` | `@ExternalDependency` | **仅声明**本聚合依赖哪些外部目标（聚合 / 系统 / 中间件的端口契约，不写实现）；实现按目标分：同应用内聚合放 `application/{agg}/dependency/`，跨应用边界放 `infrastructure/dependency/{agg}/`（见[外部依赖声明](../best-practices/dependency-declaration.md) §4.1） |
| `service/` | `I{Agg}{Ability}` | `@DomainService` | 领域服务接口，四类（见 2.1.3） |
| `config/` | `{Agg}Configuration` | `AbstractConfiguration` | 语义化配置门面（只读） |
| `operation/` | `{Agg}OperationRegistry` | `OperationRegistry` | 操作驱动建模时暴露（内部 `static final EntityOperation` 常量，非独立子类） |
| `param/` | `{Agg}InitData` / `{Agg}{Action}Data` | `IParamObject` | 实体构造 / 业务方法入参（命名用 `*Data`，不用 `*Param`；**不放 `model/`**） |

#### 2.1.2 包结构示例

```text
domain/{agg}/
├── model/                          # 聚合根 / 实体 / 值对象
│   ├── Order.java                  # 聚合根，承载业务数据与行为
│   ├── OrderItem.java              # 实体
│   ├── enums/OrderStatus.java      # 枚举值对象
│   └── valueobject/                # 值对象
│       ├── Address.java
│       └── Money.java
├── repository/AbstractOrderRepository.java   # 继承 AbstractRepository<ID, T>，注入用（可选再抽 IOrderRepository 端口）
├── projection/                     # 投影子系统：读模型视图形态 + 源端口 + 查询条件族
│   ├── IOrderProjection.java        # sealed 基类，实现 IAggregateProjection（含 id+version+子实体）
│   ├── OrderSummaryProjection.java  # permits 于 IOrderProjection
│   ├── OrderDetailProjection.java
│   ├── OrderItemProjection.java     # 子实体投影（被聚合根投影包裹，自身不实现 IAggregateProjection）
│   ├── IOrderESSource.java          # 源端口：按需 extends 查询族（本例四族全能力）+ getReducer
│   ├── IOrderRedisSource.java       # 源端口：仅 extends IProjectionByIdSearcher（主键直取）
│   └── query/                       # 三族查询条件（sealed interface + record）
│       ├── OrderOneQuery.java
│       ├── OrderListQuery.java
│       └── OrderPageQuery.java
├── rule/                           # 规则容器 + 消息码注册表
│   ├── OrderRule.java              # 继承 EntityRule<Order>，在 public init() 中 addRule
│   └── OrderRuleRegistry.java      # 继承 BrokenRuleRegistry（public + INSTANCE 单例）
├── event/                          # 领域事件（业务事实）
│   ├── OrderCreatedEvent.java
│   └── OrderPaidEvent.java
├── dependency/                     # 外部依赖声明（仅端口，@ExternalDependency 接口）
│   ├── IInventoryDependency.java
│   └── IUserDependency.java
├── service/                        # 领域服务接口（四类，每文件一能力）
│   ├── IOrderIdGenerator.java      # @DomainService(CAPABILITY_PROVIDER)
│   ├── IOrderItemAmountRule.java   # @DomainService(BUSINESS_RULE)
│   ├── IOrderTotalPriceCalculator.java # @DomainService(ATTRIBUTE_CALCULATOR)
│   └── IOrderCreatedNoticeWarehouseHandle.java # @DomainService(EVENT_SUBSCRIBER)
├── config/OrderConfiguration.java           # 继承 AbstractConfiguration
├── operation/OrderOperationRegistry.java     # 继承 OperationRegistry（static final EntityOperation 常量）
└── param/                          # 参数对象（命名 *Data，不落 model/）
    ├── OrderInitData.java
    └── OrderUpdateAddressData.java
```

#### 2.1.3 领域服务四类（`@DomainService(category=...)`）

接口写在领域层 `service/`，实现写在应用层 `service/`（详见 2.2）。

| 分类 | 含义 | 接口定义位置 | 实现位置 |
|------|------|--------------|----------|
| `CAPABILITY_PROVIDER` | 领域能力供给 | 领域层 `service/` | 应用层 `service/` |
| `BUSINESS_RULE` | 单条业务规则校验 | 领域层 `service/` | 应用层 `service/` |
| `ATTRIBUTE_CALCULATOR` | 属性计算 | 领域层 `service/` | 应用层 `service/` |
| `EVENT_SUBSCRIBER` | 事件订阅处理 | 领域层 `service/` | 应用层 `service/` |

#### 2.1.4 使用前须知（领域层）

> ⚠️ **领域层没有 `acl/` 包**：领域层 `dependency/` 只声明外部依赖端口，不写实现。实现按目标分：跨应用边界（外部系统 / 中间件）的防腐（ACL）实现放基础设施层 `infrastructure/dependency/{agg}/`；同应用内其他聚合的桥接实现放应用层 `application/{agg}/dependency/`。
>
> ⚠️ **投影要闭合**：子实体/值对象投影必须由聚合根级投影（含 `id` + `version`）包裹；根投影实现 `IAggregateProjection`，子投影不实现。
>
> ⚠️ **`operation/` 可选，按需启用**：`EntityOperation` 用注册表常量声明，不要为每个操作建一个子类文件。是否启用操作体系按下面判据（满足任一条 → 启用；都不满足 → `operationRegistry()` 返回 `null`）：

| 是否需要 | 启用操作体系（`operationRegistry()` 返回 `INSTANCE`） | 不启用（返回 `null`） |
| --- | --- | --- |
| 事件因果追溯（事件要带 `operationCode`） | 需要 → 启用 | 不需要 |
| 规则按操作激活（`hasOperation` / `hasAnyOperation` / `hasExceptOperation`） | 需要 → 启用 | 不需要 |
| 仓储按操作细化 SQL / 审计 | 需要 → 启用 | 不需要 |

不启用的后果：事件的 `operationCode` 为 `null`、不可调用 `recordOperation`（调用抛 `OperationException`）、规则不能按操作激活；业务方法里仍按"先 `recordOperation` 后 `collectEvent`"的写法仅在启用时才成立（未启用时直接 `collectEvent`，见 [核心：领域事件 §2](../core/domain-events.md)）。详见 [操作注册表设计](../best-practices/operation-registry-design.md)。

#### 2.1.5 代码示例

```java
// domain/order/model/Order.java
public class Order extends AggregateRoot<Long> { ... }

// domain/order/rule/OrderRule.java
public class OrderRule extends EntityRule<Order> { ... }

// domain/order/event/OrderCancelledEvent.java
public class OrderCancelledEvent extends BaseDomainEvent { ... }
```

---

### 2.2 应用服务层（Application）

**路径**：`application/{agg}/`
**依赖说明**：依赖领域层，并通过框架注入基础设施层实现（不要自己 `new` 实现类）。

#### 2.2.1 包结构与职责

| 包/文件 | 内容 | 位置 | 说明 |
|---------|------|------|------|
| `{Agg}WriteService` | 命令应用服务 | `application/{agg}/` 外层 | 实现 `ICommandApplicationService`，一个聚合根一个 |
| `{Agg}ReadService` | 查询应用服务 | `application/{agg}/` 外层 | 实现 `IQueryApplicationService`，返回 Projection |
| `input/` | `{Action}Input` | 子包 | 业务语义入参，与协议无关 |
| `service/` | 四类原子领域服务**实现** | 子包 | 实现领域层 `service/` 接口，每文件一能力 |
| `factory/` | `{Agg}Factory` | 子包 | 创建场景 Input→实体编排（一个聚合根一个） |
| `updater/` | `{Agg}{Action}Updater` | 子包 | 修改场景 Input→实体编排（按动作拆分） |
| `resolver/` | `{Field}Resolver` | 子包 | 单字段计算，实现 `IEntityPropertyResolver` |
| `rule/` | `{Agg}RuleAssembler` | 子包 | 把各 `BUSINESS_RULE` 串成 `EntityRule` |
| `subscriber/` | `{Agg}EventSubscriberRegistry` | 子包 | 登记本聚合关注的事件与订阅者（引用 `service/` 实现） |

#### 2.2.2 包分工

- `service/`：原子能力零件（CAPABILITY/RULE/ATTRIBUTE/EVENT_SUBSCRIBER），纯原子可复用。
- `rule/`：把 `service/` 的 `BUSINESS_RULE` 串联进 `EntityRule`，本身不承载单条校验。
- 外部依赖（防腐层）按目标落位：跨应用边界在基础设施层 `dependency/`，同应用内聚合在应用层 `dependency/`；应用服务/订阅者只注入领域依赖端口（`I{目标}Dependency`），不直接依赖具体网关实现，网关之间不相互依赖。
- `subscriber/`：把本聚合事件与 `service/` 的 `EVENT_SUBSCRIBER` 处理器登记为清单，不重复实现。

#### 2.2.3 包结构示例

```text
application/{agg}/
├── OrderWriteService.java           # 命令应用服务（外层）
├── OrderReadService.java            # 查询应用服务（外层）
├── input/                           # 业务语义入参
│   ├── CreateOrderInput.java
│   └── CancelOrderInput.java
├── service/                         # 四类原子领域服务实现（每文件一能力）
│   ├── OrderIdGenerator.java        # 实现 IOrderIdGenerator（CAPABILITY_PROVIDER）
│   ├── OrderItemAmountRule.java     # 实现 IOrderItemAmountRule（BUSINESS_RULE）
│   ├── OrderTotalPriceCalculator.java  # 实现 IOrderTotalPriceCalculator（ATTRIBUTE_CALCULATOR）
│   └── OrderCreatedNoticeWarehouseHandle.java  # 实现 IOrderCreatedNoticeWarehouseHandle（EVENT_SUBSCRIBER）
├── factory/OrderFactory.java
├── updater/OrderCancelUpdater.java
├── resolver/TotalPriceResolver.java
├── rule/OrderRuleAssembler.java     # 串成 OrderRule
└── subscriber/OrderEventSubscriberRegistry.java
```

#### 2.2.4 代码示例

```java
// application/order/OrderWriteService.java
public class OrderWriteService extends AbstractApplicationService
        implements ICommandApplicationService { ... }

// application/order/OrderReadService.java
public class OrderReadService implements IQueryApplicationService { ... }
```

---

### 2.3 基础设施层（Infrastructure）

**路径**：`infrastructure/{type}/{agg}/`，其中 `{type}` 取 `persistent` / `dependency` / `config` 三者之一，`{agg}` 为聚合名。叶子包与领域层定义包**同名镜像**（如领域层 `repository/` ↔ 基础设施层 `persistent/{agg}/repository/`、`projection/` ↔ `persistent/{agg}/projection/`，`reducer/`、`replica/` 作为 `projection/` 的子目录在两层一致；基础设施层另有 `projector/`、`searcher/` 两个按读侧角色划分的实现子包）。
**依赖说明**：引入 `pragmatic-ddd-mybatis` / `pragmatic-ddd-rocketmq` / `pragmatic-ddd-kafka` 等集成包，实现领域层定义的 SPI 接口。

> **为什么基础设施按"类型 → 聚合"组织**：基础设施多为技术落地的"管道"（数据源、RPC、MQ、事务、TypeHandler），其中大量配置与防腐适配器可被多个聚合**共享**。先按类型聚类、再下挂聚合，便于把通用技术配置（`config/` 外层）与跨聚合共享适配器（`dependency/shared/`）抽离成单一来源，避免每个聚合各放一份；而领域层/应用层以聚合为第一级，是为了让单个聚合的契约与编排内聚成块。

#### 2.3.1 包与契约

| 包 | 对应领域层 | 你实现的契约 | 归属 |
|----|-----------|--------------|------|
| `persistent/{agg}/repository/` | `repository/` | `IRepository` | 持久化（主存储） |
| `persistent/{agg}/projection/projector/` | `projection/` | `{Agg}{Store}Projector`（继承 `AbstractAggregateProjector`） | 持久化（聚合 → 投影的纯映射） |
| `persistent/{agg}/projection/searcher/` | `projection/query/` | 无状态条件翻译工厂（如 `OrderEsConditionFactory`） | 持久化（条件族 → 存储查询 DSL 的纯函数，可选；检索实现本身落在源内） |
| `persistent/{agg}/projection/reducer/` | `projection/` | `IReducer<S, X>` | 持久化（全量投影 → 业务子投影，Java 内存裁剪） |
| `persistent/{agg}/projection/replica/` | `projection/` | `{Agg}{Store}Source`（继承 `AbstractProjectionSource`，`implements` 领域源端口，源自身即副本） | 持久化（写读对账一体源：materialize/purge + 查询族检索 + readVersion/rebuild） |
| `dependency/{agg}/` | （外部依赖统一承载） | `ExternalCall`/`Abstract*Gateway`/`Acl*` 异常 | 外部依赖 ACL 执行模板：封装远程调用（纯技术通道） |
| `dependency/shared/` | — | — | 跨聚合共享的防腐适配器（可选，避免多聚合各放一份） |
| `config/` | — | — | 通用技术配置（数据源/Redis/ES/MQ/发号/Outbox/事务抽象），放外层 |
| `config/{agg}/` | `config/` | `IConfigurationSource`、聚合专属 TypeHandler 注册 | 绑定聚合的配置（如投影装配、订单专属 TypeHandler） |

#### 2.3.2 框架已提供的能力（你无需自己建包）

- **消息发布**：`IEventPublisher` + 集成包 `RocketMqEventManager` 等；你只需引入集成包并配置即可，不要自建 `event/` 包。
- **读模型对账**：`Reconciler` / `ReconciliationManager` / `ReconciliationRegistry` / `IReadModelReplica` 随 core 提供；你在 `projection/replica/` 实现写读对账一体的 `{Agg}{Store}Source`（继承 `AbstractProjectionSource`，覆写 `readVersion` / `rebuild`）即可——**源自身即副本，无需另建版本解析器 / 补同步器**，不要自建 `reconciliation/` 包。

#### 2.3.3 包结构示例

```text
infrastructure/
├── persistent/order/                       # 持久化（类型 / 聚合）
│   ├── repository/
│   │   ├── OrderRepository.java            # 继承 AbstractOrderRepository（不加 Impl 后缀）
│   │   └── OrderMapper.java                # MyBatis Mapper
│   └── projection/
│       ├── projector/                       # 聚合 → 投影（纯映射）
│       │   ├── OrderEsProjector.java        # 继承 AbstractAggregateProjector
│       │   └── OrderCacheProjector.java
│       ├── searcher/                        # 条件族 → 存储查询 DSL（无状态纯函数，可选）
│       │   └── OrderEsConditionFactory.java
│       ├── reducer/                         # 全量投影 → 业务子投影（内存裁剪）
│       │   ├── OrderSummaryReducer.java     # implements IReducer<OrderEsProjection, OrderSummaryProjection>
│       │   └── OrderCacheSummaryReducer.java
│       └── replica/                         # 写读对账一体源（源自身即副本）
│           ├── OrderEsSource.java           # 继承 AbstractProjectionSource，implements IOrderESSource
│           └── OrderRedisSource.java        # 继承 AbstractProjectionSource，implements IOrderRedisSource
├── dependency/                             # 防腐层（类型 / 聚合）
│   ├── order/
│   │   ├── InventoryGateway.java           # 封装远程调用（纯技术通道）
│   │   └── PaymentGatewayClient.java       # RPC Client
│   └── shared/                             # 跨聚合共享的防腐适配器（可选）
│       └── UserGateway.java
└── config/                                 # 技术配置（类型优先）
    ├── MySqlConfig.java                    # 通用：数据源/会话工厂/事务（不依赖任何聚合）
    ├── ElasticSearchConfig.java
    ├── RedisConfig.java
    ├── RocketMQConfig.java
    └── order/                              # 绑定订单的配置
        ├── OrderMybatisTypeHandlerConfig.java  # 订单专属 TypeHandler 注册
        └── OrderReconciliationConfig.java      # 订单专属对账接线（登记聚合仓储）
```

::: tip 引入 `pragmatic-ddd-spring-boot` 后
上述目录中的**框架胶水类**（事件总线装配、Outbox 链路、事务抽象、号段机制装配、就绪后启动）可整体省去，只保留 `MySqlConfig`、`RedisConfig`、`ElasticSearchConfig` 等环境与聚合专属配置；业务仍需提供的领域知识 Bean（`ITopicResolver`、`IdGeneratorDefinition`、聚合 `TypeHandlerDeclaration`）不受影响。对照清单见 [Spring Boot Starter 集成 §10 接入前后对比](./../integration/spring-boot.md)。
:::

#### 2.3.4 使用前须知（基础设施层）

> ⚠️ **实现类不加 `Impl` 后缀**：如 `OrderRepository`（而非 `OrderRepositoryImpl`）。
>
> ⚠️ **基础设施层不要建 `event/`、`reconciliation/` 包**：消息发布与对账由框架提供（领域层仍需 `domain/{agg}/event/` 放领域事件定义，见 §2.1.2）。
>
> ⚠️ **不要建 `remote/` 等技术类型包**：远程调用统一归入 `dependency/{agg}/`（ACL 执行模板）；被多聚合复用时放 `dependency/shared/`，不要在每个聚合下各放一份。
>
> ⚠️ **配置按"是否绑定聚合"分内外层**：数据源/Redis/ES/MQ/发号/Outbox/事务抽象等**通用技术配置放 `config/` 外层**；仅绑定某聚合的（如投影装配、聚合专属 TypeHandler）才放 `config/{agg}/`。通用配置不要 `import` 任何 `domain.{agg}.*` 类，保持可跨聚合复用。

#### 2.3.5 代码示例

```java
// infrastructure/persistent/order/repository/OrderRepository.java
public class OrderRepository extends AbstractOrderRepository { ... }   // 继承领域基类，非直接 implements IRepository

// 事件管理器由框架集成包提供，引入 pragmatic-ddd-rocketmq 并配置 RocketMqEventManager 即可
```

---

### 2.4 用户接口层（User Interface）

**路径**：`api/{agg}/` + `controller/{agg}/`

#### 2.4.1 包结构示例

```text
api/{agg}/
├── cmd/{Action}Request.java         # 写操作协议入参
├── query/{Action}Request.java       # 读操作协议入参
└── dto/{Entity}Response.java        # 协议出参
controller/{agg}/
└── {Agg}Controller.java
```

#### 2.4.2 转换边界

> ⚠️ **Request ≠ Input**：Request 在 Controller 转成 Input（入向）。
> **Response ≠ Projection**：Projection 在 Controller 转成 Response（出向）。
> Controller 不得直接调聚合或仓储，必须经应用服务层。

```java
// controller/order/OrderController.java
@RestController
@RequestMapping("/orders")
public class OrderController {
    private final OrderWriteService writeService;
    private final OrderReadService readService;
    // Request → Input（入向）、Projection → Response（出向）
}
```

---

## 3. 关键机制与避坑指南

### 3.1 依赖倒置（DIP）

领域层定义所有契约接口（`IRepository`、`I{Agg}{Store}Source` 投影源端口、`@ExternalDependency` 端口等）；基础设施层实现这些接口（含写读一体的 `{Agg}{Store}Source` 继承 `AbstractProjectionSource`）；应用层通过接口注入依赖。依赖方向为 `UI → Application → Domain ← Infrastructure`，领域层不感知任何外层。

### 3.2 防腐层（ACL）怎么放

外部依赖端口**声明**在领域层 `dependency/`（仅 `@ExternalDependency` 接口），**实现**按依赖目标分两处：跨应用边界（外部系统 / 中间件）的 ACL 网关放基础设施层 `infrastructure/dependency/{agg}/`（封装远程调用，纯技术通道），被多聚合复用的网关放 `infrastructure/dependency/shared/`；同一应用内另一个聚合的桥接实现放应用层 `application/{agg}/dependency/`（注入对方应用服务完成调用，避免基础设施层反向依赖应用层）。订阅者 / 应用服务按类型注入对应实现，网关之间不相互依赖（见[外部依赖声明落地模式](../best-practices/dependency-declaration.md) §4.1）。

### 3.3 读写分离路径

- **写操作**：必经聚合根（由框架 `ICommandExecutor` / `IUnitOfWork` 封装持久化）。
- **读操作**：绕过聚合根，经投影 `projection/` + 基础设施层 `projection/` 从异构存储查询。

### 3.4 框架替你做好的事

| 能力 | 由谁提供 | 你需要做的 |
|------|----------|------------|
| 消息发布 `IEventPublisher` | 框架 + 集成包 | 引入并配置，不建 `event/` 包 |
| 读模型对账 `Reconciler` 等 | core | 源继承 `AbstractProjectionSource` 并覆写 `readVersion` / `rebuild`，不建 `reconciliation/` 包 |

> ⚠️ **易错点**：在基础设施层 / 应用层新建 `event/`、`reconciliation/`、`acl/`（领域层）、`remote/` 包，都属于放错位置（领域层 `domain/{agg}/event/` 放领域事件定义是**正常且必须的**）。消息发布与对账引擎由框架提供，你只需引入/配置，或在 `projection/replica/` 实现写读对账一体的 `{Agg}{Store}Source`（覆写 `readVersion` / `rebuild`）。

---

## 4. 层间使用边界（速记清单）

1. 领域层不放 SQL/ORM/RPC/MQ/事务/框架配置，且**没有 `acl/` 包**；领域层 `dependency/` 只声明外部依赖端口。
2. UI Controller 不直接连仓储或聚合，必须经应用服务层。
3. 应用层不要 `new` 基础设施实现类，用接口注入（DIP）。
4. Request/Input、Projection/Response 必须分开，转换只在 Controller 发生。
5. 写操作必经聚合根（框架 `ICommandExecutor` / `IUnitOfWork` 封装）。
6. 读操作绕过聚合根，经投影从异构存储查询。
7. 四类原子领域服务实现统一在 `application/{agg}/service/`，每文件一能力。
8. 外部依赖端口声明在领域层 `dependency/`；实现按目标分：跨应用边界的 ACL 网关在基础设施层 `infrastructure/dependency/{agg}/`（多聚合复用的放 `infrastructure/dependency/shared/`），同应用内其他聚合的桥接实现在应用层 `application/{agg}/dependency/`。
9. `rule/` 只组装规则表，不承载单条校验；`subscriber/` 只登记订阅清单，引用 `service/` 实现，不重复实现。
10. 聚合间通信优先领域事件，不共享包/实体。
11. Event Publisher 与对账引擎由框架提供，业务侧不落地 `event/`、`reconciliation/` 包。
12. 基础设施层实现类不加 `Impl` 后缀；远程调用统一归入 `dependency/`，不建 `remote/`。

---

## 5. 多模块项目（按层拆分）

大型项目可把四层从「包级约定」升级为「Maven 模块级隔离」：每层一个模块，模块内部仍遵循上述对应层的分包：

```text
order-service/
├── order-domain/           # 领域层（只依赖 pragmatic-ddd-core，零框架依赖）
├── order-application/      # 应用层
├── order-infrastructure/   # 基础设施层
├── order-controller/       # 接口层（Controller + api/）
└── order-bootstrap/        # 装配模块（Spring Boot，唯一可执行）
```

> ⚠️ **模块切分的完整规格见 [分层多模块项目结构](../best-practices/multi-module-layout.md)**：模块依赖矩阵、同根包映射、构建配置与跨 jar 装配契约均以该文为唯一权威（本节只作导览）。
>
> ⚠️ **领域层零框架依赖**：`order-domain` 模块只依赖 `pragmatic-ddd-core`（仅 Lombok provided），不依赖 Spring / MyBatis / MQ，保证领域逻辑纯净可测。

---

## 6. 总结速查

| 层 | 路径 | 你主要写的内容                                                       | 最易犯的错 |
|----|------|----------------------------------------------------------------------|------------|
| 领域 Domain | `domain/{agg}/` | 业务原子零件 + 契约接口                                              | 建了 `acl/` 包；在领域层写 SQL/RPC/MQ；`dependency/` 写了实现 |
| 应用 Application | `application/{agg}/` | Input/WriteService/ReadService、四类服务实现、规则组装、事件订阅登记 | `new` 基础设施实现；在 `rule/`、`subscriber/` 重复实现逻辑 |
| 基础设施 Infrastructure | `infrastructure/{type}/{agg}/`（类型优先：persistent/dependency/config；叶子包同名镜像领域层） | 持久化、查询、ACL 网关、配置源                                       | 实现类加 `Impl`；建 `event/`、`reconciliation/`、`remote/` 包；通用配置 `import` 聚合类；共享适配器重复放置 |
| 用户接口 UI | `api/{agg}/` + `controller/{agg}/` | 协议 Request/Response、双向转换                                      | Controller 直连聚合/仓储；Request 与 Input、Projection 与 Response 混用 |

**新建聚合时你需要落地的清单**
- 领域层：聚合/实体/值对象/枚举、仓储接口、投影（含 `projection/replica/` 的副本读侧窄化契约、`I{Agg}{Store}Source` 投影源端口按需 `extends` 查询族）、`IAggregateProjection`、领域事件、规则、消息注册表、参数对象、领域服务接口（四类）、外部依赖声明接口（仅端口）。
- 应用层：Input、WriteService、ReadService、Factory、Updater、Resolver、原子领域服务实现、规则表组装、事件订阅登记。
- 基础设施层：Repository、投影源实现（`{Agg}{Store}Source` 继承 `AbstractProjectionSource`，覆写 `readVersion` / `rebuild`）、DAO/Mapper、dependency 网关（ACL 执行模板）、`IConfigurationSource`。
- 用户接口层：Controller、协议 Request/Response、双向转换。

# 框架 API 契约（防幻觉符号）

> **版本口径**：已发布 `3.0.0`（2026-12-04，tag `v3.0.0`）。框架仓 `pom.xml` 当前为开发版 `3.1.0-SNAPSHOT`，**不得写入消费方坐标**。
> **用途**：生成代码前，对任一不确定签名一律以本文件为准核实，禁止臆造接口签名。
> **自足性声明**：本文件（全限定 import + 精确方法签名）与 `bp/*.md`（骨架/范式）共同构成完整知识，**第三方仅凭 `kb/` 即可生成可编译代码，无需访问任何示例工程**。
> **包前缀**：Java 包一律 `io.pragmatic.ddd.*`，下表「全限定 import」列为**权威子包**，生成时照搬勿推（如 `IEnumValue` 在 `base` 而非 `base.enums`；`rules` 在 `io.pragmatic.ddd.rules` 而非 `base.rule`）。

## 目录

- [0. 版本与坐标](#0-版本与坐标)
- [1. 核心基类（领域层）](#1-核心基类领域层)
- [2. 注册表](#2-注册表)
- [3. 规则容器](#3-规则容器)
- [4. 枚举 / 参数对象 / 值对象](#4-枚举--参数对象--值对象)
- [5. 领域事件](#5-领域事件)
- [6. 领域服务与外部需求](#6-领域服务与外部需求)
- [7. 应用层](#7-应用层)
- [8. 仓储与 TrackedList](#8-仓储与-trackedlist)
- [9. 投影（读模型）](#9-投影读模型)
- [10. 异常](#10-异常)
- [11. 事件与广播基础设施](#11-事件与广播基础设施)
- [12. Outbox / 补偿 / 对账](#12-outbox--补偿--对账)
- [13. 配置与 MQ](#13-配置与-mq)
- [14. Spring Boot 自动装配](#14-spring-boot-自动装配)
- [15. MyBatis TypeHandler 与方言](#15-mybatis-typehandler-与方言)
- [16. 验证签名的方法](#16-验证签名的方法)
- [17. 防幻觉：不存在的符号](#17-防幻觉不存在的符号)

## 0. 版本与坐标

- `groupId = com.pragmatic-ddd`，Java 包前缀 `io.pragmatic.ddd.*`。两者不通用：**写 `pom.xml` 用前者，写 `import` 用后者**，不得互推。
- 版本取已发布 `3.0.0`；**不要从框架仓 `pom.xml` 反推**（当前 `3.1.0-SNAPSHOT`，依赖拉不到；开发版新增能力暂不收录）。
- **KB 内容口径**：本 KB 以已发布 `3.0.0` 的符号口径为准。`3.0.0` 已包含以下 2.3.0 轮次新增能力：`IEventRegistry.registerFanoutRoot` 与 `AbstractMQEventManager` 扇出 / 诊断扩展；RocketMQ `io.pragmatic.ddd.rocketmq.{grpc,remoting}.*` 子包、6 个消费规格 SPI 与 `pragmatic-ddd.event.rocketmq.protocol`；`ConfigurableTopicResolver` 的 `eventTopic(Class, String)` / `eventTopics(topic, Class...)` / `isExplicitlyConfigured`；`TrackedList` 四桶 API（`getUpdatedItems` / `replace` / `removeById` / `alignWith` / `hasPendingChanges`）。以上符号在 `2.2.0` 坐标下不可用。
- artifactId 清单唯一权威是 `pragmatic-ddd-bom/pom.xml` 的 `<dependencyManagement>`，未列出者一律不得使用。**无 `pragmatic-ddd-outbox` 模块**：Outbox 是 `pragmatic-ddd-mybatis` 的内置能力（见 `bp/outbox-config.md`）。

| 坐标 | 说明 |
| --- | --- |
| `com.pragmatic-ddd:pragmatic-ddd-bom:3.0.0` | 依赖管理 BOM（`<dependencyManagement>` 引入即可） |
| `com.pragmatic-ddd:pragmatic-ddd-core:3.0.0` | 核心（聚合/规则/事件/应用/仓储/投影基类） |
| `com.pragmatic-ddd:pragmatic-ddd-mybatis:3.0.0` | MyBatis 持久化集成（MySQL / PostgreSQL 双方言，**Outbox 亦在此模块内**） |
| `com.pragmatic-ddd:pragmatic-ddd-rocketmq:3.0.0` | RocketMQ 领域事件基础设施 |
| `com.pragmatic-ddd:pragmatic-ddd-kafka:3.0.0` | Kafka 领域事件基础设施 |
| `com.pragmatic-ddd:pragmatic-ddd-spring-boot:3.0.0` | Spring Boot 自动装配（含 Spring 桥接实现） |

## 1. 核心基类（领域层）

| 类 / 接口 | 全限定 import | 关键成员 | 注意 |
| --- | --- | --- | --- |
| `AggregateRoot<T>` | `io.pragmatic.ddd.base.AggregateRoot` | `recordOperation(EntityOperation)`；`markNew()`（置 `isNew=true`）、`markCreated()` / `markModified()`（审计时间戳，继承自 `AbstractEntity`）；`collectEvent(BaseDomainEvent)` / `collectEvent(BaseDomainEvent, EntityOperation)` / `collectEvent(Supplier<IDomainEvent>)`；`getDomainEvents()`；`hasOperation` / `hasAnyOperation` / `hasExceptOperation`；`requireExternal(IExternalRequirement)` + `getExternalRequirements()`；`satisfiesRule(IRule<?>)`；`throwBrokenRuleException()` / `throwBrokenRuleAggregateException()`；`getEntityId()` / `getOldVersion()` / `getNewVersion()` / `isNew()`；`clearWorkUnitState()`；`triggerDataSyncHook()` | 两个 `protected abstract`：`brokenRuleRegistry()`（不可返回 null）、`operationRegistry()`（返回 null = 不启用操作体系）；新建业务构造须与 `markCreated()` 一并调 |
| `AbstractEntity<T>` | `io.pragmatic.ddd.base.AbstractEntity` | `entityId` / `entityDelete` / `createdAt` / `updatedAt` / `createdBy` / `updatedBy`；`markCreated()` / `markModified()`（均 **protected**）；`equals` + `hashCode`（基于 entityId，勿覆盖） | 类上 `@Getter` + `@Setter(PROTECTED)`，父类已托管 |
| `IEntity<T>` | `io.pragmatic.ddd.base.IEntity` | `getEntityId()` | 标识契约 |

## 2. 注册表（领域层 rule / operation 子包）

| 类 | 全限定 import | 关键成员 | 注意 |
| --- | --- | --- | --- |
| `BrokenRuleRegistry` | `io.pragmatic.ddd.base.BrokenRuleRegistry` | `MessageCode.of(localCode, desc)`、`getRuleDescription(key)`（未注册返回空串） | 子类必须 `public`，反射扫描 `static MessageCode` 字段 |
| `OperationRegistry` | `io.pragmatic.ddd.operation.OperationRegistry` | `EntityOperation.of(code, desc)` | 子类必须 `public`；常量字段类型必须 `EntityOperation`（非 `IEntityOperation`）；常量声明在最终子类 |
| `MessageCode` | `io.pragmatic.ddd.base.MessageCode` | `of(localCode, desc)`、`localCode`、`description`（支持 `%s`/`%d` 占位） | 仅按 `localCode` 判等 |
| `EntityOperation` | `io.pragmatic.ddd.operation.EntityOperation` | `of(code, desc)`、`code`、`description` | 仅按 `code` 判等 |

## 3. 规则容器

| 类 / 接口 | 全限定 import | 关键成员 | 注意 |
| --- | --- | --- | --- |
| `EntityRule<T>` | `io.pragmatic.ddd.rules.EntityRule` | 构造 `EntityRule()`（failFast）/ `EntityRule(boolean failFast)`；`addRule(ICheckRule<T>, MessageCode)` / `addRule(ICheckRule<T>, MessageCode, IActiveRuleCondition<T>)`；`appendRule(ICheckRule<T>, MessageCode, MessageCode relative, RulePosition, IActiveRuleCondition<T>)`；`replaceRule(ICheckRule<T>, MessageCode old, MessageCode new[, IActiveRuleCondition<T>])`；`removeRule(MessageCode)`；`findRuleByMessageCode(MessageCode)` / `findRulesByMessageCode(MessageCode...)`；`allRuleItems()`；`reset()`；静态 `of(Function<T, RuleCheckResult>)`（**仅单参**） | 实现 `IRule<T>` + `IRuleBuild`；`requireOldEntity()` / `supplyOldEntity(T)` 为 protected，供框架取旧快照 |
| `ICheckRule<T>` | `io.pragmatic.ddd.rules.ICheckRule` | `@FunctionalInterface`：`RuleCheckResult check(T newModel, T oldModel)`；`default check(T newModel)` | 需新旧对比直接写双参 lambda；函数体返回 `RuleCheckResult.of(true)` / `RuleCheckResult.fail(params)` |
| `IActiveRuleCondition<T>` | `io.pragmatic.ddd.rules.IActiveRuleCondition` | `@FunctionalInterface`：`ActiveStatus status(T newModel, T oldModel)`；`default switchStatus(MessageCode)`（默认 `ACTIVE`）；`default status(T newModel)`；静态 `of(Function<T, ActiveStatus>)` / `of(BiFunction<T, T, ActiveStatus>)` | `addRule` 第三参传本接口实例，勿直接传 `ActiveStatus` |
| `AlwaysActiveRuleCondition<T>` | `io.pragmatic.ddd.rules.AlwaysActiveRuleCondition` | 恒返回 `ACTIVE` | 无常驻规则时用 |
| `ActiveStatus` | `io.pragmatic.ddd.rules.ActiveStatus` | `ACTIVE` / `INACTIVE` | 状态枚举 |
| `RuleCheckResult` | `io.pragmatic.ddd.rules.RuleCheckResult` | `of(boolean)`、`pass()`、`fail()`、`fail(Object[])`、`fail(Object[], boolean enableFormat)`、`isSatisfy()`、`getParams()`、`hasParams()`、`isAutoFormat()` | `check` 的返回类型 |
| `RuleItem<T>` / `RulePosition` | `io.pragmatic.ddd.rules.RuleItem` / `io.pragmatic.ddd.rules.RulePosition` | `RuleItem(ICheckRule<T>, MessageCode, IActiveRuleCondition<T>)`；`RulePosition.LAST` / `BEFORE` / `AFTER` | 仅 `appendRule` 定位时使用 |
| `IRuleBuild` | `io.pragmatic.ddd.rules.IRuleBuild` | `default init()`；`reset()` | `init()` 为 public 钩子（default 空实现），子类覆写 `public void init()` 注册规则；`reset()` 会调用它重建规则 |
| `IRule<T>` | `io.pragmatic.ddd.base.IRule` | `boolean satisfiesRule(T model)` | `AggregateRoot.satisfiesRule` / `execute(..., IRule<?>, ...)` 入参类型 |

## 4. 枚举 / 参数对象 / 值对象

| 类 / 接口 | 全限定 import | 关键成员 | 注意 |
| --- | --- | --- | --- |
| `IEnumValue<T, K extends Enum<?>>` | `io.pragmatic.ddd.base.IEnumValue` | `getValue()`（业务 code）、`getName()`（展示名）、`getDesc()` 默认等同 name | 领域枚举实现本接口；`code` 类型 T 任意；**无静态 `toParse`**（反序列化统一走 `EnumValueResolver`） |
| `IParamObject` | `io.pragmatic.ddd.base.IParamObject` | — | 纯数据容器标记，类上加 `@Data`，不继承领域基类 |
| `IValueObject` | `io.pragmatic.ddd.base.IValueObject` | —（空标记接口） | 仅供反射识别，**不承载行为契约**；勿在此接口上写 `equalityComponents` |
| `ValueObject` | `io.pragmatic.ddd.base.ValueObject` | `protected abstract Object[] equalityComponents()`；自带 final `equals`/`hashCode`/`toString` | 需结构相等性时继承本类（顺序敏感，不可为 null） |

## 5. 领域事件

| 类 | 全限定 import | 关键成员 | 注意 |
| --- | --- | --- | --- |
| `BaseDomainEvent` | `io.pragmatic.ddd.event.BaseDomainEvent` | `Event(String entityId)`；`entityId` / `eventId` / `occurredOn` 由基类承载；`operationCode` / `version` 由 `collectEvent` 回填 | 事件类仅 `@Getter`（无 setter）；`operationCode` / `version` 是 **public 字段**，直接赋值 `event.operationCode = ...`（**切勿调 `setOperationCode`**）；无参构造手写 `protected BaseDomainEvent()`；禁用 `@Data` / `@Builder` |
| `IDomainEvent` | `io.pragmatic.ddd.event.IDomainEvent` | 延迟事件 `Supplier<IDomainEvent>` 的产出类型 | — |
| `IDataSyncEvent` | `io.pragmatic.ddd.event.IDataSyncEvent` | `DataSyncAction getDataSyncAction()`；extends `IDomainEvent` | 只用于「聚合自身 → 副本」同步，**不跨应用** |
| `DataSyncAction` | `io.pragmatic.ddd.event.DataSyncAction` | `UPSERT` / `PURGE` | `PURGE` 只能由 `triggerDataSyncHook` 删除路径产生 |
| `BaseDataSyncEvent` | `io.pragmatic.ddd.event.BaseDataSyncEvent` | `protected BaseDataSyncEvent(String entityId, DataSyncAction)` / `protected BaseDataSyncEvent(String entityId, String eventId, Instant occurredOn, DataSyncAction)` / `protected BaseDataSyncEvent()`；`public DataSyncAction dataSyncAction`（默认 `UPSERT`） | **只带聚合标识，不含业务字段**；`dataSyncAction` 字段名是序列化契约，不得改名 |

## 6. 领域服务与外部需求

| 类 / 接口 | 全限定 import | 关键成员 | 注意 |
| --- | --- | --- | --- |
| `IDomainService` | `io.pragmatic.ddd.service.IDomainService` | `default DomainServiceCategory category()`（读类上的 `@DomainService`，未标注返回 `UNKNOWN`） | 领域层定义接口 + 标注注解，**应用层提供实现** |
| `DomainService` | `io.pragmatic.ddd.service.DomainService` | 注解：`DomainServiceCategory category()`、`String description() default ""`、`String targetName() default ""` | `@Target(TYPE)` + `@Retention(RUNTIME)`；订阅场景 `targetName` 填事件简单类名 |
| `DomainServiceCategory` | `io.pragmatic.ddd.service.DomainServiceCategory` | `EVENT_SUBSCRIBER` / `BUSINESS_RULE` / `ATTRIBUTE_CALCULATOR` / `CAPABILITY_PROVIDER` / `UNKNOWN` | 四类能力 + 向后兼容位 |
| `ICheckRuleService<T>` | `io.pragmatic.ddd.service.ICheckRuleService` | extends `IDomainService, ICheckRule<T>` | 外部校验契约（规则容器只注入它） |
| `IAttributeCalculatorService` | `io.pragmatic.ddd.service.IAttributeCalculatorService` | extends `IDomainService` | 属性计算契约，方法自定义 |
| `IEventSubscriberService<T extends IDomainEvent>` | `io.pragmatic.ddd.service.IEventSubscriberService` | extends `IDomainService, IHandle<T>` | 订阅实现落 `application/{agg}/service/` |
| `ICapabilityProviderService` | `io.pragmatic.ddd.service.ICapabilityProviderService` | extends `IDomainService`（空） | 领域工厂 / 能力供给 |
| `IExternalRequirement` | `io.pragmatic.ddd.base.IExternalRequirement` | `String code()` | 聚合声明「需外部配合的一件事」，实现为不可变 record；`code()` 是持久化路由键，跨版本稳定、不得由类名推导 |

## 7. 应用层

| 类 / 接口 | 全限定 import | 关键成员 | 注意 |
| --- | --- | --- | --- |
| `AbstractApplicationService` | `io.pragmatic.ddd.application.AbstractApplicationService` | `protected AbstractApplicationService(IEventManager, ICommandExecutor, Supplier<IUnitOfWork>)`；`protected T execute(T agg, IRule<?>, IRepository, Consumer<T>)`；`protected DryRunResult tryExecute(...)`（同参；不落库、不发事件，但会执行领域逻辑、改变聚合内存状态并清空暂存事件，试跑过的聚合实例必须丢弃）；`protected IUnitOfWork beginUnitOfWork()` | 三参构造**必须显式注入**，无默认构造器；`execute` / `tryExecute` 均 **protected**，不对应用服务外部暴露 |
| `ICommandApplicationService` / `IQueryApplicationService` | `io.pragmatic.ddd.application.ICommandApplicationService` / `.IQueryApplicationService` | 命令侧 / 查询侧标记接口 | 读侧不继承 `AbstractApplicationService` |
| `EntityFactory<T, C>` | `io.pragmatic.ddd.application.EntityFactory` | `T create(C command)` | 泛型边界 `T extends AggregateRoot<?>, C`，第一参是聚合根类型（不是 ID） |
| `EntityUpdater<T, C>` | `io.pragmatic.ddd.application.EntityUpdater` | `void apply(T, C)` | 不校验 / 不持久化 / 不发事件 |
| `IUnitOfWork` | `io.pragmatic.ddd.application.IUnitOfWork` | `AutoCloseable` | 由 `Supplier<IUnitOfWork>` 注入 |
| `CommandExecutor` / `AbstractCommandExecutor` | `io.pragmatic.ddd.application.CommandExecutor` / `.AbstractCommandExecutor` | 实现 `ICommandExecutor` | 业务侧一般不直接用 |
| `ICommandExecutor` | `io.pragmatic.ddd.application.ICommandExecutor` | `<ID, T extends AggregateRoot<ID>> T execute(...)`；`default DryRunResult tryExecute(...)` | 注入 `AbstractApplicationService` 的第二参 |
| `DryRunResult` | `io.pragmatic.ddd.application.DryRunResult` | `record DryRunResult(boolean passed, List<BrokenRule> brokenRules)`；`pass()` / `reject(List<BrokenRule>)` | `tryExecute` 返回类型 |
| `TransactionOperations` | `io.pragmatic.ddd.application.spi.TransactionOperations` | `<T> T execute(TransactionCallback<T>)`；`execute(TransactionCallback<T>, Propagation)` | Spring 场景**直接用 `DddTransactionAutoConfiguration` 产出的 Bean**，不要自写 |
| `IIdGenerator<T>` | `io.pragmatic.ddd.base.id.IIdGenerator` | `String bizKey()` / `T nextId()` / `List<T> nextIds(int)` | **只有这三个方法**（无 `generate()`）；一个实例对应一个 bizKey |

## 8. 仓储与 TrackedList

| 类 / 接口 | 全限定 import | 关键成员 | 注意 |
| --- | --- | --- | --- |
| `IRepository<ID, T>` | `io.pragmatic.ddd.repository.IRepository` | `void insert(T)` / `void update(T)` / `default void save(T)`（**删除意图优先**：`isEntityDelete()` → `remove`，否则 `isNew()` → `insert`，其余 `update`）/ `T findById(ID)`（未命中返回 `null`）/ `void remove(T)`（**无默认实现，必须提供**）/ `default boolean existsById(ID)` / `default long currentVersion(ID)`（无此聚合返回 `-1`） | 实现方不得覆写 `save` 判断删除 |
| `AbstractRepository<ID, T>` | `io.pragmatic.ddd.repository.AbstractRepository` | 隐式 `public` 无参构造；`public void insert(T)` / `update(T)` / `remove(T)`（先 `triggerDataSyncHook` 再 `doXxx`，**非 final**）；`protected abstract void doInsert(T)` / `doUpdate(T)` / `doRemove(T)` | `T findById(ID)` 仍由 `IRepository` 抽象、子类**直接实现**（基类**无 `doFindById` 钩子**） |
| `TrackedList<T extends ITrackable<ID>, ID>` | `io.pragmatic.ddd.track.TrackedList` | 构造 `TrackedList()` / `TrackedList(List<T> init)`；写（均返回 `void`）：`append(T)`、`append(List<T>)`、`replace(T)`、`removeById(ID)`、`removeAll()`、`clearAndAppend(List<T>)`、`alignWith(List<T>)`、`update(T oldItem, T newItem)`（**`@Deprecated`**，同 id 改用 `replace`）；读：`List<T> getAppendedItems()` / `getUpdatedItems()` / `getRemovedItems()` / `getAllItems()` / `getInitItems()`、`boolean hasPendingChanges()` | 四桶（基线/新增/更新/删除），同 id 换字段走 UPDATE 桶；元素上界 **`T extends ITrackable<ID>`**；仅用于有独立 DB 行的对象 |
| 乐观锁异常（仓储 CAS） | 框架**不提供**该类 | Spring 项目用 `org.springframework.dao.OptimisticLockingFailureException(String)`（制品 `org.springframework:spring-tx`）；非 Spring 项目自定义同名异常 | `bp/repository-design.md` 只给类名；**无 `io.pragmatic.ddd.*` 版本可 import** |
| `ITrackable<ID>` | `io.pragmatic.ddd.track.ITrackable` | `ID id()` | TrackedList 元素的行标识契约 |
| `TrackedMap<K, V>` | `io.pragmatic.ddd.track.TrackedMap` | 写：`put` / `putAll` / `remove` / `removeEntry` / `clear`；读：`getInitEntries()` / `getPutEntries()` / `getRemoveKeys()` / `getInsertedEntries()` / `getUpdatedEntries()` / `getRemovedEntries()` / `getAllEntries()` / `getRetainedEntries()` | 键值差量容器，与 `TrackedList` 对称 |

### 8.1 `TrackedList` 四桶不变量（易错点，完整语义见 `bp/repository-design.md`）

| 桶 | 进入路径 | 落库语义 |
| --- | --- | --- |
| 基线 `initCollection` | 构造入参 / MyBatis 反射写字段（按引用持有、不遍历） | 不落库 |
| 新增 `appended` | `append(...)`、`clearAndAppend(...)` | INSERT |
| 更新 `updated` | `replace(item)`（id 已入基线）、`alignWith` 中与基线同 id 的项、`append` 但 id 已在基线、删除后复活的基线项 | UPDATE 同一行 |
| 删除 `removed` | `removeById(id)`、`removeAll()`、`clearAndAppend` 把基线全移入 | DELETE |

- **仓储消费顺序固定**：DELETE（`getRemovedItems()`）→ UPDATE（`getUpdatedItems()`）→ INSERT（`getAppendedItems()`）；改一行**不得**重写 `created_at` / `created_by`。
- **物理换行唯一出口是 `clearAndAppend`**：基线全 DELETE、入参全 INSERT，允许同一 id 同时进删除桶与新增桶；其余路径一律 UPDATE，不复制新行。
- **`replace` 的未知 id 走新增**：id 不在基线且不在任何桶 → 进新增桶发 INSERT（可能撞唯一键）。故「改一行」必须先按聚合加载基线；「updated 桶内的 id 必在基线」。
- **`removeItems(Predicate)` 源码已删除**，不要调用；顺序契约：`replace` 不改变元素位置，`getAllItems()` = 基线顺序（原位替换、跳过已删除）+ 新增顺序。

## 9. 投影（读模型，详见 `bp/projection-api.md`）

| 类 / 接口 | 全限定 import | 关键成员 | 注意 |
| --- | --- | --- | --- |
| `IAggregateProjection` | `io.pragmatic.ddd.repository.query.projection.IAggregateProjection` | 聚合级投影标记接口 | 子投影可 sealed 继承 |
| `IAggregateProjector<T, P>` | `io.pragmatic.ddd.repository.query.projection.IAggregateProjector` | `Class<P> projectionType()`、`P project(T)` | — |
| `AbstractAggregateProjector<T, P>` | `io.pragmatic.ddd.repository.query.projection.AbstractAggregateProjector` | 构造 `protected(projectionType)`；`final projectionType()`；`abstract P project(T)` | 子类只写 `project` |
| `IReducer<S, X>` | `io.pragmatic.ddd.repository.query.projection.IReducer` | `Class<X> projectionType()`、`X reduce(S)` | 纯函数，无状态、无存储访问 |
| `AbstractProjectionSource<T, ID, P>` | `io.pragmatic.ddd.repository.query.projection.AbstractProjectionSource` | 构造 `protected(ProjectionSource, Class<T> aggregateType, Class<P> projectionType, IAggregateProjector<T, P>, List<IReducer<P, ?>>)`（5 参）；`abstract materialize(IAggregateProjection, long)`、`abstract purge(Object)`、`abstract readVersion(ID)`、`abstract rebuild(ID)`；`getReducer(Class)`、`sync(T)` | 写读对账一体；implements `IReadModelReplica` |
| `IReadModelReplica<ID>` | `io.pragmatic.ddd.repository.IReadModelReplica` | `aggregateType()`、`replicaId()`、`readVersion(ID)`、`rebuild(ID)`、`purgeOrphan(ID)` | 副本自我维护契约 |
| `ProjectionSource` | `io.pragmatic.ddd.repository.query.projection.ProjectionSource` | `record(String id)` | 源标识 |
| `ReplicaKey` | `io.pragmatic.ddd.repository.ReplicaKey` | `record(Class, String)` | 副本寻址键 |
| `PageResult<T>` | `io.pragmatic.ddd.repository.query.paging.PageResult` | 分页结果容器 | 查询族返回类型 |
| `PageRequest` | `io.pragmatic.ddd.repository.query.paging.PageRequest` | `static PageRequest of(int pageNumber, int pageSize)`（pageNumber 1-based，pageSize∈[1,200]）、`pageNumber()`、`pageSize()`、`offset()` | final 类；构造 `PageResult` 必填 |
| `ScrollResult<T>` / `ScrollPosition` | `io.pragmatic.ddd.repository.query.paging.ScrollResult` / `.ScrollPosition` | `ScrollResult.of(List<T>, String nextCursor)`、`data()`、`nextCursor()`；`ScrollPosition.of(cursor)` / `initial()` / `cursor()` / `isInitial()` | `searchScroll` 的出入参 |
| `IProjectionByIdSearcher<P>` | `io.pragmatic.ddd.repository.query.projection.IProjectionByIdSearcher` | `P getById(Object id)`、`List<P> getByIds(List<Object> ids)` | 读侧检索器 SPI |
| `IOneQuerySearcher<P, C extends OneQueryCriteria>` | `io.pragmatic.ddd.repository.query.projection.IOneQuerySearcher` | `List<P> search(C criteria)` | 单条查询 |
| `IListQuerySearcher<P, C extends ListQueryCriteria>` | `io.pragmatic.ddd.repository.query.projection.IListQuerySearcher` | `List<P> search(C criteria)` | 列表查询 |
| `IPagedQuerySearcher<P, C extends PageQueryCriteria>` | `io.pragmatic.ddd.repository.query.projection.IPagedQuerySearcher` | `PageResult<P> searchPage(C, PageRequest)`、`ScrollResult<P> searchScroll(C, ScrollPosition, int pageSize)` | 分页 / 游标查询 |
| `QueryCriteria` 族 | `io.pragmatic.ddd.repository.query.criteria.{QueryCriteria, OneQueryCriteria, ListQueryCriteria, PageQueryCriteria}` | 均为空 marker；`QueryCriteria` 为根，`One` / `List` / `Page` 三分族 | 业务条件类型（如 `OrderPageQuery implements PageQueryCriteria`）的父接口 |

## 10. 异常

| 类 | 全限定 import | 关键构造 / 成员 | 注意 |
| --- | --- | --- | --- |
| `ProjectionReducerNotFoundException` | `io.pragmatic.ddd.repository.query.exception.ProjectionReducerNotFoundException` | `(String message)` / `(String message, Throwable cause)` | 读服务按目标子投影取 reducer 未命中时抛出；**无 `Class<?>` 重载** |
| 查询异常族 | `io.pragmatic.ddd.repository.query.exception.*` | `ProjectionException`(根) / `ProjectionConditionException` / `ProjectionRetrieveException` / `ProjectionSearcherNotFoundException` / `ProjectionSourceAmbiguousException` / `ProjectionSourceConflictException` / `ProjectionSourceNotFoundException` / `ProjectionExceptions` | 优先关注 `ProjectionReducerNotFoundException` / `ProjectionRetrieveException` / `ProjectionConditionException`；`ProjectionSearcherNotFoundException` 仅历史兼容、现设计下不会抛出（未支持查询族编译期即失败） |

## 11. 事件与广播基础设施

| 类 / 接口 | 全限定 import | 关键成员 | 注意 |
| --- | --- | --- | --- |
| `IEventManager` | `io.pragmatic.ddd.event.spi.IEventManager` | extends `IEventPublisher` + `IEventRegistry` + `IEventLifecycle`；`Map<String, List<String>> allEvents()`、`List<ISubscriberOrderManager.OrderEdge> findEventDependencies(String)` | 发布 / 装配事件管理器的核心端口 |
| `IEventSerializer` | `io.pragmatic.ddd.event.spi.IEventSerializer` | `<T> String serialize(T)`、`<T> T deserialize(String, Class<T>)` | Outbox 重发与广播信封必用，须与事件管理器共用同一实现 |
| `IEventRegistry` | `io.pragmatic.ddd.event.spi.IEventRegistry` | `registerSubscriber(String subscriberCode, Class<T> cls, IHandle<T> handle, ...)` 6 重载（含 condition / policy / depend）；`registerFanoutRoot(Class<T> eventType)` | 注册订阅者与单根分发登记；`registerFanoutRoot` 必须早于该事件第一个订阅者，否则抛 `IllegalStateException`；`_root_` / `__dispatch__` 为保留别名 |
| `IHandle<T>` | `io.pragmatic.ddd.event.spi.IHandle` | `void handleEvent(T t)` | `registerSubscriber` 的处理器入参 |
| `IEventPublisher` | `io.pragmatic.ddd.event.spi.IEventPublisher` | `publish(T)` / `publish(T, String)` / `publish(T, String, boolean)` / `publishList(List<T>)` | `IEventManager` 父接口之一 |
| `IEventLifecycle` | `io.pragmatic.ddd.event.spi.IEventLifecycle` | `init()` / `start()` / `shutdown()` | MQ 管理器需就绪后调 `start()`（`DddStartupLifecycle` 已代劳） |
| `IExecuteCondition<T>` | `io.pragmatic.ddd.event.spi.IExecuteCondition` | `ExecuteStatus status(T t)`；`default ExecuteStatus switchStatus(String alias)` | 订阅执行条件 |
| `AbstractEventSubscriber<T>` | `io.pragmatic.ddd.event.internal.subscriber.AbstractEventSubscriber` | 领域事件订阅者基类；当前空壳，实现 `handleEvent(T)` | implements `IEventListener<T>` |
| `IEventListener<T>` | `io.pragmatic.ddd.event.spi.IEventListener` | `void handleEvent(T)` + `Class<? extends IDomainEvent> subscribedToEventType()` | 事件订阅者契约 |
| `IBroadcastMessenger` | `io.pragmatic.ddd.broadcast.IBroadcastMessenger` | `void send(String topic, String senderCode, String serializedEnvelope)` | 广播通道 |
| `AggregateMessageEnvelope<P>` | `io.pragmatic.ddd.broadcast.AggregateMessageEnvelope` | `protected AggregateMessageEnvelope(String aggregateType, IDomainEvent source, P payload)`；`@Getter` 全字段 | 广播信封；`wrap` 返回类型 |
| `AbstractBroadcastSubscriber<T extends IDomainEvent, P>` | `io.pragmatic.ddd.broadcast.AbstractBroadcastSubscriber` | 构造 `protected(IBroadcastMessenger, IEventSerializer, String broadcastTopic, String senderCode)`；abstract `Class<T> subscribedToEventType()`、`P buildPayload(T)`、`AggregateMessageEnvelope<P> wrap(T, P)`；`handleEvent(T)` 已 final | 对外广播订阅者基类（≠ 事件订阅基类） |
| `ITopicResolver` | `io.pragmatic.ddd.event.spi.ITopicResolver` | `Set<String> getAllTopics()`、`<T extends IDomainEvent> String resolveForType(Class<T>)`、`default <T extends IDomainEvent> String resolveForEvent(T, String subscriberCode)` | 主题路由端口；**自动装配不提供本 Bean**，须接入方声明；`subscriberCode` 是注册时的完整别名，订阅者级按 `{简单类名}#{subscriberCode}` 精确匹配 |
| `ConfigurableTopicResolver` | `io.pragmatic.ddd.event.internal.defaults.ConfigurableTopicResolver` | **`implements ITopicResolver`**；`static builder()`：`.globalDefaultTopic(String)` / `.eventTopic(String className, String topic)` / `.eventTopic(Class<? extends IDomainEvent>, String topic)` / `.eventTopics(String topic, Class<? extends IDomainEvent>...)` / `.subscriberTopic(String className, String subscriber, String topic)` → `.build()`；**Builder 各链式方法均返回 Builder 自身**，`build()` 返回 `ConfigurableTopicResolver`；`static fromSource(IConfigurationSource)`；`isExplicitlyConfigured(Class)` | 包在 `event.internal.defaults`；匹配键为事件**简单名**；四级优先级：订阅者级 → 事件级（精确）→ 批量分组 → 全局默认；`subscriber` 传注册时的完整别名，按 `{简单名}#{subscriberCode}` 精确匹配；`fromSource` 只支持 `default` / `event` / `subscriber` 三类键，批量分组只能走 Builder |
| `AbstractMQEventManager` | `io.pragmatic.ddd.event.internal.manager.AbstractMQEventManager` | 子类实现 `initializeTopics(Set<String>)` / `sendMessage(SubscribeData, T, String)`；`public <T extends IDomainEvent> void registerFanoutRoot(Class<T>)`；`protected initTopics()`；`protected diagnoseRouting()`；`protected String resolveDependAlias(String eventName, String subscriberAlias, String dependAlias)`；`protected void doRegister(String subscriberCode, ...)`；`protected boolean isInternalSubscriber(String alias)` | 多 topic 批量建通道 + 路由诊断 + 单根分发；诊断仅对 `ConfigurableTopicResolver` 生效且只跑一次；扇出根在 `initTopics()` 校验拓扑与分发 topic |

## 12. Outbox / 补偿 / 对账

| 类 / 接口 | 全限定 import | 关键成员 | 注意 |
| --- | --- | --- | --- |
| `IOutboxStore` | `io.pragmatic.ddd.application.outbox.spi.IOutboxStore` | `store(List<OutboxMessage>)`、`claim(String)`、`markSent(String)`、`release(String)`、`claimPending(int, Duration)`、`incrementAttempts(String)`、`markFailed(String)` | `OutboxRelay` / `OutboxCommandExecutor` / `OutboxUnitOfWork` 构造入参 |
| `MybatisOutboxStore` | `io.pragmatic.ddd.mybatis.outbox.MybatisOutboxStore` | `MybatisOutboxStore(IOutboxStatementExecutor, TransactionOperations)` | 位于 `pragmatic-ddd-mybatis`（非 core） |
| `IOutboxStatementExecutor` | `io.pragmatic.ddd.mybatis.outbox.IOutboxStatementExecutor` | 语句执行端口 | 框架实现 `SpringOutboxStatementExecutor` 见 §14 |
| `OutboxStatements` | `io.pragmatic.ddd.mybatis.outbox.OutboxStatements` | 常量 `NAMESPACE` / `INSERT_BATCH` / `CLAIM_PENDING` / `MARK_SENT` / `RELEASE` | SQL 命名空间，写 Mapper 时对齐 |
| `OutboxRelay` | `io.pragmatic.ddd.application.outbox.OutboxRelay` | `OutboxRelay(IOutboxStore, IEventManager, IEventSerializer, ScheduledExecutorService, OutboxRelayConfig)` | 由自动装配产出，勿手建 |
| `OutboxRelayConfig` | `io.pragmatic.ddd.application.outbox.OutboxRelayConfig` | `record(Duration pollInterval, Duration grace, int batchSize, int maxAttempts)`；`defaultConfig()`、`bind(IConfigurationSource)` | — |
| `OutboxCommandExecutor` | `io.pragmatic.ddd.application.outbox.OutboxCommandExecutor` | outbox 场景执行器，配 `OutboxUnitOfWork` + `Supplier<IUnitOfWork>` | 与普通 `CommandExecutor` **禁止混用** |
| `OutboxUnitOfWork` | `io.pragmatic.ddd.application.outbox.OutboxUnitOfWork` | `(IOutboxStore, TransactionOperations, IEventSerializer, EagerOutboxPublisher)` | — |
| `EagerOutboxPublisher` | `io.pragmatic.ddd.application.outbox.EagerOutboxPublisher` | `(IOutboxStore, IEventManager, ExecutorService)`；`publishAfterCommit(List<OutboxEntry>)` | — |
| `OutboxEntry` / `OutboxMessage` / `OutboxStatus` | `io.pragmatic.ddd.application.outbox.{OutboxEntry, OutboxMessage, OutboxStatus}` | `record OutboxEntry(IDomainEvent event, OutboxMessage message)`；`OutboxStatus.PENDING` / `PROCESSING` / `SENT` / `FAILED` | — |
| `ICompensableAction<A, REQ extends IExternalRequirement, T>` | `io.pragmatic.ddd.application.compensation.ICompensableAction` | `Class<REQ> requirementType()`、`Class<A> aggregateType()`、`T execute(A, REQ)`、`void apply(A, T)`、`void compensate(A, T)`、`default String payload(A, REQ)`、`default Optional<CompensationPolicy> policy()` | 补偿必须幂等；`apply` 只能调聚合业务方法，禁止 setter 直改 |
| `IConfirmableAction<A, REQ, T>` | `io.pragmatic.ddd.application.compensation.IConfirmableAction` | extends `ICompensableAction`；追加 `void confirm(A, T)` | TCC 场景 |
| `CompensationActionRegistry` | `io.pragmatic.ddd.application.compensation.CompensationActionRegistry` | `CompensationActionRegistry(List<ICompensableAction<?, ?, ?>>)`（同需求类型重复注册 fail-fast） | 自动装配收集全部实现 |
| `CompensationPolicy` / `CompensationOptions` | `io.pragmatic.ddd.application.compensation.{CompensationPolicy, CompensationOptions}` | `record(int maxAttempts, Duration backoff)` + `defaultPolicy()`；`record(boolean durable, CompensationPolicy)` + `inMemory()` / `durableMode()` | 默认 3 次 / 200ms |
| `CompensableCommandExecutor` | `io.pragmatic.ddd.application.compensation.CompensableCommandExecutor` | 构造由自动装配完成 | 依赖 `OutboxCommandExecutor` + `ICompensableAction` |
| `ICompensationHandler` / `ICompensationLog` / `CompensationRecord` / `CompensationStatus` | `io.pragmatic.ddd.application.compensation.spi.{ICompensationHandler, ICompensationLog, CompensationRecord, CompensationStatus}` | durable 模式的重试侧契约 | `pragmatic-ddd.compensation.mode=durable` 才装配 |
| `CompensationRelay` | `io.pragmatic.ddd.application.compensation.relay.CompensationRelay` | durable 模式重试中继 | 由自动装配产出 |
| `ReconciliationManager` | `io.pragmatic.ddd.repository.reconciliation.ReconciliationManager` | `(ReconciliationRegistry[, IReconcileDedup])`；`reconcile(Class, ID)` / `reconcile(ReplicaKey, ID)` / `reconcileReplica(...)` / `reconcileBatch(Class<?>, Collection<ID>)` | 轮询扫描器已在 2.2.0 移除，存量修复需自备 ID 集合调 `reconcileBatch` |
| `Reconciler` / `Reconciliation` / `ReconciliationStatus` | `io.pragmatic.ddd.repository.reconciliation.*` | `Reconciler.reconcile(IReadModelReplica<ID>, IRepository<ID, ?>, ID)`；`Reconciliation.of(vp, v)`；`CONSISTENT` / `STALE` / `ORPHAN` / `UNTRACKED` | — |

## 13. 配置与 MQ

| 类 / 接口 | 全限定 import | 关键成员 | 注意 |
| --- | --- | --- | --- |
| `IConfigurationSource` | `io.pragmatic.ddd.config.IConfigurationSource` | `getString(String, String def)`、`contains(String)`、`keys()`、`default Optional<String> find(String)` | 配置读取根端口 |
| `MapConfigurationSource` | `io.pragmatic.ddd.config.MapConfigurationSource` | 基于 Map 的实现 | 测试 / 手装配场景 |
| `EnvironmentConfigurationSource` | `io.pragmatic.ddd.springboot.bridge.EnvironmentConfigurationSource` | `EnvironmentConfigurationSource(Environment)` | 自动装配按需产出，**不再由接入方自写** |
| `IConfigurationContext` | `io.pragmatic.ddd.config.context.IConfigurationContext` | `IConfigurationSource source()`、`IFeatureToggle featureToggle()` | 聚合配置门面的构造入参 |
| `DefaultConfigurationContext` | `io.pragmatic.ddd.config.context.DefaultConfigurationContext` | 默认实现 | — |
| `AbstractConfiguration` | `io.pragmatic.ddd.config.AbstractConfiguration` | `protected AbstractConfiguration(IConfigurationContext)`；`value(String, String)`、`value(String, Class<T>, T)`、`bind(String prefix, Class<T>)`、`feature(String[, FeatureContext])` | 聚合配置门面基类 |
| `ConfigurationBinder` | `io.pragmatic.ddd.config.ConfigurationBinder` | `static <T> T bind(IConfigurationSource, String prefix, Class<T>)` / `bind(source, prefix, type, T defaults)` | 强类型绑定，kebab-case 键 |
| `RocketMqConfiguration` | `io.pragmatic.ddd.rocketmq.RocketMqConfiguration` | `RocketMqConfiguration(IConfigurationContext)`；`RocketMqProperties config()`、`String nameServer()`、`String proxyAddr()` | **该类名是 `RocketMqConfiguration`**（无 `RocketMqConfig`） |
| `RocketMqProperties` | `io.pragmatic.ddd.rocketmq.RocketMqProperties` | `static bind(IConfigurationSource)`（前缀 `pragmatic-ddd.event.rocketmq`）；链式 setter；字段 nameServer / proxyAddr / producerGroup / consumerGroup / retryTimesWhenSendFailed / sendMsgTimeout / maxReconsumeTimes 等 | `nameServer` 仅框架自建 Producer/Consumer 时需要 |
| `Fastjson2EventSerializer` | `io.pragmatic.ddd.rocketmq.Fastjson2EventSerializer` | `public Fastjson2EventSerializer()`；实现 `IEventSerializer`（`serialize` / `deserialize`） | Outbox Relay 与事件管理器共用同一实例；勿自行 new 另一实现 |
| `RocketMqEventManager` | `io.pragmatic.ddd.rocketmq.remoting.RocketMqEventManager` | `RocketMqEventManager.builder().config(..).topicResolver(..).producer(..).orderManager(..).serializer(..).metrics(..).build()`；各链式方法均返回 `Builder` 自身，`build()` 返回 `RocketMqEventManager` | Remoting（4.x / 5.x）；**包已从根包迁至 `.remoting`**；`build()` 仅强制 `config` + `topicResolver`，`producer` 可选（不注入则自建，此时 `nameServer` 必配） |
| `RemotingConsumerSpec` | `io.pragmatic.ddd.rocketmq.remoting.RemotingConsumerSpec` | `record(String consumerGroup, Set<String> topics, Function<String, DefaultMQPushConsumer> consumerFactory, Integer maxReconsumeTimes)` | 构造期 `topics = Set.copyOf(topics)` |
| `IRemotingConsumerSpecProvider` / `SharedRemotingConsumerSpecProvider` | `io.pragmatic.ddd.rocketmq.remoting.{IRemotingConsumerSpecProvider, SharedRemotingConsumerSpecProvider}` | `List<RemotingConsumerSpec> provide(Set<String> frameworkTopics, RocketMqProperties defaults)` | 缺省单消费组、单 Consumer 订阅全部框架内 topic |
| `RocketMqGrpcEventManager` | `io.pragmatic.ddd.rocketmq.grpc.RocketMqGrpcEventManager` | `builder().config(..).topicResolver(..).consumerSpecProvider(..).producerConnection(..).producer(..).orderManager(..).serializer(..).metrics(..).build()`；各链式方法均返回 `Builder` 自身，`build()` 返回 `RocketMqGrpcEventManager` | gRPC（5.x + Proxy）；需 `rocketmq-client-java`（optional，不传递）；`build()` 仅强制 `config` + `topicResolver`，其余可选；自建 Producer 时 `proxyAddr` 必配 |
| `ConsumerSpec` / `IConsumerSpecProvider` / `SharedConsumerSpecProvider` | `io.pragmatic.ddd.rocketmq.grpc.{ConsumerSpec, IConsumerSpecProvider, SharedConsumerSpecProvider}` | `record(String consumerGroup, Set<String> topics, ClientConfiguration clientConfiguration, Integer maxReconsumeTimes)`；`List<ConsumerSpec> provide(Set<String> frameworkTopics, RocketMqProperties defaults)`；`SharedConsumerSpecProvider` 为 `public` 类、无显式构造器（隐式 `public` 无参）；默认规格取 `defaults.consumerGroup` + `ClientConfiguration.setEndpoints(defaults.proxyAddr)` + `defaults.maxReconsumeTimes` | 一个 topic 至多归属一个 `ConsumerSpec`（不支持同应用广播）；`producerConnection(ClientConfiguration)` 用于自建 Producer 连接 |
| `KafkaConfiguration` | `io.pragmatic.ddd.kafka.KafkaConfiguration` | `KafkaConfiguration(IConfigurationContext)`；`KafkaProperties config()` | 前缀 `pragmatic-ddd.event.kafka` |
| `KafkaProperties` | `io.pragmatic.ddd.kafka.KafkaProperties` | record；`static withDefaults(String bootstrapServers, String group)`；派生方法 `attemptLimit()` / `inlineRetryTimes()` / `roundAttempts()` / `inlineRetryIntervalTable()` / `retryHopBackoffTable()` | 键 `pragmatic-ddd.event.kafka.*`（bootstrap-servers / group / max-reconsume / delayed-policy …） |
| `KafkaEventManager` / `KafkaRedeliverRelay` | `io.pragmatic.ddd.kafka.{KafkaEventManager, KafkaRedeliverRelay}` | `KafkaEventManager.builder(KafkaProperties, ITopicResolver).serializer(..).build()` | 重投递中继承担延时 / 重试通道 |

## 14. Spring Boot 自动装配

> 入口 `pragmatic-ddd-spring-boot`，全部注册于 `META-INF/spring/...AutoConfiguration.imports`。**下列 Bean 一律不要自写**：默认实现均带 `@ConditionalOnMissingBean`，自写会静默覆盖并丢掉框架默认行为。

| 自动配置类 | 触发条件 | 产出的 Bean |
| --- | --- | --- |
| `DddConfigurationAutoConfiguration` | 无条件 | `IConfigurationSource`（缺省 `EnvironmentConfigurationSource`） |
| `DddTransactionAutoConfiguration` | `@ConditionalOnBean(PlatformTransactionManager)` | `TransactionOperations`（实现 `SpringTransactionOperations`） |
| `DddMybatisTypeHandlerAutoConfiguration` | `@ConditionalOnBean(TypeHandlerDeclaration)` | `TypeHandlerContext`（见 §15） |
| `DddRocketMqCommonAutoConfiguration` | `pragmatic-ddd.event.bus=rocketmq`（**matchIfMissing=true**）+ `@ConditionalOnClass({RocketMqProperties, IEventManager})` | `RocketMqProperties`、`IEventSerializer`（`Fastjson2EventSerializer`） |
| `DddRocketMqAutoConfiguration` | 总线同上 + `@ConditionalOnBean(ITopicResolver)` + `pragmatic-ddd.event.rocketmq.protocol` 缺省或 `remoting` | `IEventManager`（Remoting，`destroyMethod=shutdown`）、`IRemotingConsumerSpecProvider`（缺省 `SharedRemotingConsumerSpecProvider`） |
| `DddRocketMqGrpcAutoConfiguration` | 总线同上 + `@ConditionalOnClass(name="org.apache.rocketmq.client.apis.ClientServiceProvider")` + `@ConditionalOnBean(ITopicResolver)` + `protocol=grpc` | `IEventManager`（gRPC）、`IConsumerSpecProvider`（不传时框架自动 `new SharedConsumerSpecProvider()`） |
| `DddKafkaAutoConfiguration` | `pragmatic-ddd.event.bus=kafka`（**必须显式配**）+ `@ConditionalOnBean(ITopicResolver)` | `KafkaProperties`、`IEventSerializer`、`IEventManager` |
| `DddOutboxAutoConfiguration` | `@ConditionalOnClass({MybatisOutboxStore, SqlSessionTemplate})` + `@ConditionalOnBean({SqlSessionTemplate, TransactionOperations, IEventSerializer, IEventManager})` + `pragmatic-ddd.outbox.enabled`（默认 true） | `IOutboxStatementExecutor`、`IOutboxStore`、`ExecutorService`、`ScheduledExecutorService`、`EagerOutboxPublisher`、`OutboxRelay` |
| `DddIdGeneratorAutoConfiguration` | `@ConditionalOnClass({DbSegmentAllocator, SqlSessionTemplate})` + `@ConditionalOnBean({SqlSessionTemplate, TransactionOperations})` | `IIdSegmentStatementExecutor`、`IIdSegmentAllocator`、`IdGeneratorRegistry` |
| `DddCompensationAutoConfiguration` | `@ConditionalOnBean({OutboxCommandExecutor, ICompensableAction})` + `pragmatic-ddd.compensation.enabled`（默认 true） | `CompensationActionRegistry`、`CompensableCommandExecutor`；`mode=durable` 时追加 `ICompensationStatementExecutor`、`ICompensationLog`、`CompensationRelay`、调度器、`CompensationRelayLifecycle` |
| `DddLifecycleAutoConfiguration` | 无 | `DddStartupLifecycle`（应用就绪后触发事件管理器 `start()`） |

| 框架类（`pragmatic-ddd-spring-boot`） | 全限定 import | 关键成员 |
| --- | --- | --- |
| `SpringTransactionOperations` | `io.pragmatic.ddd.springboot.bridge.SpringTransactionOperations` | `SpringTransactionOperations(PlatformTransactionManager)`；REQUIRED / REQUIRES_NEW 双模板 |
| `SpringOutboxStatementExecutor` | `io.pragmatic.ddd.springboot.bridge.SpringOutboxStatementExecutor` | `SpringOutboxStatementExecutor(SqlSessionTemplate)` |
| `SpringIdSegmentStatementExecutor` | `io.pragmatic.ddd.springboot.bridge.SpringIdSegmentStatementExecutor` | `SpringIdSegmentStatementExecutor(SqlSessionTemplate)` |
| `SpringCompensationStatementExecutor` | `io.pragmatic.ddd.springboot.bridge.SpringCompensationStatementExecutor` | `SpringCompensationStatementExecutor(SqlSessionTemplate)` |
| `DddOutboxProperties` / `DddCompensationProperties` | `io.pragmatic.ddd.springboot.outbox.DddOutboxProperties` / `io.pragmatic.ddd.springboot.compensation.DddCompensationProperties` | 属性绑定；`DddOutboxProperties.toRelayConfig()` |
| `DddStartupLifecycle` | `io.pragmatic.ddd.springboot.lifecycle.DddStartupLifecycle` | 启动后统一 `start()` 事件管理器 |

> ⚠️ **三个必知前置**：① `ITopicResolver` 不由自动装配提供，须接入方声明 Bean（通常 `ConfigurableTopicResolver`），缺它则 MQ 管理器整块静默不装配、启动不报错；② Outbox / 补偿 / ID 生成器连锁依赖 `TransactionOperations`，其装配顺序由 `afterName` 保证，不要手工调整 Import 顺序；③ RocketMQ 协议由 `pragmatic-ddd.event.rocketmq.protocol` 决定（`remoting` 缺省 / `grpc`），gRPC 需要 classpath 存在 `rocketmq-client-java`（optional，不传递，接入方须显式引入）。

## 15. MyBatis TypeHandler 与方言

> 签名依 `pragmatic-ddd-mybatis` / `pragmatic-ddd-spring-boot` 源码核验（2026-12-02 重验）。

| 类 / 接口 | 全限定 import | 关键成员（精确签名） |
| --- | --- | --- |
| `TypeHandlerDeclaration` | `io.pragmatic.ddd.mybatis.typehandler.TypeHandlerDeclaration` | `record(String scope, Map<Class<?>, EnumRule> enumRules, Collection<Class<?>> voTypes, Collection<CollectionMapping> collections, Collection<CustomTypeHandlerMapping> customHandlers)`；`static of(enumRules, voTypes, collections)` / `of(enumRules, voTypes, collections, customHandlers)` / `empty()`；`withScope(String)`；`DEFAULT_SCOPE = "default"` |
| `CustomTypeHandlerMapping` | `io.pragmatic.ddd.mybatis.typehandler.CustomTypeHandlerMapping` | `record(Class<?> javaType, TypeHandler<?> handler)`；构造期 `requireNonNull`；仅用于框架三通道未占用的 javaType，同键冲突启动期 fail-fast |
| `TypeHandlerAssembler` | `io.pragmatic.ddd.mybatis.typehandler.TypeHandlerAssembler` | `static assemble(Collection<TypeHandlerDeclaration>, JdbcJsonValue)`；重载 `assemble(declarations, EnumValueResolver, JsonSerializer, JdbcJsonValue)`；合并期冲突与 `scope != default` 抛 `IllegalStateException` |
| `TypeHandlerContext` | `io.pragmatic.ddd.mybatis.typehandler.TypeHandlerContext` | `record(EnumValueResolver, JsonSerializer, JdbcJsonValue, Map<Class<?>, EnumRule>, Collection<Class<?>>, CollectionElementTypeConfig, Collection<CustomTypeHandlerMapping>)`；`registerInto(Configuration)`；`registrations()`；**全局唯一，应用侧不得 `new`** |
| `EnumValueResolver` | `io.pragmatic.ddd.mybatis.typehandler.enums.EnumValueResolver` | 构造 `()` / `(EnumCodec)` / `(EnumCodec, EnumRule)`（默认 `CODE`）；`register(Class)` / `register(Class, EnumRule)` / `registerIfAbsent(Class)` / `registerAll(Collection<Class<?>>)` / `registerAll(Map<Class<?>, EnumRule>)`；`resolve(Class, Object[, EnumRule])` / `byValue` / `byName` / `byOrdinal` / `ruleOf` |
| `EnumRule` | `io.pragmatic.ddd.mybatis.typehandler.enums.EnumRule` | `CODE` 等 |
| `Fastjson2JsonSerializer` | `io.pragmatic.ddd.mybatis.typehandler.json.Fastjson2JsonSerializer` | `Fastjson2JsonSerializer(EnumValueResolver, Map<Class<?>, EnumRule>)`；实现 `JsonSerializer` + `IEventSerializer` |
| `JdbcJsonValue` / `PgJdbcJsonValue` | `io.pragmatic.ddd.mybatis.typehandler.json.{JdbcJsonValue, PgJdbcJsonValue}` | 常量 `JdbcJsonValue.MYSQL` / `DEFAULT`；`Object adapt(Object)`；`PgJdbcJsonValue()`（默认 jsonb）/ `PgJdbcJsonValue(String type)`，驱动缺失时首次写入抛 `IllegalStateException` |
| `CollectionMapping` | `io.pragmatic.ddd.mybatis.typehandler.list.CollectionMapping` | 私有构造，只能 `Builder`：`static Builder of(Class<?> entityClass, String field, Class<?> elementType)`；`.table(String)` / `.columnLabel(String)` / `.converter(ElementConverter)` / `.build()`；实例 `elementType()` / `lookupKey()` / `converter()`；`columnLabel` 未设取 `SqlAlias.of(table, field)` |
| `CollectionElementTypeConfig` | `io.pragmatic.ddd.mybatis.typehandler.list.CollectionElementTypeConfig` | `static from(Collection<CollectionMapping>, EnumValueResolver)` / `empty()`；`listTypeOf(Class<?>)` / `columnListTypes()` / `converters()` / `sources()`；同标签不同元素类型抛 `IllegalStateException` |
| `ListTypeHandler` | `io.pragmatic.ddd.mybatis.typehandler.list.ListTypeHandler` | `ListTypeHandler(JsonSerializer, JdbcJsonValue, Map<String, Type>, Map<String, ElementConverter>)`；未登记列标签运行期抛 `IllegalStateException`（无类型兜底） |
| `CompensationStatements` | `io.pragmatic.ddd.mybatis.compensation.CompensationStatements` | 常量 `NAMESPACE` / `INSERT` / `MARK_EXECUTED` |
| `IdSegmentStatements` | `io.pragmatic.ddd.mybatis.id.IdSegmentStatements` | 常量 `NAMESPACE` / `SELECT_FOR_UPDATE` / `INCREMENT_MAX` |

## 16. 验证签名的方法

1. 先查**本文件**是否已登记（含全限定 import 与精确签名）——已登记即直接照搬，无需核源。
2. 本文件未登记的框架符号，在 `pragmatic-ddd-*` 模块 `io.pragmatic.ddd.*` 源码中定位核实（仅在有源码权限时）。
3. 仍不确定 → 向用户提问，不臆造。

> ⚠️ **禁止依赖任何外部示例工程**（如本仓库的 `examples/order-example`）推断符号：第三方环境不存在该工程，依赖它必然产生 `package does not exist` 级幻觉。`bp/*.md` 中的 `Order` 等标识符是**范式载体**（占位），生成时须替换为目标聚合名。

## 17. 防幻觉：不存在的符号

> ⚠️ 以下符号**全仓库不存在**，禁止当作框架 API import / 调用：

| 臆造符号 | 正确替代 |
| --- | --- |
| `RocketMqConfig` / `KafkaConfig`（框架配置类） | 框架无这两个类：配置载体是 `RocketMqProperties` / `KafkaProperties`；`RocketMqConfiguration` / `KafkaConfiguration` 是聚合配置门面（extends `AbstractConfiguration`，构造收 `IConfigurationContext`）。`documentation/core/configuration.md` 里的 `DemoMqConfig` 是使用者自建示例，不可当框架类 import |
| `IEventStore` | 事件存储由 `IEventManager` 实现类承载，无独立 Store 接口 |
| `BroadcastEvent` / `IBroadcast` | 广播由 `IBroadcastMessenger` + `AggregateMessageEnvelope` + `AbstractBroadcastSubscriber` 组成 |
| `DomainEventPublisher` / `EventPublisher`（具体类） | 发布走 `IEventManager.publish(...)`（extends `IEventPublisher`） |
| `IAggregateProjectionRepository` | 读侧靠 4 个检索器 SPI（`IProjectionByIdSearcher` / `IOneQuerySearcher` / `IListQuerySearcher` / `IPagedQuerySearcher`） |
| `ReconciliationScanner` / `ScanConfig` / `IReconciliationCandidateProvider` | 2.2.0 已删除；按需自备 ID 集合调 `ReconciliationManager.reconcileBatch` |
| `TriggeredExternalRequirements` | 包私有内部类，不可 import；对外只用 `AggregateRoot.requireExternal(...)` / `getExternalRequirements()` |
| `removeItems(Predicate)`（`TrackedList`） | 已删除；用 `removeById(ID)` / `removeAll()` |

> 溯源：本卡为 `source_kind=code-tree`（源为 `pragmatic-ddd-*/src/main/java` 与各 `pom.xml`），`scripts/verify-kb.sh` 只校验源哈希，**不代替逐行语义核对**。

# Changelog

本项目变更记录。

格式遵循 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，
版本遵循 [语义化版本规范](https://semver.org/lang/zh-CN/)。

## [3.0.0] — 2026-12-04

### 升级指引（2.2.0 → 3.0.0，破坏性变更迁移）

本次为 **MAJOR** 版本，含包路径与持久化契约两类破坏性变更，升级前按序处理：

1. **RocketMQ 协议类改包**：`RocketMqGrpcEventManager` 等迁至 `io.pragmatic.ddd.rocketmq.grpc`，`RocketMqEventManager` 等迁至 `io.pragmatic.ddd.rocketmq.remoting`；类名与签名不变，仅改 import。直接替换 jar 会因包路径变化失败，需重新编译。
2. **仓储消费 `getUpdatedItems()`**：`TrackedList` 新增更新桶，仓储必须消费 `getUpdatedItems()` 并按 **DELETE → UPDATE → INSERT** 顺序落库；模式二（id 预生成）下 `updated + appended` 合并为一次 upsert。不消费会**静默丢更新**，编译期无法发现。
3. **更新子句排除创建审计**：UPDATE / upsert 的更新子句不得包含 `created_at` / `created_by`，既有行的创建审计保持不变。
4. **`update(old, new)` 废弃**：同 id 改用 `replace`；换行改用 `removeById` + `append` 或 `clearAndAppend`。
5. **`replace` 未知 id 改按新增处理**：不加载基线直接 `replace` 一个库中已有的行，会由 UPDATE 变为 INSERT（可能撞唯一键）；改一行须按聚合加载基线，整表物理换行仍走 `clearAndAppend`。
6. **启用 gRPC 协议**：Spring Boot 接入方设置 `pragmatic-ddd.event.rocketmq.protocol=grpc`，并引入 `rocketmq-client-java`；缺省仍为 `remoting`。
7. **外部 Producer 注入**：需要复用应用自有 Producer 时声明 `MQProducer` / `Producer` Bean；外部注入的 Producer 由应用自行关闭，框架不再代管。
8. **自定义消费分组**：实现 `IConsumerSpecProvider`（gRPC）或 `IRemotingConsumerSpecProvider`（Remoting）并声明为 Bean；缺省为单消费组、单 Consumer 订阅全部 topic。
9. **保留别名**：业务订阅者别名不得使用 `_root_` 与 `__dispatch__`。

### 破坏性变更：RocketMQ 按协议分包（pragmatic-ddd-rocketmq）

`io.pragmatic.ddd.rocketmq` 包下的协议专属类按 gRPC / Remoting 拆分到子包，类名不变。

- **包路径变化**：`RocketMqGrpcEventManager` / `IConsumerSpecProvider` / `ConsumerSpec` / `SharedConsumerSpecProvider` 迁至 `io.pragmatic.ddd.rocketmq.grpc`；`RocketMqEventManager` / `IRemotingConsumerSpecProvider` / `RemotingConsumerSpec` / `SharedRemotingConsumerSpecProvider` 迁至 `io.pragmatic.ddd.rocketmq.remoting`。
- **不变**：`RocketMqProperties` / `RocketMqConfiguration` / `Fastjson2EventSerializer` 仍留在根包；所有类的简单名与类签名不变。
- **升级动作**：引用上述协议类的 import 改为对应子包路径。

### 破坏性变更：`TrackedList` 四桶（pragmatic-ddd-core）

子实体带行标识时，「改一行」由「DELETE + INSERT 同一主键」改为「UPDATE」，审计字段不再被重写。

- **新增 updated 桶**：`replace(item)` 发 UPDATE；`removeById(id)` 发 DELETE；`alignWith(incoming)` 按 id 全量对齐；`hasPendingChanges()` 判断是否有未落库变更。
- **仓储必须消费 `getUpdatedItems()`**：不消费会**静默丢更新**，编译期无法发现。落库顺序固定 **DELETE → UPDATE → INSERT**；模式二（id 预生成）下 `updated + appended` 合并为一次 upsert。
- **UPDATE / upsert 的更新子句不得包含 `created_at` / `created_by`**：既有行的创建审计保持不变。
- **`update(old, new)` 废弃**：同 id 委托 `replace`；异 id 抛 `IllegalStateException`（换行改用 `removeById` + `append` 或 `clearAndAppend`）。
- **顺序契约**：替换不再改变元素位置（三桶时 `update` 会把元素搬到末尾）。
- **升级动作**：仓储补 `getUpdatedItems()` 消费；子实体推荐模式二（id 预生成），模式一退回批量 UPDATE + 批量 INSERT 并保证 id 回填。

### 新增

#### 单根分发（扇出根）与启动期路由诊断（pragmatic-ddd-core）

- **新增 `IEventRegistry.registerFanoutRoot(Class)`**：为事件登记单根分发节点后，写库路径只发布一条分发消息，由消费侧扇出到各真实订阅者；未调用的事件行为不变。
- **注册期约束**：必须在该事件第一个订阅者注册之前调用，否则抛 `IllegalStateException`；重复调用幂等；仅 MQ 实现真实生效，本地实现为 no-op 并输出 WARN。
- **拓扑改写**：框架创建保留别名 `__dispatch__` 的空处理器节点，将无真依赖的订阅者改挂其下；有真实前置依赖的订阅者保持原拓扑。
- **启动期校验与诊断**：校验扇出根事件的根订阅者恰为分发节点、分发 topic 可解析（否则 fail-fast）；打印事件 → topic 路由概览、单根拓扑与空扇出告警，并对未显式配置 / 无可用 topic 的事件 WARN。
- **滚动升级兼容**：分发消息的别名在本实例解析不到时，按本地根订阅者兼容扇出，避免混部期间丢消息；普通别名解析不到仍记录 ERROR 后丢弃。
- **保留别名**：业务订阅者不得使用 `_root_` / `__dispatch__`。

#### Topic 解析器支持批量分组（pragmatic-ddd-core）

- **新增 `Builder.eventTopic(Class, topic)`**：按事件类型登记 topic，避免类名字面量。
- **新增 `Builder.eventTopics(topic, Class...)`**：将一组事件批量登记到同一 topic；同一事件登记到两个不同 topic 的分组时构建期失败。
- **解析优先级**：订阅者级 → 事件级 → 批量分组级 → 全局默认；事件级精确配置覆盖分组配置。
- **新增 `isExplicitlyConfigured(Class)`**：供启动期路由诊断区分显式配置与全局默认。

#### 消费分组策略可插拔（pragmatic-ddd-rocketmq）

- **gRPC 新增 `IConsumerSpecProvider` / `ConsumerSpec`**：由框架内全量 topic 与统一配置产出消费组名、订阅 topic 集合、`ClientConfiguration` 与重试上限。
- **Remoting 新增 `IRemotingConsumerSpecProvider` / `RemotingConsumerSpec`**：产出消费组名、订阅 topic 集合、`DefaultMQPushConsumer` 工厂与重试上限。
- **默认策略**：`SharedConsumerSpecProvider` / `SharedRemotingConsumerSpecProvider` 保持单消费组、单 Consumer 订阅全部 topic；应用声明同类型 Bean 即可按业务域拆分多消费组。

#### Producer 自建 / 外部注入双路径（pragmatic-ddd-rocketmq）

- **两个管理器均支持 `.producer(...)`**：外部注入的 Producer 由应用全权管理，框架只使用、不关闭；未注入时框架自建并在 `shutdown` 回收。
- **gRPC 新增 `.producerConnection(ClientConfiguration)`**：框架自建 Producer 时可自定义连接参数，缺省仅设置 endpoints。

#### RocketMQ 自动装配三拆分与协议开关（pragmatic-ddd-spring-boot）

- **新增 `DddRocketMqCommonAutoConfiguration`**：产出与协议无关的 `RocketMqProperties` 与默认 `IEventSerializer`，不随协议开关消失。
- **新增 `DddRocketMqGrpcAutoConfiguration`**：`protocol=grpc` 且 classpath 存在 `rocketmq-client-java` 时装配 gRPC 管理器；SDK 缺失时整块静默跳过。
- **Remoting 装配保留为默认**：`DddRocketMqAutoConfiguration` 仅在 `protocol=remoting`（缺省）时生效。
- **新配置项 `pragmatic-ddd.event.rocketmq.protocol`**：取值 `remoting` / `grpc`；`AutoConfiguration.imports` 与 Outbox 装配的 `afterName` 已同步。

### 修复：`TrackedList.replace` 未知行标识按新增处理（pragmatic-ddd-core）

`replace(item)` 的 `item.id()` 不在基线、也不在新增 / 删除桶时，此前被静默放入更新桶（`getAllItems()` 看不到、落库时发一条命中不到行的 UPDATE），与 javadoc 及四桶路由表不一致。

- **路由修正**：未命中任何桶时改由新增路由裁决 —— 进新增桶发 INSERT，不再进更新桶（`replaceWithId` 回落 `appendWithId`）。
- **不变量恢复**：更新桶内的 id 必在基线，`replace` 过的对象必然出现在 `getAllItems()`。
- **行为变化**：不加载基线直接 `replace` 一个库中已有的行，由 UPDATE 变为 INSERT（可能撞唯一键）；改一行须按聚合加载基线，整表物理换行仍走 `clearAndAppend`。

### 修复：物理换行后 `append` 同 id 的路由（pragmatic-ddd-core）

`clearAndAppend(...)` 之后同一 id 会同时存在于删除桶与新增桶（物理换行的合法跨桶）。此时再 `append` 同 id，此前会命中「删除后复活」路由，导致 `getAllItems()` 出现两条同 id、旧行被摘出删除桶（不 DELETE）、待插入行停在旧值。

- **路由修正**：`appendWithId` 的新增桶判断上移到删除桶之前（与 `replaceWithId` 同优先级），物理换行后 `append` 改的是**待插入的新行**，删除桶保持不变。
- **语义确认**：`clearAndAppend` 之后对该 id 的 `append` / `replace` 均替换待插入行、`removeById` 移出待插入行并只删旧行。
- **不受影响**：普通新增、删除后 `append` 复活（仍进更新桶）、连续 `append` 同 id、模式一 null id。

## [2.2.0] — 2026-11-10

### 升级指引（2.1.0 → 2.2.0，破坏性变更迁移）

本次含破坏性变更，升级前按序处理：

1. **`sqlSessionFactory` 入参收敛**：`MyBatisConfig.sqlSessionFactory` 从 `List<TypeHandlerContext>` 改为单个 `TypeHandlerContext`，不再逐个注入各聚合上下文。
2. **聚合侧改为声明式**：`{Agg}MybatisTypeHandlerConfig` 由产出 `TypeHandlerContext` 改为产出 `TypeHandlerDeclaration`；三参 `of(...)` 重载既有调用面零改动，直接 `new` canonical 构造器的调用点需补第五参 `customHandlers`。
3. **轮询对账移除**：删除 `ReconciliationScanner` / `ScanConfig` / `IReconciliationCandidateProvider`；依赖定时扫描兜底的接入方改为保障事件链路（Outbox + 消费重试 + DLQ 告警），需要回填/修复存量时自备 ID 集合调用 `ReconciliationManager.reconcileBatch`。
4. **集合列契约收紧**：`ListTypeHandler` 未登记列标签直接抛 `IllegalStateException`，须在 `CollectionMapping` 声明 `columnLabel` / `table`，并与 Mapper XML 的 `column` / SQL `AS` 别名逐字符一致；无任何集合声明时不再注册 `List.class`。
5. **`save` 路由语义变化**：`IRepository.save` 现在优先识别删除意图（`isEntityDelete` → `remove`），自定义仓储若覆写了 `save` 需同步该优先级。
6. **参考实现**：迁移样例见 `examples/order-example` 的 `MyBatisConfig` 与 `OrderMybatisTypeHandlerConfig`。

### 新增

#### 自定义 TypeHandler 注册通道（pragmatic-ddd-mybatis）

- **新增 `CustomTypeHandlerMapping`**：javaType 与 handler 实例的显式配对声明单元，handler 约定无状态、不依赖框架共享组件（`EnumValueResolver` / `JsonSerializer` / `JdbcJsonValue` 不注入）。
- **`TypeHandlerDeclaration` 新增第五组件 `customHandlers`**：聚合侧可声明框架三通道（枚举 / 值对象 / 集合列）未占用类型的自定义 handler；三参 `of(...)` 重载保留，既有调用面零改动（canonical 构造器 4 参变 5 参，直接 `new` 的调用点需补参）。
- **`TypeHandlerAssembler` 新增合并期校验 R11–R14**：自定义键与框架三通道同键 fail-fast（错误信息按通道指路 SPI 或补位语义）；多声明同键不同 handler 实例 fail-fast（同实例幂等通过）；泛型可解析时校验与 javaType 的同型/子型关系，解析不出（raw 实现）跳过；javaType 与 handler 非空在声明单元构造期兜底。
- **`TypeHandlerContext` 追加自定义通道**：注册顺序「框架三通道先、自定义通道补位」，合并期互斥校验保证无覆盖；触碰 MyBatis 内置默认映射（如 `Long` / `String`）时装配期打 WARN，全局生效影响显性化。
- 无集合声明时可用自定义通道补位注册 `List.class` handler；有集合声明时同键 fail-fast（`ListTypeHandler` 不支持整类替换，元素转换走 `ElementConverter`）。

### 变更

#### 工作单元删除语义收敛（pragmatic-ddd-core）

- **`IRepository.save` 改为删除意图优先路由**：已删除（`isEntityDelete`）走 `remove`，新建走 `insert`，其余走 `update`；删除优先级最高，新建后立即删除的聚合也走 `remove`，实现方不得覆写该判断。
- **`AggregateRoot.clearWorkUnitState` 复位删除标记**：清理工作单元时同步 `setEntityDelete(false)`，避免实例复用导致二次 `save` 重复删除（新增 `SaveRoutingTest` / `AggregateRootDeleteStateTest` 覆盖）。

#### MyBatis 复杂类型装配改为「声明与装配分离」（pragmatic-ddd-mybatis / pragmatic-ddd-spring-boot）

- **新增 `TypeHandlerDeclaration`**：聚合侧只声明 `enumRules` / `voTypes` / `collections` 与预留给多数据源的 `scope`，不再持有 `EnumValueResolver`、`JsonSerializer`、`JdbcJsonValue` 等运行时组件。
- **新增 `TypeHandlerAssembler`**：合并全部声明并在启动期 fail-fast（同一枚举两种策略、同一类型同时出现在两通道、`voTypes` 未实现 `IValueObject`、集合元素枚举未声明策略、同列标签不同类型/不同转换器、`scope` 非 `default`），产出唯一的 `TypeHandlerContext`。
- **新增 `DddMybatisTypeHandlerAutoConfiguration`**：收集容器内全部声明合并为单例 `TypeHandlerContext`；业务自定义该 Bean 时自动退让；`JdbcJsonValue` 优先取显式 Bean，否则按数据源产品名探测，无数据源时回落透传实现。
- **破坏性变更**：`MyBatisConfig.sqlSessionFactory` 入参从 `List<TypeHandlerContext>` 改为单个 `TypeHandlerContext`。每个聚合各建一个上下文时，MyBatis 对 `List.class` 的全局单槽会让后注册者覆盖前注册者（只有最后一个生效），这是本次收敛的直接动因；接入方需把 `{Agg}MybatisTypeHandlerConfig` 改为产出 `TypeHandlerDeclaration`。
- 新增 `EnumValueResolver.registerIfAbsent`：仅未注册时兜底注册，不覆盖既有策略。

### 移除

- `ListTypeHandler` 移除 `defaultListType` 兜底构造参数；按序号读取的重载改为通过结果集元数据反查列标签，与按列名读取走同一套路由。
- `ListTypeHandler` 遇到未登记列标签不再兜底还原，改为抛 `IllegalStateException` 并列出已登记标签。
- 无任何集合列声明时不再注册 `List.class` 处理器（空标签表会清空全局映射并让其它聚合的集合列失效）。
- 集合元素枚举的兜底注册不再隐式使用 `CODE` 覆盖声明阶段指定的 `EnumRule`。

### 修复

- **Outbox Relay 异常可见化与调度存活（pragmatic-ddd-core）**：周期任务改经 `pollOnceSafely` 调度，捕获并记录 `Throwable`，避免 `scheduleAtFixedRate` 因单次异常永久抑制后续轮询，同时让异常栈进入日志；`claimPending` 失败、单条消息投递失败、失败记账失败分别以 `WARNING` 记录（含消息 ID 与异常栈），单条失败不再影响同批其余消息。
- **修复 RocketMQ 多 topic 路由下消费通道创建错误（pragmatic-ddd-rocketmq）**：同一消费组改为只创建一个 Consumer，并订阅 `ITopicResolver.getAllTopics()` 返回的全部 topic。原实现按 topic 各建一个同组 Consumer：Remoting 下同 JVM 的第二个 Consumer 因消费组重复注册抛 `The consumer group[...] has been created before`，导致应用启动失败；gRPC 下同组订阅集合不一致，部分队列可能无人消费。同时修复多 topic 集成测试按全限定类名匹配、实际未覆盖分流的问题。
- 修复多聚合各自注册 `TypeHandlerContext` 时 `ListTypeHandler` 相互覆盖、集合列回读退化为 `List<JSONObject>` 并在业务取值时抛 `ClassCastException` 的问题。
- 修复 `defaultListType` 取自 `Map.copyOf` 无序迭代导致的兜底类型不确定（跨 JVM 启动可能变化）。

## [2.1.0] — 2026-10-30

### 新增

- **异构数据同步事件契约（pragmatic-ddd-core）**：新增 `IDataSyncEvent` / `BaseDataSyncEvent` / `DataSyncAction`，用于同源直读与异构副本双模下的同步动作分流（删除 → `PURGE`，聚合缺失转 purge）。
- **PostgreSQL 方言支持（pragmatic-ddd-mybatis）**：`{outbox,compensation,id}/postgres/*.xml` 方言版 Mapper（namespace 与 MySQL 版相同、语句 `databaseId="postgres"`，使用方扫描方言目录并为 `SqlSessionFactory` 设置 `VendorDatabaseIdProvider` 或 `setDatabaseId("postgres")`，MySQL 侧零变更）；`claimPending` 改用物化 CTE（`AS MATERIALIZED`）+ `FOR UPDATE SKIP LOCKED`（普通子查询会被嵌套循环逐行重估导致超批次认领，必须物化），`releaseStaleClaims` 换 `CURRENT_TIMESTAMP - make_interval(...)`，可空参数全部显式 `jdbcType`。
- **三张表 PG 建表脚本**：`outbox-schema-postgres.sql` / `compensation-log-schema-postgres.sql` / `id-segment-schema-postgres.sql`（`LONGTEXT→text`、`DATETIME(3)→TIMESTAMP(3)`、内联索引拆独立 `CREATE INDEX`，幂等可重跑）。
- **真实 PG 集成测试**：`PostgresTestSupport` + Outbox（含并发认领不重不漏）/ 补偿 / 号段（含并发行锁）/ TypeHandler（jsonb 通道）四套用例，与 MySQL 版逐条对称；PG 驱动仅 test scope，不进框架产物。
- **父 POM `dependencyManagement` 登记 `org.postgresql:postgresql`**（仅 test scope 引用）。
- **examples 读模型示例**：新增 `IOrderReadSource` / `OrderRowProjection` / `OrderDbReadSource` / `OrderRowSummaryReducer` 与 `OrderRowMapper.xml`，演示数据库直读投影链路。

### 变更

- **投影查询接口注释对齐双模读源（pragmatic-ddd-core）**：`IListQuerySearcher` / `IOneQuerySearcher` / `IPagedQuerySearcher` / `IProjectionByIdSearcher` / `IReducer` 仅 Javadoc 修订（同源直读 vs 异构副本），方法签名与泛型未变，二进制兼容保留。

### 修复

- `MybatisCompensationLog` 主键冲突判断补充标准 SQLState「23 类」：PostgreSQL 驱动抛 `PSQLException`（SQLState 23505）而非 `SQLIntegrityConstraintViolationException`，原 `instanceof` 判断在 PG 下漏判，重复登记不再被正确翻译为 `CompensationRecordConflictException`（MySQL 行为不变）。

## [2.0.0] — 2026-10-14

> 全新一代版本：以 `com.pragmatic-ddd` 命名空间从零构建，视为无历史包袱的全新初始版本。
> 下述能力均为 2.0.0 首发内容，不承载任何旧版 API 的兼容义务。

### 变更

#### 事件基础设施与 Spring 集成（pragmatic-ddd-kafka / -rocketmq / -spring-boot）

- **配置前缀统一至框架命名空间 `pragmatic-ddd.*`**（Breaking）：此前散落在根命名空间的事件类配置项全部收口到
  `pragmatic-ddd.event.*` 子树，与已带前缀的 `pragmatic-ddd.outbox.*`、`pragmatic-ddd.compensation.*` 对齐。
  - `event.bus` → `pragmatic-ddd.event.bus`
  - `kafka.*` → `pragmatic-ddd.event.kafka.*`（含 `KafkaConfiguration` / `DddKafkaAutoConfiguration` 的绑定前缀）
  - `rocketmq.*` → `pragmatic-ddd.event.rocketmq.*`（含 `RocketMqProperties.bind` 的绑定前缀）
  - **不提供旧键兼容回退**：旧键（`event.bus` / `kafka.*` / `rocketmq.*`）不再被识别，走默认（缺省即 RocketMQ 装配）。
  - 迁移方式：将上述键整体加上 `pragmatic-ddd.` 前缀（事件类再加 `event.` 中间层）即可；总线取值 `kafka` / `rocketmq` 不变。

#### 核心模块 pragmatic-ddd-core

- **移除轮询式对账（定时扫描）**（Breaking）：对账触发收敛为事件驱动的单条自愈，框架不再提供常驻周期扫描与候选 ID 来源。
  - **删除** `ReconciliationScanner`（周期调度 + 并行对账）、`ScanConfig`（扫描参数载体）、`IReconciliationCandidateProvider`（候选 ID 来源 SPI）三个类型；框架不再持有任何调度线程与线程池。
  - `ReconciliationManager.reconcileBatch(Class, Collection<ID>)` **保留**，语义改为「由调用方自备候选 ID 集合的批量对账」（新增副本回填 / 运维修复存量漂移），不再与任何调度绑定；原注释「定时 / 扫描器」作废。
  - `Reconciler` / `ReconciliationManager` / `ReconciliationRegistry` / `ReconciliationContribution` / `IReconcileDedup` 均不变，L2 写后延迟复核链路不受影响。
  - 迁移方式：依赖定时扫描兜底的接入方改为 ① 保障事件链路（Outbox + 消费重试 + DLQ 告警），② 需要回填/修复时自行准备 ID 集合调用 `reconcileBatch`。
- **order-example 移除轮询对账接线**（Breaking）：删除 `OrderReconciliationCandidateProvider`、
  `OrderRepository#findReconcileCandidateIds` 与 `OrderMapper.selectReconcileCandidateIds`；
  `ReconciliationConfig` 不再产出 `ReconciliationScanner` Bean；移除 `order.reconcile.scan.*` 五个配置项
  （`initial-delay-seconds` / `interval-seconds` / `batch-size` / `change-window-minutes` / `concurrency`）。
  对账触发保留 `OrderReconcileHandle`（`OrderDataSyncEvent` 的 `DELAYED` 订阅者），去重配置
  `order.reconcile.dedup.window-seconds` 不变。

- **删除投影源登记中心 `ProjectorRegistry`**（Breaking）：其能力在 `#fc6fd49`（写编排下沉 `AbstractProjectionSource.sync`）与 `#6d3506f`（读能力由源自身 `implements` 查询族）之后已无主代码消费者——全仓库仅剩一处装配往里 `register`、没有任何 `getSource` / `findSource` / `getProjector` 调用。框架的源登记事实来源统一收敛到 `ReconciliationRegistry`（经 `List<IReadModelReplica<?>>` 集合注入自动收集副本，新增副本无需任何装配改动）。迁移方式：写侧订阅者与读侧读服务改为直接构造注入目标源实例或领域源端口；按 id 反查源的场景请自行审视是否必要（按既有反模式清单，不应存在）。`ProjectionSourceConflictException` / `ProjectionSourceNotFoundException` 作为使用方可选的语义化异常保留。

- **删除投影同步门面 `AggregateProjectorSupport`**（Breaking）：`project → materialize` 与 `purge` 编排下沉到 `AbstractProjectionSource`（新增 `sync(aggregate)` / 复用 `purge(id)`）；`ProjectorRegistry` 同步删除仅被门面使用的 `sourceById(String)` 与 `getSource(String id)` 两个按 storeId 反查方法。调用方（事件处理器、`IReadModelResynchronizer`）改为直接持有并注入目标源实例（如 `OrderEsSource` / `OrderRedisSource`）后调用 `source.sync(order)` / `source.purge(id)`，消除调用方本就持有目标源时「按 target 反查源」的绕行冗余与 `Source ⇄ Registry` 双向依赖风险。

- **默认命令执行器支持事务**（Breaking）：`CommandExecutor` 构造器由 `(IEventManager)` 改为
  `(IEventManager, TransactionOperations)`，落库收敛为"同一事务内 `repository.save` → 事务提交后再发布领域事件"。
  单聚合根常映射为多张表（主表 + 从表），一次 `save` 发出多条 SQL，此前 `CommandExecutor` 无事务边界，
  中途失败会残留"主表已写、从表未写"的撕裂态；现整体回滚。**事件发布必须晚于提交**——否则提交前发出、
  事务随后回滚，会让下游收到数据库中并不存在的业务事实。无事务场景须显式传入 `NoOpTransactionOperations`
  （该实现置于 `test`，生产不提供）。
- **`AbstractCommandExecutor` 事件清空移入 `finally`**：此前落库失败、事务回滚或事件发布失败时，
  `clearWorkUnitState()` 不会执行，聚合根上残留脏事件，被后续重试一并带入；现无论成败必定清理。
  规则校验短路（第 2 步）发生在进入 `try` 之前，聚合根仍保留领域逻辑已收集的事件，属既有行为：
  该场景命令已被拒绝、聚合根不会提交，由调用方整体丢弃该实例。
- **工作单元执行模型三阶段化**（`AbstractUnitOfWork` / `UnitOfWork` / `OutboxUnitOfWork`）：
  领域逻辑与规则校验移至**事务外**（阶段一 `validateAndCollect`），持久化收敛为**独立的数据库事务**（阶段二 `persistAndCollect`），
  事件发布保持在**事务外**（阶段三 `dispatchEvents`）。规则校验中的外部调用与旧快照查询不再占用数据库连接，
  检验失败时事务根本不开启（一个库都不碰）。
- **`persistAndCollect` 钩子语义与签名收紧**（Breaking）：签名由
  `persistAndCollect(List<UnitOfWorkEntry<?, ?>>, List<IDomainEvent>)` 简化为 `persistAndCollect(List<UnitOfWorkEntry<?, ?>>)`，
  仅负责持久化与 outbox 配对；不再执行领域逻辑与规则校验，也不再接收/写入事件列表（汇总已归属阶段一、发布归属 `dispatchEvents`）。
  自定义 `IUnitOfWork` 子类需同步移除 `persistEntry` 内的逻辑与校验步骤及该形参。
- **校验失败异常类型变更**（Breaking）：工作单元 `commit()` 由抛 `BrokenRuleException`（单条 failFast）
  改为抛 `BrokenRuleAggregateException`（聚合全部违反），一次返回跨聚合的全部校验错误。
  捕获 `RuleException` 的既有处理逻辑不受影响。
- **`committed` 置位时机修正**：由 `commit()` 开头移至阶段三之后，
  修复阶段一/二失败时 `close()` 不再清理事件、导致事件残留在聚合根被后续误发的问题。
- **工作单元事务边界上提基类**：`AbstractUnitOfWork` 统一持有 `TransactionOperations` 并在阶段二开启事务；
  `UnitOfWork` / `OutboxUnitOfWork` 不再各自实现事务，多个聚合（含同一聚合的多次操作）的持久化必然落在
  **同一个数据库事务**内，任一条目失败整体回滚。修复默认 `UnitOfWork` 无事务导致"数据部分写入 + 事件不发的撕裂态"。
- **`UnitOfWork` / 子类构造器变更**（Breaking）：`UnitOfWork(IEventManager)` 改为 `UnitOfWork(IEventManager, TransactionOperations)`；
  `OutboxUnitOfWork` 构造器签名不变（仍含 `TransactionOperations`，语义改为转交基类）；自定义 `AbstractUnitOfWork` 子类必须 `super(txOps)`。
  事务为必填，无事务场景须显式传入 `NoOpTransactionOperations`（该实现置于 `test`，生产不提供）。
- **`AbstractApplicationService` 构造器调整**（Breaking）：移除 `(IEventManager)` 单参便捷构造器与 `(IEventManager, ICommandExecutor)` 两参构造器，
  新增 `(IEventManager, TransactionOperations)` 便捷构造器；全自定义构造器 `(IEventManager, ICommandExecutor, Supplier<IUnitOfWork>)` 保留。
  消除"使用工作单元即默认有事务"的假事务陷阱。
- **事务抽象包迁移**（Breaking）：`TransactionOperations` / `TransactionCallback` / `Propagation`
  由 `io.pragmatic.ddd.application.outbox.spi` 迁至 `io.pragmatic.ddd.application.spi`（通用事务抽象，与 outbox 解耦；
  顺带解除 `DbSegmentAllocator` / `IdGeneratorConfig` 对 outbox 包的依赖）。旧包类型已删除。
- **读模型对账收敛为「源即副本」**（Breaking）：取消独立的对账目标概念，副本的自我维护能力下沉为源自身契约。
  读侧源（`AbstractProjectionSource`）实现 `IReadModelReplica` 后，写（`materialize` / `purge`）、读（查询族）
  与对账（`readVersion` / `rebuild` / `purgeOrphan`）收敛于同一对象，一个副本只需一个类。
  - **删除** `ReconciliationTarget`，由 `ReplicaKey`（聚合类型 + 副本标识，`record`）取代其值语义位置。
  - **删除** `IReadModelVersionResolver` / `IReadModelResynchronizer` 两个 SPI 接口，能力并入 `IReadModelReplica`。
  - **删除** `ProjectorRegistry.targetOf(ProjectionSource)`（target 已不存在）。
  - `ReconciliationRegistry` 由 resolver / resyncer 双表合并为单表 `Map<ReplicaKey, IReadModelReplica<?>>`，
    登记入口为 `registerReplica` / `registerReplicas`；`replicaKeysOf(aggregateType)` 由 O(n) 线性扫描改为 O(1) 前缀索引；
    重复登记由静默覆盖改为抛 `ReconcileDuplicateReplicaException`，未登记取用由返回 `null` 改为抛 `ReplicaNotFoundException`。
  - `ReconciliationManager.reconcile(Class, ID)` / `reconcileBatch` 返回类型改为 `Map<ReplicaKey, Reconciliation>`；
    `reconcile(ReconciliationTarget, ID)` 改为 `reconcile(ReplicaKey, ID)`；新增 `reconcileReplica(IReadModelReplica, Class, ID)`
    供调用方已持有副本实例时直取对账、避免按聚合类型全量遍历。
  - `IReconcileDedup` 的 `shouldSkip` / `mark` 参数由 `ReconciliationTarget` 改为 `ReplicaKey`。
  - `Reconciler` 参数命名归位：`replica`（读侧副本，原误称 `target`）+ `writeModel`（写模型，原误称 `source`）。
  - **`AbstractProjectionSource` 泛型形参由 2 个扩为 3 个**（`<T extends AggregateRoot<ID>, ID, P>`），
    使源直接实现 `IReadModelReplica<ID>` 而非 `<Object>`：`readVersion` / `rebuild` 接收真实标识类型（如 `Long`），
    子类不再需要手工转换。`ProjectorRegistry` 的字段与 4 个方法泛型同步补 `ID` 形参。
  - **新增两个抽象方法** `readVersion(ID)` / `rebuild(ID)`（子类必须实现；不提供默认实现，因「每个源都必须可对账」是框架不变式）；
    新增 `purgeOrphan(ID)` 默认实现（委托 `purge`，不可命名为 `purge` 以避免与源既有 `purge(Object)` 在类型擦除后重载歧义）。
  - `IReadModelReplica` / `ReplicaKey` 置于 `repository` 父包，使 `query.projection` 与 `reconciliation` 两个子包
    互不依赖、共同依赖该契约（此前 `query.projection` 单向依赖 `reconciliation`）。
  - ⚠️ **`readVersion` 缺省值语义由实现自定**：`0` = 副本缺失、需重建（判 STALE）；`-1` = 未追踪（判 UNTRACKED，**不触发重建**）。
    实现须按本副本物理存储语义选择；误用 `-1` 将使副本永久落后且静默无告警。
- **order-example 对账收敛**（Breaking）：`OrderEsSource` / `OrderRedisSource` 落地
  `readVersion`（ES 读 `_version`、Redis 解投影 JSON 内嵌 version，副本缺失均返回 0）与 `rebuild`（`findById` → `sync`），
  并注入 `OrderRepository`；删除 `OrderEsVersionResolver` / `OrderEsResynchronizer` / `OrderRedisVersionResolver` /
  `OrderRedisResynchronizer` 四个适配器类（副本类数由 3 降至 1）；`OrderEsTargets` / `OrderCacheTargets` 的
  `TARGET_*` 常量替换为 `REPLICA_ID` + `REPLICA_KEY`；`ReconciliationConfig` 由注入两个 SPI 集合
  改为注入 `List<IReadModelReplica<?>>`（源即副本，装配同源）。

### 新增

#### 核心模块 pragmatic-ddd-core

- **实体与聚合根**：`AbstractEntity` / `AggregateRoot` / `IEntity`，提供统一标识、软删标记、审计字段、
  乐观锁版本号与基于身份标识的等同性；聚合根组合规则校验、领域事件收集、操作追踪与工作单元清理。
- **值对象**：`ValueObject`（基于 `equalityComponents()` 的结构相等性）与 `IValueObject` / `IEnumValue` / `IParamObject` 标记接口。
- **业务规则引擎**：无状态规则容器 `EntityRule`，校验项接收「新模型 + 旧模型」双参数，支持 failFast、
  运行时增删改（append / replace / remove）与两级激活条件（`IActiveRuleCondition` + `ActiveStatus`）。
- **领域事件**：`BaseDomainEvent` / `IDomainEvent` / `TriggeredEvents`，聚合根 `collectEvent` 收集，
  事件自动归因到操作编码与聚合版本号；SPI 契约（`IEventManager` / `IEventPublisher` / `IEventRegistry` /
  `IEventLifecycle` / `IHandle` / `IExecuteCondition` / `ISubscriberOrderManager` / `ITopicResolver` 等）
  与本地线程池实现 `ThreadPoolEventManager`。
- **操作追踪**：`OperationRegistry` / `EntityOperation` / `TriggeredOperations`，用于领域事件归因。
- **仓储与查询**：写模型契约 `IRepository` 与抽象基类 `AbstractRepository`（落库前统一触发聚合根数据同步钩子）；
  读模型查询包 `repository.query` 按职责与受众拆为四个子包（根包仅 `package-info`，无查询门面与编排基类）：
  `criteria`（条件族契约 `OneQueryCriteria` / `ListQueryCriteria` / `PageQueryCriteria`）、
  `paging`（分页 / 滚动值对象）、
  `projection`（投影模型 `IAggregateProjection`、`IAggregateProjector`、四个查询族 SPI
  `IProjectionByIdSearcher` / `IOneQuerySearcher` / `IListQuerySearcher` / `IPagedQuerySearcher`、
  裁剪器 `IReducer`、写读对账一体源 `AbstractProjectionSource<T, ID, P>` 与登记中心 `ProjectorRegistry`）、
  `exception`（读侧异常体系），依赖单向向下无包级循环；
  读模型对账子包 `repository.reconciliation`（`Reconciler` / `ReconciliationManager`，支持补偿、去重与版本对账）。
- **查询能力以查询族 SPI 下沉到源**：检索实现是源自身的方法（源 `implements` 查询族），不再有独立的
  `*Searcher` 类与运行期查表；「源支持哪些族」由 `implements` 的泛型实参编译期钉死。
- **读侧编排收进应用服务**：移除 `AbstractProjectionQuery` 三跳编排基类、`IAggregateQuery` 与 6 个 ISP 查询
  trait；读服务改为 `implements IQueryApplicationService` 并注入领域层源端口，按族分派完成
  「查全量 → 裁剪」两跳，不再有 `fallbackChain()` 回源链。
- **`ProjectorRegistry` 极薄化**：仅保留 `register` / `getSource` / `findSource` / `getProjector`，
  移除 `resolveProjector` / `resolveSource` / `registerDefaultSource` / `sourceByProjection` / 检索器与裁剪器查询。
- **裁剪器改名并瘦身**：`IProjectionReducer` → `IReducer`，移除 `sourceType()`；`getReducer` 未注册返回 `null`，
  不再抛冲突异常（同一子投影可由多个源各自产出）。
- **应用层**：`AbstractApplicationService`、工作单元（`IUnitOfWork` / `AbstractUnitOfWork` / `UnitOfWork`）、
  命令执行器（`ICommandExecutor` / `AbstractCommandExecutor`，含 DryRun 试跑）与实体装配工具（`EntityFactory` / `EntityUpdater`）。
- **事务性 Outbox**：`application.outbox` 子包（`OutboxUnitOfWork` 同事务落库 +
  `EagerOutboxPublisher` 提交后推送、`OutboxRelay` 兜底轮询补偿），存储 SPI `IOutboxStore` / `TransactionOperations` 由基础设施模块实现。
- **变更追踪**：`track` 子包，提供 `TrackedList` / `TrackedMap` 变更追踪集合。
- **ID 生成**：`base.id` 子包，号段模式 ID 生成器体系（`IIdGenerator` / `IIdSegmentAllocator` /
  `LongSegmentIdGenerator` / `StringSegmentIdGenerator` 等）。

#### 基础设施集成

- **RocketMQ（pragmatic-ddd-rocketmq）**：`RocketMqEventManager`（Remoting 协议，兼容 4.x / 5.x Broker）与
  `RocketMqGrpcEventManager`（gRPC / Proxy 协议），通过 `RocketMqConfig` 统一配置、Builder 构建、
  `start()` / `shutdown()` 受控生命周期。
- **MyBatis（pragmatic-ddd-mybatis）**：统一类型处理器装配 `TypeHandlerContext`（枚举 / JSON / 集合三类处理器，零 Spring 依赖）、
  事务性 Outbox 存储 `MybatisOutboxStore` 与号段 ID 分配 `DbSegmentAllocator`。
- **占位模块**：`pragmatic-ddd-kafka`、`pragmatic-ddd-spring-boot` 为规划中占位模块（暂仅 POM）。

#### 工程配套

- 新的 Maven 坐标 `com.pragmatic-ddd`，多模块结构（parent / bom / core / rocketmq / kafka / mybatis / spring-boot / examples）。
- Java 17 最低版本要求。
- 核心依赖：fastjson2 2.0.53、commons-lang3 3.17.0、slf4j 2.0.16、JUnit Jupiter 5 + AssertJ 3.27.3、RocketMQ 客户端 5.x。
- 许可协议：Apache License 2.0。
- 文档与规范：README 使用指引、package-info.java Javadoc、CONTRIBUTING / CODE_OF_CONDUCT / SECURITY。

### 说明

- 本版本为全新初始版本，不提供与旧版 easy-domain（`cn.easylib` 坐标、旧 API）的迁移路径；
  旧版用户请直接按 README 与 `documentation/` 使用 2.0.0 新 API。
- 版本状态：已发布（2026-10-14），后续按语义化版本规范维护。

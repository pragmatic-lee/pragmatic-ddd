# 防跑偏硬约束（Hard Constraints）

> 源：`documentation/best-practices/` 下各篇——`aggregate-structure.md`（约束 15：包落点判据）、`aggregate-identification.md`（约束 13：跨聚合只持 ID）、`enum-value.md`（E1~E3 枚举基础类型）、`aggregate-evolution-design.md` 与 `order-rule-pattern.md`（旧快照机制 / 规则容器命名与校验边界）、`registry-design.md`（注册表 public / INSTANCE / 消息码聚合前缀）、`event-modeling.md`（事件过去式 / buildEvent / 事件值分级）、`aggregate-design.md`（聚合根规范 / 零基础设施依赖）、`application-collaboration.md`（约束 10 / 11 / 16 / 26：应用服务落点、注入白名单与多聚合编排）、`event-subscriber-pattern.md`（约束 17：订阅三要素、同聚合绑定与别名规范）、`projection-design.md`（E4：投影领域类型边界）、`multi-module-layout.md`（约束 18：模块依赖方向；约束 9 的模块级双检）、`dependency-declaration.md`（约束 23 / 24：依赖实现落位与读聚合选路）、`broadcast.md`（约束 25：广播订阅落位与显式注册）。本卡为上述 15 篇的集中蒸馏清单，供 S4 自检与 S7 评审逐条核对。
> 派生时间：2026-12-19（修正 2/3/7/12/16/17；新增 20~27；源登记 15 篇） · 框架版本：3.1.0-SNAPSHOT
> **用途**：S4 生成后自检逐条核对；S7 评审逐条检查。任一条不满足即修正后重新核对。

## 通用红线（所有聚合代码通用）

| # | 约束 | 违反后果 |
| --- | --- | --- |
| 1 | 注册表类必须 `public`，私有构造 + `INSTANCE` 单例 | 反射注册静默失败，违规描述空白 / `OperationException` 延后暴露 |
| 2 | `MessageCode.localCode` / `EntityOperation.code` 在注册表内唯一，且 `code` 与常量字段名完全一致；规则消息码带聚合前缀 + 全大写下划线（如 `ORDER_AMOUNT_POSITIVE`） | 后者覆盖前者，码与描述错位；跨注册表难以排障 |
| 3 | 规则容器无状态；仅注入领域服务契约引用（本聚合 `Abstract{Agg}Repository`（或项目自选的 `I{Agg}Repository` 端口）仅可按需注入用于 `supplyOldEntity`，不得注入其他聚合仓储 / RPC） | 破坏单例共享与线程安全；跨聚合调用破坏一致性边界 |
| 4 | 业务方法无 `if + throw` 守卫、无数据组装转换，纯赋值 | 校验散落、方法不可测 |
| 5 | 业务方法内先 `recordOperation` 后 `collectEvent` | 顺序颠倒抛 `OperationException` |
| 6 | 创建事件按 **ID 是否已确定**分两种写法：① **ID 构造时已确定**（构造内已 `setEntityId`，ID 由调用方传入）→ 直接 `collectEvent(XxxEvent.buildEvent(this))`；② **ID 构造期尚未确定**（ID 由框架后置生成 / 构造未调 `setEntityId`）→ 用**延迟事件** `() -> XxxEvent.buildEvent(this)` | 情形 ② 写成直接构造 → 事件定格错误标识（ID 为 null）；情形 ① 用延迟写法虽不报错，但无必要 |
| 7 | 事件命名过去式，经 `buildEvent` 工厂构造；业务事件只带聚合标识 + 订阅方判断所需的少量状态/属性值（判断直接用、不必回源），不带整份业务快照；写入 / 物化 / 对外展示当前状态前必须 `findById` 回源；只发布本聚合自身发生的事实（不替其他聚合发事实） | 语义失真、旧值覆盖新状态；事件归属错误 |
| 8 | 聚合根禁用 `@Data` / `@EqualsAndHashCode` / `@Builder`，用 `@Getter` + `@Setter(PROTECTED)` + `@NoArgsConstructor(PROTECTED)` | 破坏等同性、构造副作用丢失 |
| 9 | `domain/{agg}` 零基础设施依赖，无 Spring / MyBatis / MQ 导入；**分层多模块工程叠加模块级双检**：`{app}-domain` 的 pom 亦不得声明这些依赖（单模块工程只做源码级检查） | 领域层被技术细节污染；拆了模块却未真正隔离 |
| 10 | 每个操作独立 `{Action}Input`，不复用同一 DTO | 大对象共用导致字段冗余与空值陷阱 |
| 11 | Updater / Factory 不校验、不持久化、不发事件 | 打断 `execute` 模板顺序 |
| 12 | 规则校验触发边界：走 `execute()` / `UnitOfWork` 模板时校验与抛异常由模板内置（第 2 步 / 阶段一），应用服务不得再手动调 `satisfiesRule` / `throwBrokenRule*Exception()`；仅非模板路径（如只读试算）才自行「收集 → 抛异常」两步 | 双重校验、违反状态与事件被处理两次；或校验通过却不中断，脏数据落库 |
| 13 | 跨聚合只持 ID 引用，不持其他聚合根对象引用（聚合内嵌值对象允许持有） | 加载整个对象图，聚合边界失效 |
| 14 | 不自定义 ID / 审计 / 版本号 / 软删字段 | 与父类托管能力冲突 |
| 15 | 新类的包落点按 `bp/aggregate-structure.md` 落点判据表执行：参数对象（`IParamObject`）落 `domain/{agg}/param/` 不落 `model/`；枚举 `model/enums/`、值对象 `model/valueobject/`、事件 `event/`；应用层 Input 留 `application/{agg}/input/`，即使实现 `IParamObject` 也不入领域层 | 包失去语义导航，生成期只能临场决策（Coupon 走查已因此返工），评审无法机械核对 |
| 16 | 应用服务落点与注入白名单：`{Agg}WriteService` / `{Agg}ReadService` 落 `application/{agg}/` **根层**，不进 `service/`；`service/` 只放实现 `@DomainService` 契约的类；两服务互不注入；写侧不注入投影源 / `Projector` / `Reducer` / ES·Redis 客户端，读侧不注入写仓储 / `IEventManager` / Updater / `WriteService`；写侧仓储参数必须是领域层抽象基类 `Abstract{Agg}Repository`（若项目声明了可选端口 `I{Agg}Repository` 则注入该端口），不注入基础设施实现 `{Agg}Repository` | 目录语义失效；读写边界消失，读路径可发事件或改聚合，污染写一致性；依赖倒置失效 |
| 17 | 订阅三要素齐备与同聚合绑定：①契约（`I{事件}{业务意图}Handle` + `@DomainService(EVENT_SUBSCRIBER, targetName=事件简单类名)`）②实现（`application/{agg}/service/`，接口名去 `I`，注解按 category）③ `subscriber/` 注册行，三者缺一即不成立；`subscriber/` 只放 `{Agg}EventSubscriberRegistry`；注册表只登记本聚合 `domain/{agg}/event/` 的事件与本聚合实现；别名 `{动作}-on-{触发事件}`、项目规范全局唯一并收口常量类（不写字面量） | 框架不扫 `@Component`，缺注册行启动零报错、事件静默无人消费；注册表越界则退化成跨聚合总线，聚合边界失效；别名散落难排查路由 |
| 18 | 分层多模块工程的模块依赖方向按 `bp/multi-module-layout.md` 依赖矩阵：`{app}-application` 与 `{app}-controller` 不得依赖 `{app}-infrastructure`；`{app}-infrastructure` 不得依赖 `{app}-application`；`{app}-domain` 不依赖任何本方模块；仅 `{app}-bootstrap` 可同时依赖 controller 与 infrastructure，且其内不得出现业务类 / `@Configuration` | 依赖倒置退化为包级约定，模块拆分失去意义 |
| 19 | **仅当使用单根分发（扇出根）时**：`registerFanoutRoot(事件类)` 必须早于该事件第一个 `registerSubscriber`；`_root_` / `__dispatch__` 为保留别名，业务不得占用；仅 MQ 管理器生效（本地 `ThreadPoolEventManager` 为 no-op + WARN）；扇出拓扑与分发 topic 由 `initTopics()` 校验，破坏即 fail-fast | 启动期抛 `IllegalStateException` / `IllegalArgumentException`；本地验证结论与 MQ 不符；无业务后继时白发分发消息 |
| 20 | 规则容器与注册表命名/结构（**阻断部分**）：容器 `{Agg}Rule extends EntityRule<{Agg}>`、注册表 `{Agg}RuleRegistry extends BrokenRuleRegistry`（`public` + 私有构造 + `INSTANCE`）。**提醒部分（Advisory，不阻断）**：全部不变量在覆写的 `public void init()` 中 `addRule`、构造器主动调一次 `init()`、`init()` 不降为 `protected`、不另造私有 `registerRules()`——均为推荐写法；违反仅记建议项 | 阻断部分违反：命名不统一难以机械核对；提醒部分违反：`reset()` 后规则不重建 / 规则集可能为空导致校验通过，仅记建议项、不阻断 |
| 21 | 校验职责边界：不变量判定只集中在规则容器 `addRule` Lambda；外部校验契约（`I{Agg}{X}Service`）实现只做取数并转换为 `RuleCheckResult`，不重复判定；应用服务 / 领域服务实现中不写 `if` 校验逻辑 | 同一不变量多处判断，规则容器失去单一来源；不变量散落应用层无法统一收集 |
| 22 | 仓储两层结构（**阻断部分**）：应用层 / 规则容器注入领域层仓储抽象基类 `Abstract{Agg}Repository`（`domain/{agg}/repository/`；若项目声明了可选端口 `I{Agg}Repository` 则注入该端口），不注入基础设施实现 `{Agg}Repository`；实现分两层：`Abstract{Agg}Repository extends AbstractRepository<ID,{Agg}>` → `{Agg}Repository extends Abstract{Agg}Repository`（基础设施实现，不加 `Impl` 后缀）；纯接口端口 `I{Agg}Repository extends IRepository<ID,{Agg}>` 为可选项。**提醒部分（Advisory，不阻断）**：子类应只实现 `doInsert` / `doUpdate` / `doRemove`，由 `AbstractRepository` 统一触发 `triggerDataSyncHook`；不覆写 `save` / `insert` / `update` / `remove` | 阻断部分违反：依赖倒置失效；提醒部分违反：可能绕过父类钩子导致异构同步事件漏收集，仅记建议项、不阻断 |
| 23 | 依赖实现落位与内容边界：`IDependency` 实现按目标选层——跨应用边界（外部系统 / 第三方 API / 远程 API / 中间件能力）→ 基础设施层 `infrastructure/dependency/{agg}/`（`{目标}GatewayAdapter` / `{目标}ClientAdapter`，ACL）；同一应用内另一个聚合 → 应用层 `application/{agg}/dependency/`（`{目标}DependencyAdapter`，桥接对方应用服务）；实现只做简单封装转发，不含业务计算 / 领域规则 / 复杂编排；写库归仓储、ES 异构归投影，不走 `IDependency` | 基础设施层反向依赖应用层；实现变厚职责混淆；概念重叠、血缘失真 |
| 24 | 读另一个聚合数据选路与直注/端口判别：写侧业务决策 → `IDependency` 端口（方法返回领域值）；规则校验 → `IDomainService` 契约（`BUSINESS_RULE`）；查询展示 → 投影读源（跨表 JOIN 仅用独立根接口 `I{Agg}ViewProjection`）；本用例中对方聚合**要写且同事务** → 工作单元直注（本服务直注对方仓储 / Factory / Updater / 规则统一 `register` + `commit`），**不写只读** → 走端口（不直注对方仓储 / 应用服务） | 依赖关系不可追踪 / 解耦边界丢失；跨聚合事务误用 |
| 25 | 广播订阅落位、命名与显式注册：消息体 `{Agg}Payload` / 信封 `{Agg}BroadcastEnvelope` 落 `domain/{agg}/broadcast/`；订阅者 `{Agg}{动作}BroadcastSubscriber extends AbstractBroadcastSubscriber<T,P>`（一业务动作一订阅者）落 `infrastructure/broadcast/{agg}/`；经 `IEventRegistry.registerSubscriber` 在广播装配（`infrastructure/broadcast/{agg}/` 的 `@Configuration`）显式注册，不得塞进 `{Agg}EventSubscriberRegistry`；别名 `{动作}-on-{触发事件}` 全局唯一、常量类收口 | 框架不扫 `@Component`，只声明 Bean 则广播静默不发送；落位/注册归属错乱 |
| 26 | 多聚合根强一致用例编排：由本应用服务统一编排（直接注入各聚合的 Factory / Updater / Resolver / 仓储 / 规则容器，统一 `register` + `commit`）；不得改调另一个聚合的 `WriteService` 方法（其内部自带 save + commit 会切碎事务）；新增条目用 Factory 建好后 `register` 时 `Consumer` 传空 lambda（可补偿 / `requireExternal` 场景仍传业务方法），Resolver 由 Factory / Updater 内部调用、不直接进 `register` 四元组 | 事务被切碎、整体回滚失效；编排权分散；领域逻辑重复执行 |
| 27 | 事务编程式边界：事务由执行器经 `TransactionOperations` 开启（`CommandExecutor` / `OutboxCommandExecutor` / `UnitOfWork` 均为编程式），仓储与聚合上不得自行加 `@Transactional` 或自管事务；`SqlSessionTemplate` 自动加入当前事务 | 事务边界混乱；仓储自管事务破坏执行器一致性语义 |

> **约束 6 判定方法**：看**工厂调用构造时传入的 ID 实参**是否为 null（**不看构造签名**——签名有 ID 也可能被传 null）。
> - 工厂 `create` 传入**真实 ID**（构造内已 `setEntityId`，构造期 ID 非 null）→ **情形 ①**，可直接 `collectEvent(XxxEvent.buildEvent(this))`。
> - 工厂 `create` 传 `null` / ID 由 `IIdGenerator` 后置生成（如 `new Coupon(initData, null)`）→ **情形 ②**，必须用延迟事件 `() -> XxxEvent.buildEvent(this)`。
>
> ⚠️ **易错点**：构造签名含 ID 参数 **不等于** ID 已确定（v3 Coupon 即此例：签名 `Coupon(CouponInitData, Long)` 有 ID，工厂却传 `null`）。判定一律以**实参**为准。

> **约束 15 的两个易错点**：
> - 判据是「类型 + 所在层」双条件，**不得只看标记接口**：应用层 Input 与领域层参数对象可实现同一个 `IParamObject`，落点仍按层区分。
> - **存量降级**：本条只对新建类 / 本轮新增类判阻断；存量类位置不符 → 评审记建议项（Advisory）不阻断，项目长期保留现状时记入该项目判决名单 `accepted.md`。

> **约束 16 判定方法**：看类声明的实现接口 + 所在包（双条件），不看类名后缀 `Service`；再看构造器参数类型——写侧出现 `*Source` / `*Projector` / `*Reducer` / `*Client` 或基础设施 `{Agg}Repository` 实现类即违规（写侧仓储参数应为领域层 `Abstract{Agg}Repository` 或项目自选的 `I{Agg}Repository` 端口），读侧出现 `IEventManager` / Updater / 写仓储 / `*WriteService` 即违规。

> **约束 17 判定方法**：三要素交叉对齐——有契约无注册、有注册无实现、注册的 `Class<T>` 与 `IHandle<T>` 的 `T` 不一致，三者均判违规；再核事件包是否在本聚合 `domain/{agg}/event/`、实现包是否在本聚合 `application/{agg}/service/`，跨聚合即违规；别名查是否收口常量类且全局唯一。

> **约束 19 适用性**：仅当注册表出现 `registerFanoutRoot(...)` 时才逐条核对；未使用单根分发的项目不判阻断。扇出根是**按事件**声明的，同一个注册表内其它事件不受影响。

> **约束 18 判定方法**：读各模块 `pom.xml` 的 `<dependencies>`（含 parent 继承），**不看包名**；单模块工程跳过本条。白名单例外不算违规：`controller → domain`（Projection 类型在领域层）、`bootstrap → controller + infrastructure`（结构性必需）。

> **约束 23 / 24 判定方法**：先看依赖目标（跨应用边界 or 同一应用内另一聚合）定实现所在层；再看实现类是否含业务计算 / 规则判断 / 复杂编排；读聚合场景按用途对表（写侧决策 / 规则校验 / 查询展示），并看本用例是否要写对方聚合并同事务来区分「工作单元直注」与「走端口」。

> **约束 25 判定方法**：广播订阅者是否位于 `infrastructure/broadcast/{agg}/` 且按 `{Agg}{动作}BroadcastSubscriber` 命名；注册行是否在广播装配而非 `{Agg}EventSubscriberRegistry`；是否只声明 `@Bean` 未 `registerSubscriber`。

## 出入参与投影层类型边界规则（memory ID 29822425）

框架约定：聚合与出入参层、投影层的枚举与领域类型处理遵循四条规则，生成代码时**必须遵守**：

| # | 规则 | 适用边界 |
| --- | --- | --- |
| E1 | 出入参（含查询条件对象、应用层 Input）中的枚举值统一转为 `Integer` 类型（不用枚举类型本身作为字段类型） | 聚合与出入参层 |
| E2 | 枚举值的底层类型跟随聚合上的定义：聚合该字段是 `Integer`/数字则用数字，是 `String` 则用 `String` | 聚合与出入参层 |
| E3 | 投影（projection / 读模型）中的枚举类型，统一转换为对应基础类型（`int`/`Integer`/`String` 等），不再使用枚举类型 | 投影层 |
| E4 | 投影读模型字段（含嵌套子投影静态类、行投影、查询条件族、跨聚合子投影）禁用领域模型类型——领域值对象（`ValueObject`/`IValueObject` 子类）、子实体（`AbstractEntity` 子类）、聚合根一律不得作为字段类型，统一展开为扁平基础类型字段；枚举仍按 E3 降级 | 投影层（含条件族） |

> 注意区分：聚合**领域内部**的枚举值对象用 `IEnumValue<T, 自身>`，`T` 取 `Integer` 或 `String`（按 `bp/enum-value.md` 选型判据，同一项目统一一种默认）；**暴露给调用方的 Input / 查询条件 / 投影**字段按 E1~E4 用 `Integer` / `String` 基础类型。

> **E4 判定方法**：逐个检查投影类及其嵌套 `@Data` 静态类、行投影、查询条件 `record` 的**字段声明类型**——出现 `extends ValueObject` / `implements IValueObject` / `extends AbstractEntity` / `extends AggregateRoot` 的类型即违规。
> - **允许**：投影内自定义嵌套 `@Data` 静态类（如 `AddressProjection`）；`BigDecimal` / `String` / 基础类型 / 时间类型。
> - **不属字段类型（允许）**：`AbstractAggregateProjector<T,P>` 泛型入参、`AbstractProjectionSource.sync(T)` 入参——聚合只作转换原料，不进投影结构。
> - **存量降级**（仿约束 15）：只对新建类 / 本轮新增类判阻断；存量投影不符 → 评审记建议项（Advisory）不阻断，项目长期保留现状记入该项目判决名单 `accepted.md`。
> - **动机**：`IValueObject` 的 TypeHandler 是写侧 DB 持久化机制，读侧副本（ES/Redis）无对应还原；字段绑定领域类型使读写模型演进耦合、绕过投影器裁剪（详见 `bp/projection-design.md`）。

## 自检动作（S4 步骤 5）

1. 逐条核对上方全量硬约束（条数以本卡表为准）+ E 系列（E1~E4，条目以本卡表为准）；投影与条件族类另按 E4 判定方法交叉核对；应用服务与订阅相关类另按 16 / 17 / 20~27 的判定方法交叉核对（落点 + 注入白名单 + 三要素齐备 + 编排/事务边界）；
2. 编译验证：`mvn compile`（模块级）通过；
3. 输出「待补事项」：仓储 SQL、Controller、投影/MQ 装配、单测补齐；
4. 提示用户运行规则容器与聚合根单测骨架。

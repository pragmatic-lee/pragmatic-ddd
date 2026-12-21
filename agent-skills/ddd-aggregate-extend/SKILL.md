---
name: ddd-aggregate-extend
description: 在已存在的 Pragmatic DDD 聚合上做"扩展"：新增业务操作（充血方法 + 操作注册表常量 + 规则容器 addRule + 领域事件 + 应用层 Input/Updater）、为已有操作补充外部校验（领域服务契约 + 规则容器接入）、新增事件订阅、新增子实体/值对象、新增投影副本源。当用户说「给订单加个改地址操作」「补充风控校验」「加个发货事件订阅」「扩展一个 Redis 缓存源」时触发。严格不破坏既有聚合根等同性、不重复注册码、先 recordOperation 后 collectEvent。
---

# ddd-aggregate-extend（聚合扩展）

> 类型：S5（扩展类）
> 版本：v2.1 · 适用框架：3.1.0-SNAPSHOT
> 共享知识：`../kb/`（只读引用，见 `../kb/README.md` 路由表）

## 1. 定位

对**已存在**聚合增量修改，不重写整聚合。所有改动遵循既有模式，且**不破坏既有契约（等同性、已注册的 code、既有事件语义）**。

## 2. 输入

- **必须同时读两份契约 + 现有代码**（同一聚合目录 `docs/design/changes/active/{需求}/{agg}/`，已归档则看 `changes/archive/{需求}/{agg}/`；取每类 `*-V*.md` 中 V 最大的那份，**不硬编码文件名**）：① `semantics-V{M}.md`（本轮增量要求，差异就参看那里）、② `aggregate-design-V{M}.md` §8（改动清单与落地顺序）。
- **当前实际结构以代码为准**：按勘察清单读聚合根 / 枚举 / 注册表 / 规则容器 / DDL + Mapper / 事件类（现状不落文档）。
- **先读 ④ 判决名单** `docs/design/aggregates/{agg}/accepted.md`（不存在则跳过）：已定的事不重议，已登记为「已接受的现状」的不当缺陷修；写法见 `kb/bp/design-doc-accepted.md`。
- 目标聚合现有代码（必须 Read 现有 `domain/{agg}` 全量，先理解再改）。
- 扩展需求：新增操作 / 补校验 / 加订阅 / 加子实体或值对象 / 加投影源。
- **前置条件清单**：本次改动涉及执行器、总线、存储时，未确认项不生成。

## 3. 工作流程（按需求选分支）

### 3.1 新增业务操作

1. 操作注册表 `{Agg}OperationRegistry` 追加 `public static final EntityOperation {OP} = EntityOperation.of("{OP}", "...")`（**code 不与既有重复**，全大写下划线，声明在最终子类——硬约束 1/2）。
2. 规则注册表 `{Agg}RuleRegistry`（如需新消息码）追加 `MessageCode.of(...)`（消息码带聚合前缀 + 全大写下划线，localCode 唯一——硬约束 2）。
3. 规则容器 `{Agg}Rule` 推荐在覆写的 `public void init()` 中追加 `addRule(...)`（含激活条件；`init()` 建议保持 public、不另造私有 registerRules()——硬约束 20 提醒部分，仅记建议项不阻断；如需新旧对比可注入本聚合 `Abstract{Agg}Repository`（或项目自选的 `I{Agg}Repository` 端口）供 `supplyOldEntity`，不得注入其他聚合仓储/RPC——硬约束 3）。
4. 聚合根充血方法：纯赋值、无 `if+throw` 守卫（硬约束 4），先 `recordOperation({OP})` 后 `collectEvent(...)`（硬约束 5）；入参 ≥ 4 个或成组出现时新增参数对象 `{Agg}{Op}Data implements IParamObject`，**落 `domain/{agg}/param/`，不落 `model/`**（硬约束 15）。
5. 领域事件 `{Agg}{Op}Event extends BaseDomainEvent` **落 `domain/{agg}/event/`**（硬约束 15；过去式 + buildEvent + 延迟事件写法 + 事件值分级：携带判断所需少量值、不带整份快照、写入回源——硬约束 7）。
6. 应用层：独立 `{Op}Input` + `{Agg}{Op}Updater`（`apply` 只转换 + 调充血方法，不校验不持久化不发事件——硬约束 11）+ `{Agg}WriteService` 新增公开方法走 `execute`（模板已内置规则校验与抛异常，方法内不得再手动调 `satisfiesRule` / `throwBrokenRule*Exception()`——硬约束 12）；新增类落点与注入按硬约束 16/22（服务在根层、`service/` 只放契约实现、写侧不注入投影源 / ES·Redis 客户端、仓储注入领域抽象基类 `Abstract{Agg}Repository`（若项目声明了可选端口则注入该端口））。

> 每个新类的包落点一律查 `kb/bp/aggregate-structure.md` 落点判据表（硬约束 15）；存量类位置与该表不符时**不顺手迁移**，按项目判决名单写（§2 第 3 条）。

### 3.2 补充外部校验

- 领域层新增契约 `I{Agg}{Target}Service extends IDomainService` **落 `domain/{agg}/service/`**（硬约束 15，见 `domain-service.md`）。
- 规则容器 `addRule` 引用契约；应用层 `@Service` 实现 + 注入规则容器（`OrderRuleConfig`）。
- 注解 `@DomainService(category=BUSINESS_RULE, targetName=...)`。

### 3.3 新增事件订阅

- 领域契约 `I{事件}{意图}Handle extends IDomainService, IHandle<T>` + `@DomainService(category=EVENT_SUBSCRIBER, targetName=事件简单类名)`。
- 应用实现（外部联动经 `IDependency` / 物化经 `源.sync`）落 `application/{agg}/service/`；订阅者写另一个聚合统一经 `IDependency` 端口——同应用内聚合的桥接实现落 `application/{agg}/dependency/`，外部系统防腐适配器落 `infrastructure/dependency/{agg}/`（见 `dependency-declaration.md`）；注册表 `evtManager.registerSubscriber(别名, 事件.class, 实例)`（**必须显式**，框架不扫 `@Component`——见 `event-subscriber-pattern.md`）。
- **三要素齐备（硬约束 17）**：契约 + 实现 + 注册行缺一即静默失效；注册表只登记本聚合 `domain/{agg}/event/` 的事件与本聚合实现，`subscriber/` 只放 `{Agg}EventSubscriberRegistry`（实现不放这里）；别名 `{动作}-on-{触发事件}`、全局唯一并收口常量类。

### 3.4 新增子实体 / 值对象

- 子实体 `extends AbstractEntity<ID>` **落 `domain/{agg}/model/`**，挂 `TrackedList` 到聚合根；值对象实现 `IValueObject` **落 `domain/{agg}/model/valueobject/`**（`private final` + 不可变，禁用 `@Data`——见 `value-object.md`；硬约束 15）。
- 新增字段按 ② §2.5 字段分组与值对象抽取决策表落代码：结论为「值对象」的抽类，结论「不抽」的保持平铺，不自行加类；判据见 `value-object.md` §4。
- 建表：子实体独立子表 + 逻辑外键索引；值对象并入父表列（默认 JSON，按 A/B 判据决定是否展开——见 `aggregate-database-design.md`）。

### 3.5 新增投影副本源

- 按 `projection-design.md` 的新增副本扩展模式：新 `AbstractProjectionSource` 子类 + 新领域源端口 + 新投影 DTO/常量 + 写路径事件订阅；不改既有源。

## 4. 生成规则

- 先看后改：扩展前必 Read 现有同聚合全部相关文件。
- 不重写既有方法体；只追加。
- 新增 code/常量全局唯一；复用既有码视为错误。

## 5. 强制约束

- 硬约束 1/2/4/5/8/11/12/15/20~27 + E 系列全部适用（与 S4 同基准）。
- 不改聚合根既有字段类型（破坏等同性/已持久化数据）；确需改走迁移脚本。
- 注册表子类 public、常量最终子类；事件延迟 vs 即时按 ID 策略（硬约束 6）。

## 6. 检查清单

- [ ] 扩展前已 Read 现有聚合全量
- [ ] 新操作码全局唯一，未破坏既有注册
- [ ] 充血方法先 recordOperation 后 collectEvent
- [ ] 外部校验走领域服务契约，未把 Input 塞进契约
- [ ] 订阅已显式 registerSubscriber
- [ ] 投影源扩展未改既有源
- [ ] 新增类的包落点符合硬约束 15（参数对象在 `param/`、事件在 `event/`、值对象在 `model/valueobject/`，Input 仍在 `application/{agg}/input/`）
- [ ] `mvn compile` 通过 + S7 评审零阻断

## 7. 防幻觉

- 既有注册表/规则容器/事件名以现有 `domain/{agg}` 源码为准；不确定先 Read，禁止臆造既有码。

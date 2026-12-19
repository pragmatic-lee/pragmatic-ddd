---
name: ddd-projection-create
description: 按 Pragmatic DDD 投影读模型规范生成查询侧：聚合→存储的投影器（Projector）、存储源（Source，自身即副本）、查询条件族（sealed interface 三族）、裁剪器（Reducer）、源端口（I开头）、副本常量（REPLICA_ID）、读服务（ReadService 两跳查询）。当用户说「加个订单 ES 投影」「生成查询侧读模型」「接 Redis 缓存源」「写 OrderReadService」时触发。严格遵循投影用 @Data、枚举降级 int/String、源自身即副本、REPLICA_ID 唯一、选源编译期、事件只带标识、无独立 *Searcher 类等硬约束。
---

# ddd-projection-create（投影读模型创建，S6）

> 类型：S6（投影类）
> 版本：v2.1 · 适用框架：3.1.0-SNAPSHOT
> 共享知识：`../kb/`（只读引用，见 `../kb/README.md` 路由表）
> 核心依据：`kb/bp/projection-design.md`（极长，生成前必读）

## 1. 定位

生成"查询侧"读模型：把聚合状态物化到索引/缓存，并提供按条件查询（单/列表/分页）+ 业务子投影裁剪。与写侧解耦，由领域事件驱动物化。

## 2. 输入

- **必须有 ③ 读投影设计文档**：取该聚合目录下 `projection-read-V*.md` 中 V 编号最大的那份（`docs/design/changes/active/{需求}/{agg}/`，已归档则看 `changes/archive/{需求}/{agg}/`；**不要硬编码文件名**）。投影 DTO、条件族、源端口、读源结构、查询族全在它里。
- **无 ③ 时不得自行设计读模型**，先提示用户跑 `ddd-design-doc`（产 ③）。
- 已存在的聚合（S4 产物）及其领域事件。
- **前置条件清单**：ES / Redis 版本与安全开关未确认时，对应副本不生成。

从 ③ 读什么：

| 读 ③ 的哪节 | 用来定什么 |
| --- | --- |
| §1.1 查询清单 / §1.2 待澄清 | 本轮要落地的 Q；未澄清的暂不生成 |
| §2.1 查询映射 | 每条 Q 的读源、全量投影、裁剪目标、条件族、读服务方法 |
| §2.2 读服务与两跳 / §2.4 裁剪器 | 读服务方法清单、裁剪器清单 |
| §2.3 源端口与四个构件 | 源端口、副本标识与构件分工 |
| §3.1 投影 / §3.2 条件族 / §3.3 分页 | 投影类与行投影、条件 record、分页规则 |
| §4.1–§4.3 读源结构 | 索引 mapping、Redis 键、直读 SQL 与索引 |
| §5.1 入口总览 / §5.2–§5.3 写入链路 | 订阅接线、投影器、物化与清除 |
| §6.1 版本语义 / §6.2 对账 | `readVersion` 与对账处置 |

## 3. 工作流程（按 projection-design.md 四角色落地）

### 3.1 领域层契约（domain/{agg}/projection）

- `I{Agg}Projection`：聚合前缀窄化框架通用接口（语义同 `IOrderProjection`）。
- 索引级全量投影 DTO `{Agg}{Store}Projection`：`@Data`（投影允许 @Data，与聚合根禁用区分——硬约束 8 仅约束聚合根/事件）。
- 源端口 `I{Agg}{Store}Source extends I{Agg}Source`：声明支持的三族 + `getReducer`。
- 副本常量 `{Agg}{Store}Targets`：`REPLICA_ID` / `REPLICA_KEY`（每源唯一）。
- 查询条件族 `query/`：`{Agg}{One|List|Page}Query`（`sealed interface` + `record`，条件中枚举用 `Integer`）。

### 3.2 基础设施层（infrastructure/persistent/{agg}/projection）

- `projector/{Agg}{Store}Projector extends AbstractAggregateProjector`：字段取值/裁剪/派生的纯映射（投影器不做版本处理）。
- `searcher/{Agg}{Store}ConditionFactory`：`public final` 纯函数（无状态，无独立 `*Searcher` 类）。
- `reducer/{Agg}{Target}Reducer implements IReducer`：Java 内存字段裁剪/层级重排（金额同单位直取，不换算）。
- `replica/{Agg}{Store}Source extends AbstractProjectionSource implements I{Agg}{Store}Source`：materialize/purge + 查询族实现 + 持有裁剪器，**自身即副本**（`replicaId()` == 源 id）；物化版本由 `源.sync(aggregate)` 以 `aggregate.getOldVersion()` 写入（`findById` 拿到的是刚持久化后的聚合，其 `oldVersion` 即本次新版本，与 `event.getVersion()` 同源）。

### 3.3 配置（infrastructure/config/{agg}）

- `{Agg}ReconciliationConfig`：唯一装配，贡献仓储 + 注册对账（无登记中心，源 `@Component` 即 Bean）。

### 3.4 读服务（application/{agg}）

- `{Agg}ReadService`（不用 I 开头）：注入源端口，按族分派，查全量（源）→ 裁剪（reducer）两跳；目标即全量投影短路 cast；`getReducer` 返回 null 显式抛 `ProjectionReducerNotFoundException`（`ProjectionSearcherNotFoundException` 仅历史兼容、现设计下不会抛出）。
- 写读对账：`readVersion` 缺失返 `0`（STALE→rebuild），`-1` 返 UNTRACKED（不重建）。

### 3.5 写路径事件订阅

- 在 `application/{agg}/subscriber/` 注册物化订阅（形态 B）：数据同步事件只带标识 → `findById` 回源聚合 → `源.sync(aggregate)`（物化版本由 `源.sync` 以 `aggregate.getOldVersion()` 写入；不要用 save 前旧实例的 `oldVersion`——见 `event-subscriber-pattern.md`）。别名 `{动作}-on-{触发事件}`、收口常量类（如 `es-projection-on-order-data-sync`）。

### 3.6 自检 + 交付

- 逐条核对 `projection-design.md` 关键约束 + 硬约束 E3（枚举降级）/ E4（投影字段禁用领域值对象/实体/聚合根类型）。
- 提示：建表（副本表含 `REPLICA_ID` 唯一）见 S3；StoreClient/SDK 封装见 S3 能力供给。

## 4. 生成规则

- 四角色职责不越界：投影器只取值、源含副本、裁剪器只内存裁剪、读服务两跳。
- 命名严格：领域 I 开头、应用去 I、副本常量 REPLICA_ID、条件族 sealed。
- 金额原样承载，换算只在"聚合→全量投影"一次。

## 5. 强制约束

- 投影 DTO `@Data`；聚合根/事件禁用 `@Data`（同一项目两种约定）。
- 枚举降级：投影 `status` 用 `int`、`statusName` 用 `String` 双写（E3）；条件 `Integer`。
- 字段禁用领域类型（E4）：投影与条件字段（含嵌套子投影静态类、行投影）不使用领域值对象/子实体/聚合根类型，一律展开为扁平基础类型字段；聚合只作 Projector 入参与 `sync(T)` 原料。
- `REPLICA_ID` 每源唯一；源自身即副本（`replicaId()` == 源 id）。
- 源泛型 P 编译期钉死唯一产物类型；业务子投影由裁剪器内存产出。
- 无独立 `*Searcher` 类；分页在源内，totalCount/nextCursor 取裁剪前。
- 读路径不回源聚合根；事件只带标识。

## 6. 检查清单

- [ ] 四角色文件齐 + 职责不越界
- [ ] 投影 DTO @Data、聚合根/事件非 @Data
- [ ] 枚举降级 int/String 双写 + 无领域类型字段（E4）
- [ ] REPLICA_ID 唯一、源自身即副本
- [ ] 条件族 sealed + 枚举 Integer + 无领域类型字段（E4）
- [ ] 读服务两跳 + getReducer null 显式抛
- [ ] 写路径订阅已 registerSubscriber，物化版本由 `源.sync(aggregate)` 以 `aggregate.getOldVersion()` 写入（不用 save 前旧实例 oldVersion）
- [ ] 无独立 *Searcher 类
- [ ] `mvn compile` + S7 零阻断

## 7. 防幻觉

- 框架投影基类（AbstractAggregateProjector / AbstractProjectionSource / IReducer / IReadModelReplica / ProjectionSource / ReplicaKey / PageResult）的可编译方法签名以 `kb/bp/projection-api.md` 为准（零上下文场景禁止读源码时尤其以此卡为准）；生成前 Read `kb/api-contract.md`（投影段）+ `kb/bp/projection-api.md` + `kb/bp/projection-design.md`（四角色与约束）。KB 自足，不依赖外部示例工程。

# 聚合写设计文档模板（写模型）

> 落地路径：`docs/design/changes/active/{需求}/{agg}/aggregate-design-V{NN}.md`；需求交付后随目录移到 `changes/archive/{需求}/{agg}/`。
> 上游：同目录 `semantics-V{M}.md`（业务语义）→ 本模板（写侧）；读侧见 `design-doc-read-template`。
> 交付节奏：三件套固定产出——语义定稿后写本份，不再点单；一轮流程见 `design-doc-template` §5.1。
> 本模板产出**设计产物**，不是设计说明书：只写结论与产物，不写推导、取舍、代价比较。
> **落地即冻结**：代码落地后本文档不再修改，只允许文字勘误与 §10.6 实施备注。

## 1. 这份文档是什么

### 1.1 定位

三件套中的第二份，把 ① 本轮的业务语义翻译成可实施的技术形态。

| 文档 | 回答什么 | 份数 | 结束方式 |
| --- | --- | --- | --- |
| ① 业务语义 | 本轮它应该是什么 | 每轮一份 | 落地后冻结 |
| **② 写聚合设计（本模板）** | 本轮怎么写 | 每轮一份 | 落地后冻结 |
| ③ 读投影设计 | 本轮怎么查 | 每轮一份 | 落地后冻结 |

本份的输入是 **①（本轮意图）+ 代码勘察结果**，不是一份现状文档：现状按 `design-doc-template` §5.0 清单现读。

本轮语义无变化时（纯技术轮），头部写：`语义基线：semantics-V{M}.md（本轮无变化）`。

### 1.2 生命周期

| 项 | 约定 |
| --- | --- |
| 用途 | 本轮的实现依据 |
| 冻结时点 | 代码落地、§10.4 回填、§10.6 实施备注写完、§5.3 三条核对通过 |
| 冻结后事实来源 | 以**代码**为准；本文档不再更新 |
| 落地前必做 | 核实并回填 §10.4；按 `design-doc-template` §5.3 核三条 |
| 落地后状态 | 只读；设计要改开下一轮 `V{N+1}` |

### 1.3 与语义文档的推导关系

推导方向是**单向**的：语义文档 → 设计文档。设计文档可以新增技术形态，但不能改写业务事实。

发现上游缺东西时按 `design-doc-template` §3.1 的回流矩阵处理（唯一权威，本文档不重复定义）。本文档只负责**登记**：

| 登记处 | 装什么 |
| --- | --- |
| §10.1 设计增量 | 语义没写、但属技术形态的（B5 / B9） |
| §10.2 待回流 | 语义没写、但属业务口径的（B1–B4、B6–B8、B10），逐条标「已回 `semantics-V{M}.md` / 未回」 |
| §10.3 业务待确认 | 设计过程中冒出、归属未定的业务问题 |
| §10.6 实施备注 | 设计未细化处的实施事实（不记偏离） |

回流不在本文档里完成：先改 ① 并定稿，再回本文档对齐。

### 1.4 事实源边界与追溯

| 内容 | 唯一出处 |
| --- | --- |
| 职责、属性、动作、事件、规则文案、状态、依赖、查询场景 | 语义文档 |
| 操作码、消息码、类结构、表结构、Mapper、执行顺序、业务订阅 | 本文档 |
| 投影结构、投影器、物化与清除、副本订阅接线 | 投影读设计文档 |
| 设计增量 | 本文档 §10.1 |
| 待回流项（回 ①） | 本文档 §10.2 |
| 实施备注 | 本文档 §10.6 |

**元素级追溯**：逐行列出语义条目 → 技术落点，覆盖每个动作、规则、事件、状态维度、依赖，一行都不能省。

### 1.5 本次类型

| 类型 | 判定信号 | 额外要求 |
| --- | --- | --- |
| 新建聚合 | 无既有聚合类与表 | 从 §2 静态结构起完整展开 |
| 加聚合 | 本次新增一个聚合，不动既有 | 同上，另在 §10.1 记录与既有聚合的边界 |
| 改既有聚合 | 既有聚合新增动作 / 规则 / 字段 | 先改语义文档；本文档额外写清「替代上一版契约的哪些章节」，三层根因写入 `aggregate-evolution-design`，不进本文 |
| 纯技术改动 | 无语义变更（索引、日志、类型调整、性能优化） | 可跳过 ①，本节标「纯技术，无语义变更」并在 §10.1 写清无业务影响 |

## 2. 两种输入源

### 2.1 标准路径：从语义文档推导

前提：已有一份按 `design-doc-semantics` 产出的语义文档，且已人工确认。

| 语义章节 | 推导到 | 推导方式 |
| --- | --- | --- |
| 1 职责与边界 | §1.2、§2 类划分 | 一句话引用；边界决定依赖 |
| 2 结构与属性 | §2、§7 | 属性 → 字段 → 列；子实体 → 子表 |
| 3 业务动作 | §3.1、§6 | 动作 → 操作码 → 充血方法 → Input/Updater/用例 |
| 4 领域事件 | §5、§6.8 | 事件 → 类 → 载荷 → 订阅方 |
| 5 业务规则 | §4 | 规则 → 消息码 → 激活条件 → 判定方法 |
| 6 状态与流转 | §3.3、§3.4 | 维度 → 枚举；矩阵 → 允许矩阵 |
| 7 外部依赖 | §6.7、§6.2 | 依赖 → 契约 / 补偿 / 计算器 |

### 2.2 降级路径：无语义文档时

先补一份最小语义文档（至少覆盖职责、动作、事件、规则、状态、查询场景），再写设计文档。没有语义文档时，「动作」与「用户故事」会混在一起，规则会散落在 Controller 与 Service 里，设计文档无法收敛。

### 2.3 前置条件

动笔前核对 `design-doc-prerequisites` 的清单。未确认项对应的章节只写结构与占位，不写结论。

**启动条件**（两条都要满足，缺一不落笔）：

1. 上游语义已标「已确认」，且本文档头部已写「语义基线：`semantics-V{M}.md`」；
2. 无额外点单闸门：三件套固定产出，语义定稿后即写本份（不适用时薄写）。

## 3. 固定目录

11 节，子节与顺序固定。标注「条件」的子节在聚合不适用时**保留标题、不重编号**，正文写一行「本聚合不适用：{原因}」，确保跳章引用（如 §6.7）永远指向同一件事。

```
1. 开始
   1.1 文档定位与生命周期
   1.2 聚合职责
   1.3 与语义文档的推导关系
   1.4 事实源边界与追溯
   1.5 本次类型（条件）
2. 领域模型静态结构
   2.1 包布局
   2.2 类清单
   2.3 聚合根
   2.4 子实体（条件）
   2.5 值对象与枚举（字段分组与抽取决策表 + 示例）
3. 状态与操作设计
   3.1 操作清单
   3.2 操作注册表
   3.3 允许矩阵（条件）
   3.4 状态迁移图（条件）
   3.5 跨聚合一致性强度（条件）
4. 业务规则设计
   4.1 规则注册表
   4.2 外部校验契约（条件）
   4.3 规则容器
   4.4 覆盖对照
   4.5 旧快照判定的范围
5. 领域事件设计
   5.1 事件清单
   5.2 业务事件骨架
   5.3 数据同步事件
6. 应用层设计
   6.1 Input
   6.2 工厂
   6.3 Updater
   6.4 写服务
   6.5 规则装配
   6.6 执行顺序
   6.7 外部依赖与补偿（条件）
   6.8 事件订阅登记（条件）
7. 聚合持久化（关系表）设计
   7.1 落列形态决策（A / B）
   7.2 表
   7.3 DDL
   7.4 映射与 TypeHandler
   7.5 Mapper 要点
   7.6 持久化约束
8. 改动清单与落地顺序
9. 测试清单
   9.1 规则单测
   9.2 测试夹具
   9.3 聚合行为单测
   9.4 场景测试
   9.5 仓储集成测试
10. 与语义文档的对照、风险与回填
    10.1 设计增量
    10.2 待回流登记
    10.3 业务待确认
    10.4 框架签名
    10.5 设计风险
    10.6 实施回填
11. 附录
    11.1 参考资料
    11.2 与语义文档的对应
```

## 4. 逐节规约

### 4.1 §1 开始

**目的**：让读者在 30 秒内知道这份文档的效期、边界与追溯方式。

| 子节 | 固定内容 | 形式 |
| --- | --- | --- |
| 1.1 文档定位与生命周期 | 用途 / 冻结时点 / 冻结后事实来源 / 落地前必做 | 4 行表 |
| 1.2 聚合职责 | 一句话 | 段落 |
| 1.3 推导关系 | 四种情况的处理 | 4 行表 |
| 1.4 事实源边界与追溯 | 边界表 + 元素级追溯表 | 2 张表 |
| 1.5 本次类型 | 新建 / 加聚合 / 改聚合 / 纯技术 | 3–4 行表（新建可省） |

**硬规则**

- 生命周期表四项缺一不可，这是归档文档的存在前提。
- 追溯表必须覆盖**每一个**动作、规则、事件、依赖、状态维度。
- 职责只写一句，不展开——展开就与语义文档重复。

**反例**：只写「上游文档：xxx」，不写效期与归档去向。

### 4.2 §2 领域模型静态结构

| 子节 | 固定内容 | 代码形式 |
| --- | --- | --- |
| 2.1 包布局 | 四层目录树 | 代码块 |
| 2.2 类清单 | 类 / 层 / 职责 / 来源 | 表 |
| 2.3 聚合根 | 完整类 | 完整代码 |
| 2.4 子实体 | 完整类 | 完整代码（无子实体时保留标题写「无」） |
| 2.5 值对象与枚举 | 字段分组与抽取决策表（覆盖聚合根 / 子实体全部多字段组）；1 个值对象示例 + 成分表；1 个枚举示例 + 取值表；参数对象说明 | 表 + 示例 |

**硬规则**

- 聚合根禁用 `@Data` / `@EqualsAndHashCode` / `@Builder`，用 `@Getter` + `@Setter(PROTECTED)` + `@NoArgsConstructor(PROTECTED)`。
- 业务方法纯赋值，不写 `if + throw` 守卫、不做数据组装。
- 业务方法内先 `recordOperation` 后 `collectEvent`。
- ID 在构造期已确定则用即时事件，未确定才用延迟事件 `() -> XxxEvent.buildEvent(this)`，并在 §5.1 说明判定依据。
- 值对象继承 `ValueObject` 并覆写 `equalityComponents()`；枚举实现 `IEnumValue<整数, 自身>` 并给 `of()` 反查。
- **字段分组与值对象抽取决策表必填**：覆盖聚合根与子实体上的全部多字段组（以 ① §2.4 业务概念分组为输入，并补齐其余字段组），固定列：`字段组 | 所属（聚合根 / 子实体） | 抽取结论（值对象 / 枚举 / 子实体 / 不抽） | 理由 | 对应类 | §7.1 存储形态`。每个字段组必须有结论与理由，不允许只列已抽出的值对象或留空；无多字段组时保留标题写「本聚合无多字段组」。
- 抽取判据见 [值对象最佳实践 §4](./value-object.md#4-何时抽成值对象)。结论须与 ① §2.4 业务概念分组一致：① 登记为业务概念的字段组在 ② 不得直接平铺为「不抽」，确需调整先回 ① 修订并定稿（② §10.2 记「已回 ①」）。
- 抽取值对象须在 §2.1 包布局、§2.2 类清单、§7.1 落列形态中同步闭环登记；结论为「不抽」的须写明理由（如单值标识符、有限常量枚举、无业务概念内聚）。
- 类清单必须与包布局一致，数量对得上。
- 包布局必须与 [聚合目录落地骨架](./aggregate-structure.md) §3.1 落点判据表一致：参数对象列在 `domain/{agg}/param/`，**不得列进 `model/`**；事件列在 `event/`；值对象列在 `model/valueobject/`；Input 列在 `application/{agg}/input/`。

**反例**：聚合根字段写 Javadoc 复述字段名；业务方法里 `if (!x) throw`。

### 4.3 §3 状态与操作设计

| 子节 | 固定内容 | 形式 |
| --- | --- | --- |
| 3.1 操作清单 | 操作码 / 业务动作 / 产生事件 | 3 列表 |
| 3.2 操作注册表 | `{Agg}OperationRegistry` 完整类 | 完整代码 |
| 3.3 允许矩阵 | 动作 × 状态，只标「允许 / ✗」 | 表 |
| 3.4 状态迁移图 | **每个状态维度一张** `stateDiagram-v2` | 图 |
| 3.5 跨聚合一致性强度 | 动作 / 一致性要求 / 保障方式 | 3 列表（无跨聚合影响时可省） |

**硬规则**

- 3.1 不写状态变化与业务含义（在语义文档），只补操作码与事件归属。
- 3.3 不写条件，条件统一去 §4.4 看；终态用 ✗。
- 多状态维度必须每个维度一张图，不得合并成一张。
- 迁移图中节点用中文状态名，边标签用操作码；预留态单独标注。
- 3.5 只写结论：强一致 / 最终一致；最终一致的必须点明靠事件还是靠对账收敛。

**反例**：3.3 里写「允许（需支付状态=待支付）」，与 §4.4 重复。

### 4.4 §4 业务规则设计

| 子节 | 固定内容 | 形式 |
| --- | --- | --- |
| 4.1 规则注册表 | `{Agg}RuleRegistry` 完整类 | 完整代码 |
| 4.2 外部校验契约 | `I{Agg}{目标}Service` | 完整代码（无则写「无外部校验」） |
| 4.3 规则容器 | 组 A / B / C 各 1 条示例 + 关键判定方法 | 部分代码 |
| 4.4 覆盖对照 | 编号 / 规则 / 消息码 / 组 / 激活条件 / 读取字段 | 6 列表 |
| 4.5 旧快照判定的范围 | 规则 / 被哪个操作改写 / 不读 old 的后果 | 3 列表 |

**硬规则**

- 规则分组固定三类：组 A 全局不变量（总是校验）、组 B 准入（`hasOperation(PLACE)`）、组 C 状态前置（`hasOperation(动作)`）。
- 组 C **全部读 `old`**；容器覆写 `requireOldEntity()` 返回 `true`，`supplyOldEntity` 走仓储 `findById`。
- 规则容器无状态，只注入契约与仓储；不注入 RPC / 事件管理器。
- 4.4 的「读取字段」列必须写明是 `old.x` 还是当前态。
- 消息码与常量名完全一致，全大写下划线。

**反例**：把 15 条 `addRule` 全量贴出来（应与 §4.4 表二选一）。

### 4.5 §5 领域事件设计

| 子节 | 固定内容 | 形式 |
| --- | --- | --- |
| 5.1 事件清单 | 事件 / 载荷 / 构造（即时/延迟）/ 归属操作 / 影响副本 | 5 列表 |
| 5.2 业务事件骨架 | 1 个完整示例 + 一句「其余同构」 | 部分代码 |
| 5.3 数据同步事件 | `{Agg}DataSyncEvent` 完整类 | 完整代码 |

**硬规则**

- 事件带聚合标识与订阅方判断所需的少量状态 / 属性值（判断直接用、不必回源），不带整份业务快照；写入用数据由订阅方回源取。
- 每个事件必须有归属操作；无归属的只能是数据同步事件。
- 载荷写字段名，不写「订单信息」这类笼统词。
- 「影响副本」列写 `es` / `redis-cache` / 无；该列让读者一眼看出哪个事件驱动哪份投影，具体接线见读设计文档。
- 数据同步事件必继承 `BaseDataSyncEvent`，工厂为 `upsert` / `purge`，`PURGE` 只由 `triggerDataSyncHook` 删除分支产生。
- 5.1 必须给出「即时 / 延迟」的判定依据。

**反例**：事件类里塞 10 个业务字段；`buildEvent` 里拼零散参数。

### 4.6 §6 应用层设计

| 子节 | 固定内容 | 形式 |
| --- | --- | --- |
| 6.1 Input | 字段表 + 1 个完整示例 | 表 + 代码 |
| 6.2 工厂 | `{Agg}Factory` 完整类 + ID 生成约定 | 完整代码 + 表 |
| 6.3 Updater | Updater 表（有派生属性时加 1 个示例） | 表 |
| 6.4 写服务 | 1–2 个完整方法 + 用例差异表 + **执行器选型表** | 部分代码 + 2 张表 |
| 6.5 规则装配 | `{Agg}RuleConfig` 完整类 | 完整代码 |
| 6.6 执行顺序 | 5 步表 + 一个用例的时序文本 | 表 + 代码块 |
| 6.7 外部依赖与补偿 | 环节表 + 动作骨架 | 表 + 部分代码 |
| 6.8 事件订阅登记 | 订阅表 + `{Agg}EventSubscriberRegistry` | 表 + 完整代码 |

**硬规则**

- Input 一律 `@Data`；枚举字段用 `Integer`；不引用领域值对象。**Input 固定落 `application/{agg}/input/`**——是否实现 `IParamObject` 不改变其包落点，不得把它当成领域层参数对象搬进 `domain/{agg}/param/`。
- 工厂「先算后赋」：先取 ID、先算派生值，再构造聚合。
- Updater 只做转换 + 调充血方法，不校验、不持久化、不发事件；需要派生值的 Updater 构造注入计算器。
- **执行器选型必须有表**：哪个用例用 `CommandExecutor` / `OutboxCommandExecutor` / `CompensableCommandExecutor`，执行器与工作单元工厂成对匹配。
- 一个工作单元只允许记一个操作；需要两个操作的场景必须拆用例。
- 订阅登记只登记**业务订阅**；投影侧订阅由读设计文档承载。

**反例**：写服务里手写事务与事件发布；补偿动作的回写与主操作同工作单元。

### 4.7 §7 聚合持久化设计

| 子节 | 固定内容 | 形式 |
| --- | --- | --- |
| 7.1 落列形态决策 | 值对象 / 所在表 / 形态（A / B）/ 命中判据 / B 的 search 列 | 表 |
| 7.2 表 | 表 / 内容 / 主键 / 逻辑外键 | 表 |
| 7.3 DDL | 完整建表语句（含生成列） | SQL |
| 7.4 映射与 TypeHandler | 字段 → 列 → 通道 + 装配代码 | 表 + 代码 |
| 7.5 Mapper 要点 | 4 个片段：resultMap / CAS / 差量 / 删除 + 差量顺序 | XML + Java |
| 7.6 持久化约束 | 无外键 / 版本 / 差量语义 / 软删 | 4 条列表 |

**硬规则**

- 表边界 = 聚合边界；一个聚合根主表 + 子实体子表。
- **§7.1 必须逐值对象给形态结论**：默认 B；命中 `aggregate-database-design` §3.4 准入的选 A，且 A 型条目需用户确认后才能定稿；值对象清单须与 §2.5 抽取决策表中结论为「值对象」的条目一致。
- **`search_*` 只能是生成列**：不进领域模型、不进 INSERT/UPDATE、不用 `SELECT *`；每个 search 列配一个索引，每表 ≤ 5。
- **A 型值对象全列同写**：同一值对象的所有列在同一条 INSERT/UPDATE 内写全，不存在部分列更新。
- 主表必有 `version` 乐观锁列、四审计列、软删列；子表不设 `version`。
- 无物理外键；逻辑外键建普通索引且不映射进子实体。
- `doUpdate` 必须判 `affected == 0` 抛乐观锁异常。
- **子表差量固定先 DELETE 后 INSERT**（合并与改数量会产生同 id 的先删后插）。
- resultMap 必须映射 `entityDelete` 到软删列。
- 7.5 只写最容易错的四处，不贴完整 XML。

**反例**：子表整表 `DELETE + 全量 INSERT`；UPDATE 不带 `version` 条件。

### 4.8 §8 改动清单

| 列 | 内容 |
| --- | --- |
| 步 | 序号，按依赖排序 |
| 改动 | 一句话 |
| 依赖 | 前序步骤号 |
| 产出 | 类 / 文件 |
| 可编译 | 是 / 否 |
| 配单测 | 是 / 否 |

**硬规则**

- 每一步结束都必须可编译。
- 必须标出哪些步可并行。
- 读侧只占一行，写明「见读设计文档」。

### 4.9 §9 测试清单

| 子节 | 固定内容 | 形式 |
| --- | --- | --- |
| 9.1 规则单测 | 场景 / 触发操作 / 期望消息码 | 表，一条规则一行 |
| 9.2 测试夹具 | 如何造 `old` 快照 | 代码 |
| 9.3 聚合行为单测 | 关键行为断言 | 列表 |
| 9.4 场景测试 | 场景 / 步骤 / 断言 | 表 |
| 9.5 仓储集成测试 | 增删改、乐观锁、差量、软删 | 列表 |

**硬规则**

- 规则单测必须按消息码断言，不能只断言「抛异常」。
- 必须有一条「新建时组 C 不参与校验」的回归，防止 `old == null` 误拦。
- 必须说明 `old` 快照怎么来（mock 仓储 `findById`）。
- 场景测试至少三条：主流程、反向流程、含外部依赖的流程。

### 4.10 §10 对照、风险与回填

| 子节 | 固定内容 | 硬规则 |
| --- | --- | --- |
| 10.1 设计增量 | 增量 / 语义依据 / 说明 | 语义里没有的都必须列 |
| 10.2 待回流登记 | 缺口 / 回流去向（回 ① 哪条 R·Q·动作·载荷）/ 已补的语义稿次 / 状态 | 每条给出「已回 `semantics-V{M}.md` / 未回」，不得停在「已修正」这种自说自话 |
| 10.3 业务待确认 | 事项 / 方案 A / 方案 B / 建议 | 不擅自决定，留给人拍板 |
| 10.4 框架签名 | 符号 / 用途 / 待确认 / **实施回填** | 未登记于 api-contract 的都在这里 |
| 10.5 设计风险 | 风险 / 触发条件 / 应对 | 已闭环的标注闭环位置 |
| 10.6 实施备注 | 设计未细化处 / 实施补充 / 回填日期 | 只记事实；发现设计要变 → 落地前改设计，落地后开下一轮 |

**硬规则**

- 10.1 与 10.2 是落地后最常被查的两张表，不能省。
- 10.4 不留悬案：实施时核实后必须回填，不允许落地时仍是空格。
- 10.5 里已解决的问题写「已闭环 + 位置」，不留在「应对」栏。
- 10.6 **不记「设计一套、实施一套」**；若真出现了，说明该改设计或改代码，不是登记。

### 4.11 §11 附录

| 子节 | 内容 |
| --- | --- |
| 11.1 参考资料 | 读过的 kb 卡清单 + 本文引用的 best-practices 链接 |
| 11.2 与语义文档的对应 | 语义章节 → 本文档位置 |

## 5. 代码形式规约

### 5.1 每类对象给多少代码

固定比例，所有聚合一致：

| 对象 | 代码量 | 其余怎么表达 |
| --- | --- | --- |
| 聚合根 | 完整类 | — |
| 子实体 | 完整类 | — |
| 值对象 | **1 个完整示例** | 成分 / 存储形态表 |
| 枚举 | **1 个完整示例** | 取值表 |
| 事件 | **1 个完整示例** | 载荷 / 构造 / 归属表 |
| Input | **1 个完整示例** | 字段表 |
| 参数对象 | 字段说明 | 表 |
| 操作注册表 | 完整类（本身短） | — |
| 规则注册表 | 完整类（本身短） | — |
| 规则容器 | **组 A/B/C 各 1 条示例 + 判定方法** | 覆盖对照表 |
| Updater | 表 | 有派生属性时 +1 示例 |
| 写服务 | **1–2 个方法** | 用例差异表 |
| 规则装配 | 完整类（本身短） | — |
| 订阅登记 | 完整类（本身短） | 订阅表 |
| DDL | 完整 | — |
| Mapper | **4 个片段** | — |

**判定法**：写每一行代码前问一句「不写，实施者会不会写错？」会写错才写，只是懒得打就不写。

### 5.2 骨架写法约定

| 对象 | 固定写法 |
| --- | --- |
| 聚合根 | `@Getter` + `@Setter(AccessLevel.PROTECTED)` + `@NoArgsConstructor(access = AccessLevel.PROTECTED)` |
| 值对象 | 同上 + `extends ValueObject` + `equalityComponents()` |
| 枚举 | `implements IEnumValue<T, 自身>`（`T` 按 [枚举选型判据](./enum-value.md) §3.1 取 `Integer` 或 `String`）+ `getValue()` / `getName()` / `of(T)` |
| 注册表 | `public class` + `private` 构造 + `public static final INSTANCE` |
| 事件 | `@Getter` + `@Setter(PROTECTED)` + `@NoArgsConstructor(PROTECTED)` + `buildEvent` |
| 充血方法 | 字段赋值 → `markModified`/`markCreated` → `recordOperation` → `collectEvent` |
| 工厂 | 取 ID → 算派生值 → 组装 `{Agg}InitData` → `new {Agg}(data, id)` |
| Updater | `apply` 只做转换 + 调充血方法 |

### 5.3 语义标记

聚合根的公有业务方法、规则容器的关键方法、事件类，在 Javadoc 末尾加一行语义标记：

```java
/**
 * 记录支付结果：只推进支付状态，不改物流与订单状态。
 * <p>语义 3.1 支付；语义 5 R11。
 */
```

落地后这是唯一能回答「为什么这么写」的线索。

### 5.4 占位符与编号

| 占位符 | 含义 | 示例 |
| --- | --- | --- |
| `{module}` | 模块包前缀 | `com.acme.order` |
| `{agg}` | 聚合包名，小写 | `order` |
| `{Agg}` | 聚合类名，大驼峰 | `Order` |
| `{Action}` | 动作名，大驼峰 | `Pay` |
| `{AGG}` | 消息码前缀，全大写 | `ORDER` |

| 编号 | 规则 |
| --- | --- |
| 规则 | `R1`…`Rn`，与语义文档一致，不重排 |
| 操作码 | 全大写下划线，不带聚合前缀 |
| 消息码 | `{AGG}_{语义}`，与常量字段名完全一致 |
| 订阅别名 | kebab-case `{动作}-on-{事件}` |

## 6. 聚合特征矩阵

| 特征 | 判定信号 | 影响的子节 | 无此特征时的写法 |
| --- | --- | --- | --- |
| 有子实体 | 聚合内有 `AbstractEntity` 子类 | 2.4、7.2 子表、7.5 差量 | 2.4 写「本聚合无子实体」 |
| 有多字段组 | 聚合根 / 子实体存在多字段组 | 2.5 抽取决策表、7.1、7.4 | 2.5 写「本聚合无多字段组」 |
| 有状态机 | 存在状态枚举字段 | 3.3、3.4 | 3.3 写「本聚合无状态门禁」 |
| 多状态维度 | ≥2 个状态字段 | 3.4 每维度一张图 | 只画一张 |
| 有跨聚合影响 | 动作会触发跨聚合可见状态 | 3.5 | 3.5 写「本聚合动作不跨聚合」 |
| 有外部写依赖 | 聚合内有 `requireExternal` | 6.7 | 6.7 写「本聚合无外部写依赖」 |
| 有事件订阅 | 语义 4.2 消费方非空 | 6.8 | 6.8 写「本聚合事件无消费方」 |
| 有派生属性 | 字段由计算得出 | 6.2 计算器、6.3 示例 | 工厂直接赋值 |
| 有金额 | 存在 `Money` 或金额字段 | 7.1 形态决策、7.4 通道 | 7.1 标 B 且无 search 列 |
| 有外部校验 | 规则需查外部数据 | 4.2 | 4.2 写「本聚合无外部校验」 |
| 有补偿动作 | 6.7 存在 | 6.4 执行器选型 | 只列 `CommandExecutor` |
| 改既有聚合 | 1.5 判定为改聚合 | 1.5、8、10 | 新建时可省 1.5 |

结构固定、数量自由：节数与子节数不变，状态维度数、子实体数、依赖数按聚合实际情况增减；不适用的子节留标题写原因，不删节、不重编号。

## 7. 质量自检

写完逐条核对，任一不通过不得进入实施。

1. §1.1 生命周期四项齐全，归档去向明确。
2. 元素级追溯表覆盖每个动作、规则、事件、状态维度、依赖。
3. 类清单与包布局数量一致。
4. 聚合根无 `@Data` / `@Builder`，无 `if + throw`。
5. 每个业务方法 `recordOperation` 先于 `collectEvent`。
6. 每个操作码都能在 §3.1 找到业务动作，且要么有事件、要么明确「无」。
7. 每条规则有消息码、激活条件、读取字段。
8. 组 C 全部读 `old`，且 §4.5 逐条列出被哪个操作改写。
9. 每个事件有载荷字段、归属操作与影响副本，载荷不含业务快照。
10. §6.4 执行器选型表覆盖全部用例，执行器与工作单元成对。
11. 一个工作单元内不出现两个操作。
12. DDL 含 `version`、四审计列、软删列，无物理外键。
13. 子表差量先 DELETE 后 INSERT；`doUpdate` 判 `affected == 0`。
14. resultMap 映射软删列，子集合懒加载字段名已核实。
15. §9 覆盖每条规则 + 组 C 不激活回归 + 夹具写法。
16. §10 六小节齐全，无空格待补，无臆造符号。
17. 全文不出现「待补」「TODO」，未定项一律进 §10.3 / §10.4。
18. 前置条件清单中与本次相关的项已确认，否则对应章节只有结构与占位。
19. §7.1 形态决策表逐值对象有结论；A 型已获用户确认；B 型的 search 列已登记（path → 列 → 索引）。
20. 无手写 `search_*` 列；生成列未出现在 INSERT/UPDATE；A 型值对象全列同写。
21. §2.5 值对象抽取决策表覆盖聚合根 / 子实体全部多字段组，每个字段组有结论与理由，与 ① §2.4 业务概念分组一致；抽取值对象已在 §2.1 包布局、§2.2 类清单、§7.1 落列形态登记闭环。

## 8. 落地与冻结流程

1. 实施完成，代码合入。
2. 逐项核实 §10.4，把结论填进「实施回填」列。
3. 按 `design-doc-template` §5.3 核三条：改动清单逐行有实现 / 操作码与规则逐列一致 / 查询族有实现。不一致先对齐，**不带着不一致宣布落地**。
4. 只补 §10.6 实施备注（设计未细化处），不改任何设计结论。
5. 三份文档头部状态改 `已落地（YYYY-MM-DD，commit）`，本轮冻结。
6. 设计要改 → 开下一轮 `V{N+1}`；需求交付后整目录归档。

## 附录 A 空骨架

```markdown
# {Agg}聚合设计文档（写模型）

> 上游语义：`semantics-V{M}.md`（定稿 YYYY-MM-DD）
> 代码基线：{commit}（核对 YYYY-MM-DD）
> 状态：草稿 / 待对齐 / 已确认 / 已落地 ｜ 框架版本：{版本}
> 知识来源：agent-skills/kb/

## 1. 开始
### 1.1 文档定位与生命周期
| 项 | 内容 |
| --- | --- |
| 用途 | |
| 生命周期 | 一次性文档，代码落地后冻结 |
| 冻结后的事实来源 | 代码 |
| 落地前必做 | §10.4 回填；§10.6 实施备注；`design-doc-template` §5.3 三条核对 |

### 1.2 聚合职责
### 1.3 与语义文档的推导关系
### 1.4 事实源边界与追溯
### 1.5 本次类型

## 2. 领域模型静态结构
### 2.1 包布局
### 2.2 类清单
| 类 | 层 | 职责 | 来源 |

### 2.3 聚合根
### 2.4 子实体
### 2.5 值对象与枚举

#### 字段分组与值对象抽取决策表

| 字段组 | 所属 | 抽取结论 | 理由 | 对应类 | §7.1 存储形态 |
| --- | --- | --- | --- | --- | --- |
|  | 聚合根 / 子实体 | 值对象 / 枚举 / 子实体 / 不抽 |  |  |  |

## 3. 状态与操作设计
### 3.1 操作清单
| 操作码 | 业务动作 | 产生事件 |

### 3.2 操作注册表
### 3.3 允许矩阵
### 3.4 状态迁移图
### 3.5 跨聚合一致性强度
| 动作 | 一致性要求 | 保障方式 |

## 4. 业务规则设计
### 4.1 规则注册表
### 4.2 外部校验契约
### 4.3 规则容器
### 4.4 覆盖对照
| # | 规则 | 消息码 | 组 | 激活条件 | 读取字段 |

### 4.5 旧快照判定的范围

## 5. 领域事件设计
### 5.1 事件清单
| 事件 | 载荷 | 构造 | 归属操作 | 影响副本 |

### 5.2 业务事件骨架
### 5.3 数据同步事件

## 6. 应用层设计
### 6.1 Input
### 6.2 工厂
### 6.3 Updater
### 6.4 写服务
### 6.5 规则装配
### 6.6 执行顺序
### 6.7 外部依赖与补偿
### 6.8 事件订阅登记

## 7. 聚合持久化（关系表）设计
### 7.1 落列形态决策（A / B）
| 值对象 | 所在表 | 形态 | 命中判据 | search 列（B） | 状态 |

### 7.2 表
### 7.3 DDL
### 7.4 映射与 TypeHandler
### 7.5 Mapper 要点
### 7.6 持久化约束

## 8. 改动清单与落地顺序
| 步 | 改动 | 依赖 | 产出 | 可编译 | 配单测 |

## 9. 测试清单
### 9.1 规则单测
| # | 场景 | 触发操作 | 期望消息码 |

### 9.2 测试夹具
### 9.3 聚合行为单测
### 9.4 场景测试
### 9.5 仓储集成测试

## 10. 与语义文档的对照、风险与回填
### 10.1 设计增量
### 10.2 待回流登记
### 10.3 业务待确认
### 10.4 框架签名
### 10.5 设计风险
### 10.6 实施备注

## 11. 附录
### 11.1 参考资料
### 11.2 与语义文档的对应
```

## 附录 B 代码模板库

**聚合根字段与业务方法**

```java
@Getter
@Setter(AccessLevel.PROTECTED)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class {Agg} extends AggregateRoot<Long> {

    /** {业务口径}。 */
    private {Type} {field};

    /**
     * {创建语义：初始状态 + 副作用}。
     * <p>语义 {x.y} {动作名}；语义 5 R{n}。
     */
    public {Agg}({Agg}InitData data, Long {agg}Id) {
        this.setEntityId({agg}Id);
        // 字段赋值
        this.recordOperation({Agg}OperationRegistry.{OP});
        this.markCreated();
        this.markNew();
        this.collectEvent({Agg}{Action}Event.buildEvent(this));
    }

    /**
     * {意图：改哪些状态、不改哪些状态}。
     * <p>语义 {x.y} {动作名}；语义 5 R{n}。
     */
    public void {action}({Params}) {
        // 字段赋值
        this.markModified();
        this.recordOperation({Agg}OperationRegistry.{OP});
        this.collectEvent({Agg}{Action}Event.buildEvent(this));
    }

    @Override
    protected BrokenRuleRegistry brokenRuleRegistry() {
        return {Agg}RuleRegistry.INSTANCE;
    }

    @Override
    protected OperationRegistry operationRegistry() {
        return {Agg}OperationRegistry.INSTANCE;
    }
}
```

**操作注册表**

```java
public class {Agg}OperationRegistry extends OperationRegistry {

    public static final EntityOperation {OP} = EntityOperation.of("{OP}", "{描述}");

    private {Agg}OperationRegistry() {
    }

    public static final {Agg}OperationRegistry INSTANCE = new {Agg}OperationRegistry();
}
```

**规则注册表**

```java
public class {Agg}RuleRegistry extends BrokenRuleRegistry {

    public static final MessageCode {AGG}_{RULE} =
            MessageCode.of("{AGG}_{RULE}", "{规则描述}");

    private {Agg}RuleRegistry() {
    }

    public static final {Agg}RuleRegistry INSTANCE = new {Agg}RuleRegistry();
}
```

**规则容器**

```java
public class {Agg}Rule extends EntityRule<{Agg}> {

    public {Agg}Rule({Deps}) {
        super();
        this.init();                       // 首次注册（框架 reset() 时也会调 init() 重建）
    }

    @Override
    protected boolean requireOldEntity() {
        return true;
    }

    @Override
    protected {Agg} supplyOldEntity({Agg} currentModel) {
        if (currentModel.getEntityId() == null) {
            return null;
        }
        return this.{agg}Repository.findById(currentModel.getEntityId());
    }

    @Override
    public void init() {                   // 框架钩子，必须 public
        // 组 A：总是校验
        this.addRule(EntityRule.of(model -> RuleCheckResult.of(this.{aRule}(model))),
                {Agg}RuleRegistry.{AGG}_{RULE_A});
        // 组 B：hasOperation(PLACE)
        this.addRule(EntityRule.of(model -> ...),
                {Agg}RuleRegistry.{AGG}_{RULE_B},
                IActiveRuleCondition.of(model -> model.hasOperation({Agg}OperationRegistry.PLACE)
                        ? ActiveStatus.ACTIVE : ActiveStatus.INACTIVE));
        // 组 C：hasOperation(动作) + 读 old
        this.addRule((model, old) -> RuleCheckResult.of(this.{cRule}(old)),
                {Agg}RuleRegistry.{AGG}_{RULE_C},
                IActiveRuleCondition.of(model -> model.hasOperation({Agg}OperationRegistry.{OP})
                        ? ActiveStatus.ACTIVE : ActiveStatus.INACTIVE));
    }
}
```

**事件**

```java
@Getter
@Setter(AccessLevel.PROTECTED)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class {Agg}{Action}Event extends BaseDomainEvent {

    private {Type} {routeField};

    public {Agg}{Action}Event(String entityId) {
        super(entityId);
    }

    public static {Agg}{Action}Event buildEvent({Agg} {agg}) {
        {Agg}{Action}Event event = new {Agg}{Action}Event({agg}.getEntityId().toString());
        event.set{RouteField}({agg}.get{RouteField}());
        return event;
    }
}
```

**数据同步事件**

```java
public class {Agg}DataSyncEvent extends BaseDataSyncEvent {

    public {Agg}DataSyncEvent(String entityId, DataSyncAction dataSyncAction) {
        super(entityId, dataSyncAction);
    }

    protected {Agg}DataSyncEvent() {
        super();
    }

    public static {Agg}DataSyncEvent upsert({Agg} {agg}) {
        return new {Agg}DataSyncEvent({agg}.getEntityId().toString(), DataSyncAction.UPSERT);
    }

    public static {Agg}DataSyncEvent purge({Agg} {agg}) {
        return new {Agg}DataSyncEvent({agg}.getEntityId().toString(), DataSyncAction.PURGE);
    }
}
```

**仓储更新（含差量顺序与乐观锁）**

```java
@Override
protected void doUpdate({Agg} aggregate) {
    // 1. 子表差量：先删后插
    // 2. 主表 CAS 更新
    int affected = sqlSessionTemplate.update("{Agg}Mapper.update", aggregate);
    if (affected == 0) {
        throw new OptimisticLockingFailureException(
                "{Agg}并发更新冲突: " + aggregate.getEntityId());
    }
}
```

## 附录 C 框架机制参考

本文档只引用、不重复框架机制：

- [聚合识别](/best-practices/aggregate-identification)：事件风暴四步
- [聚合设计原则](/best-practices/aggregate-design) / [实体设计](/best-practices/entity-design) / [值对象](/best-practices/value-object)
- [业务规则（OrderRule 范式）](/best-practices/order-rule-pattern)：规则容器、激活条件与旧快照
- [应用层落地模式](/best-practices/application-collaboration)：`execute` 模板与执行顺序
- [操作注册表](/best-practices/operation-registry-design) / [事件建模](/best-practices/event-modeling)
- [聚合数据库设计](/best-practices/aggregate-database-design)：表边界、表结构规范
- [枚举值处理](/best-practices/enum-value)：出入参与投影的枚举降级
- [聚合演进设计](/best-practices/aggregate-evolution-design)：改聚合场景的三层根因与版本取舍

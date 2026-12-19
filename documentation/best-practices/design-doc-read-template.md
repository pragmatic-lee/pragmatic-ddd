# 投影读设计文档模板（读模型）

> 落地路径：`docs/design/changes/active/{需求}/{agg}/projection-read-V{NN}.md`；需求交付后随目录移到 `changes/archive/{需求}/{agg}/`。
> 上游：`semantics-V{M}.md`（查询场景）→ 本模板；写侧见 `aggregate-design-V{M}.md`。
> 交付节奏：三件套固定产出——不再点单；一轮流程见 `design-doc-template` §5.1。
> 本模板产出**设计产物**：只给结构、mapping、类、SQL、查询编排，不写选型理由与推导。
> **章节顺序 = 读者追问链**：问（§1）→ 答（§2）→ 形状（§3）→ 存（§4）→ 灌（§5）→ 修（§6），不得调换。
> **产出文档含四个可读性装置**：阅读路线表、每节「本节回答」、Q 编号穿线、主线 Q，见 §1.5。
> **落地即冻结**：与写设计同时冻结，只允许文字勘误。

## 1. 这份文档是什么

### 1.1 定位

三件套中的第三份，与② 写聚合成对：② 管「数据怎么变」，本份管「数据怎么查」。

| 文档 | 回答什么 | 节数 | 结束方式 |
| --- | --- | --- | --- |
| ① 业务语义 | 本轮它应该是什么 | 8 章 | 落地后冻结 |
| ② 写聚合设计 | 本轮怎么写 | 11 | 落地后冻结 |
| **③ 读投影设计（本模板）** | 本轮怎么查 | **6** | **落地后冻结** |

6 节按读者追问链排列：**要回答什么 → 谁来回答 → 回答成什么形状 → 存在哪 → 怎么灌进来 → 出问题怎么办**。

本轮读侧确无变化时，不省略本份，而是薄写：

```text
# 读投影设计 · V0N

> 轮次：V0N ｜ 状态：已确认 ｜ 依据：projection-read-V{M}.md

## 本轮无变更
本轮仅……（说明写侧改了什么），读模型、读源结构、查询族均不变，
全部沿用 projection-read-V{M}.md §2.1 与 §3–§6。
```

### 1.2 生命周期

| 项 | 约定 |
| --- | --- |
| 用途 | 本轮的读模型实施依据 |
| 冻结时点 | 读写两侧落地，与写设计**同时冻结** |
| 冻结后事实来源 | 以**代码**为准 |
| 落地前必做 | 核对副本、索引、查询族与实现一致；Q 集合 = 语义文档 §8 |

### 1.3 与写设计文档的分工

| 内容 | 归属 |
| --- | --- |
| 表结构、聚合、规则、领域事件、写服务 | 写设计文档 |
| 业务订阅（短信、积分、通知等） | 写设计文档 |
| 投影对（Q → 全量投影 → 裁剪目标）、副本、条件族、源、裁剪器、读服务 | 本文档 |
| **投影侧订阅接线与物化实现** | 本文档（§5） |
| 改动清单、测试、风险、框架签名待核实 | 写设计文档（本文档不设这三章） |
| 接口层（HTTP / RPC / Response DTO） | 两者都不写 |

**唯一事实源**：同一件事只在一处定义。本文档只写读侧形态，写侧一律指向写文档；Q → 读源 → 投影对的映射只在 §2.1 定义一次，其他章节只引用不重列。

### 1.4 不写什么

- 不写存储选型理由（ES 还是 Redis，只给结论），不写按存储维度的选型对比表。
- 不写改动清单、测试、风险——由写文档统管。
- 不写接口层：端点、Request / Response DTO 不在范围。
- 不写演进根因与版本取舍，不写读图说明。
- §1 不出现存储与框架名词（ES / Redis / mapping / 索引 / 投影器 / 副本 / 读服务）。
- §4 不写订阅、投影器、`materialize`；§5 不写 mapping、索引、SQL。两章互不越界。

### 1.5 可读性装置

四个装置只加约 15 行排版，不加设计约束。

**装置 A 头部阅读路线表**（状态行之后、§1 之前，固定 6 行）：

| 节 | 回答什么问题 | 交出什么 |
| --- | --- | --- |
| 1 查询清单 | 要支持哪些查询 | Q 编号（全文线头） |
| 2 读服务 | 每条查询由哪个方法回答、怎么回答 | 映射表 + 两跳规则 |
| 3 投影与条件 | 回答出来的形状、按什么筛 | 投影类 + 条件族 |
| 4 读源与存储 | 数据存在哪、按什么索引查得快 | mapping / 键 / SQL / 索引 |
| 5 数据同步 | 数据怎么进来 | 事件 → 订阅 → 投影器 → 物化 |
| 6 一致性与兜底 | 旧了、缺失、不一致怎么办 | 版本 / 对账 / 边界 |

**装置 B 本节回答**：每节标题下第一行固定一句 `> 本节回答：…。交出：…；下一节用它做…`。

**装置 C Q 编号穿线**：§2.1 一行一条 Q；§4 / §5 / §6 的子节首行标「（承 Q2、Q4）」。

**装置 D 主线 Q**：

- 头部声明「全文以 Qx 为主线」；§2–§6 每节开头一行 `**主线（Qx）**：…在本节的形态是 …`。
- 非主线 Q 只出现在 §2.1 映射表与差异行里，不单独展开。
- 主线选承载构件最多的那条（多条件 + 分页 + 索引依赖）。

**分层阅读**（写给读者，不是写给作者）：

| 读者 | 只读 | 目的 | 时长 |
| --- | --- | --- | --- |
| 业务 / 产品评审 | §1 + §2.1 | 系统能回答哪些问题、每条返回什么 | 5 分钟 |
| 架构 / 技术评审 | §1–§4 | 回答链路、返回形状、索引能否支撑条件 | 20 分钟 |
| 实施者（含 AI） | §2.1 + §3 + §4 逐源 + §5 逐源 | 写出一个副本的全部类 | 按源推进 |

## 2. 输入源

**启动条件**（缺一不落笔）：上游语义已标「已确认」，且本份头部写了「语义基线：`semantics-V{M}.md`」；写侧是否产出不阻塞本份（写侧不变时写一句「写侧无变更」）。

### 2.1 输入一：写设计文档

| 从这里取 | 用途 |
| --- | --- |
| 表结构与字段 | 决定投影字段 |
| 领域事件与同步事件 | 决定 §5.1 入口总览 |
| 订阅别名（如 `es` / `redis-cache` / `reconcile`） | 与写文档对齐，不另起名字 |
| 聚合的版本语义 | 决定副本 `version` 与对账判定（§6.1） |

### 2.2 输入二：语义文档 §8 查询场景

直接承接语义文档 §8 的 Q 编号，逐条翻译成查询方式与读源，**不新增编号、不改需求含义**：

| Q | 需求（承语义 §8） | 查询方式 | 澄清状态 |
| --- | --- | --- | --- |

规则：

- 语义 §8 缺某条时，不在本文档凭空新增，按固定顺序回流：**回 ① §8 补 Q → ① 定稿 → 回 ②（需要新字段 / 索引 / 同步事件时）→ 再改本份**。跳级会造出两份对不上的文档。
- 回流判定按 `design-doc-template` §3.1：改业务口径（Q、业务筛选维度、事件载荷）回 ①；改落地形态（读源、mapping、`REPLICA_ID`、TTL、裁剪、分页、索引）就地改，② 不动。
- 一条需求可以对应多个查询族（如导出走 Page + Scroll），但仍只用一个 Q 编号。
- 展示裁剪（摘要 / 详情）不是独立场景，写入 §2.1 的裁剪目标列，不占 Q 编号。

### 2.3 输入三：读源澄清结论

读源由业务方澄清后落表。三种读源形态不同，不能混写：

| 读源 | 需要写副本 | 需要定义 | 读源接入 | 是否有同步事件 |
| --- | --- | --- | --- | --- |
| Elasticsearch | 是 | mapping、索引名、REPLICA_ID、版本策略 | 源继承 `AbstractProjectionSource` + 领域源端口 | 是 |
| Redis | 是 | 投影 Java 类、key 规则、TTL、version | 同上（仅 ById 族） | 是 |
| 数据库同源表 | 否 | 行投影 `{Agg}RowProjection`、SQL 与 resultMap、索引、读源端口与实现 | 读源端口 + `{Agg}DbReadSource` + Mapper；**不继承 `AbstractProjectionSource`** | 否 |

> 数据库直读**仍然产出投影**（行投影 →（可选）裁剪器 → 目标投影），不是「不做投影」；它没有投影器、副本、版本与对账。

规则：

- 每个 Q 在 §1.1 标注澄清状态（已确认 / 未澄清），读源结论在 §2.1。
- **未澄清的 Q 不得默认选型**，登记在 §1.2 待澄清表，对应查询暂不设计；文档不因待办而完整。
- 选型只给结论，不写「为什么选 ES」。
- 只有一种读源时，其余读源子节保留标题写「本聚合不适用」。

## 3. 固定目录

6 节，子节与顺序固定；节序即读者追问链，不得调换。标注「条件」的子节不适用时保留标题、不重编号，正文写「本副本不适用：{原因}」。

```text
1. 查询清单
   1.1 查询清单（承 ① §8）
   1.2 待澄清项（条件）
2. 读服务
   2.1 查询映射（Q → 读服务方法 → 读源 → 全量投影 → 裁剪目标 → 条件族）
   2.2 读服务与两跳
   2.3 源端口与四个构件
   2.4 裁剪器
3. 投影与条件
   3.1 投影（含行投影）
   3.2 条件族（含直读参数）
   3.3 分页与总数（条件）
4. 读源与存储
   4.1 Elasticsearch 结构（条件）
   4.2 Redis 结构（条件）
   4.3 数据库直读结构（条件）
5. 数据同步
   5.1 入口总览
   5.2 Elasticsearch 写入链路（条件）
   5.3 Redis 写入链路（条件）
   5.4 数据库直读（条件）
6. 一致性与兜底
   6.1 版本语义
   6.2 跨副本对账（条件）
   6.3 读路径一致性边界
```

**越界禁令**：§4 只写「存在哪、按什么查得快」，不写订阅与物化；§5 只写「怎么灌进来」，不写 mapping、索引与 SQL。§4 末尾一句「写入链路见 §5」，§5 开头一句「结构见 §4」。

## 4. 逐节规约

### 4.1 §1 查询清单

| 子节 | 固定内容 | 形式 |
| --- | --- | --- |
| 1.1 查询清单 | Q / 需求（承 ① §8）/ 查询方式 / 澄清状态 | 4 列表 |
| 1.2 待澄清项 | 编号 / 待澄清项 / 候选读源 / 结论 | 4 列表（仅未澄清时保留） |

**硬规则**

- 查询需求必须编号（Q1…Qn），§2.1 要逐条对应。
- §1 只写业务口径，**不出现存储与框架名词**。
- 读源必须标澄清状态；未澄清的进 §1.2，不进入后续设计。

**反例**：在 §1 写「考虑到订单查询需要多条件组合，因此选择 ES」。

### 4.2 §2 读服务

| 子节 | 固定内容 | 形式 |
| --- | --- | --- |
| 2.1 查询映射 | Q / 读服务方法 / 读源 / 全量投影 / 裁剪目标 / 条件族 | 6 列表（**全文唯一映射表**） |
| 2.2 读服务与两跳 | 方法 / 选源 / 第一步 / 第二步 + 1 个方法完整代码 | 表 + 代码 |
| 2.3 源端口与四个构件 | 每个源端口完整代码 + 构件职责 4 行表 + 直读差异一句 | 代码 + 表 |
| 2.4 裁剪器 | 1 个完整示例 + 「其余同构」一句 | 代码 |

**硬规则**

- 四构件固定：投影器、源（自身即副本）、裁剪器、读服务，不多不少。
- **数据库直读不使用投影器与副本**：它的构件是「读源（端口 + 实现）+ 读服务」，裁剪器可选；行投影由 `resultMap` 产出。
- 副本标识格式固定 `{store}:{agg}`，每个副本独立、不共用（常量定义在 §4）。
- 源端口只 `extends` 真实支撑的查询族：Redis 只 ById，ES 按需取 One / List / Page。
- `getReducer` 声明在源端口上，不在读服务里自己找。
- 读服务 `implements IQueryApplicationService`，**不继承任何查询基类**。
- 选源写死在方法体内，不把 `ProjectionSource` 或源对象当入参暴露。
- **两跳**：查全量 → `getReducer(目标类型).reduce(...)`；目标即全量时直接返回。
- `getReducer` 返回 `null` 时抛 `ProjectionReducerNotFoundException`，不当「查不到」处理。
- 不回源聚合根；Redis 未命中返回 `null`，不自动回退 ES。
- 分页约定只在 §3.3 写一次，2.2 只引用。
- 裁剪器是纯函数：`reduce` 内不查库、不调远程；`source == null` 返回 `null`；一个子投影一个裁剪器。

**反例**：源端口 extends 四族但实现只支持 ById；读服务里注入 ES Client 拼查询；裁剪后重新统计总数。

### 4.3 §3 投影与条件

| 子节 | 固定内容 | 形式 |
| --- | --- | --- |
| 3.1 投影 | 投影总表（投影 / 用途 / 承载 Q）+ 全量投影与行投影的**字段来源表** + 1 个完整示例 | 表 + 代码 |
| 3.2 条件族 | 每个被支撑的族一个 record + 条件转换说明（按源一行） | 代码 |
| 3.3 分页与总数 | 入参 / 分页位置 / 总数 / 游标（有分页或滚动时保留） | 4 行表 |

**硬规则**

- **枚举一律降级**：`Integer` code + `String` name 双写，投影里不出现枚举类型。
- **领域类型禁用**：投影与条件字段（含嵌套子投影、行投影、跨聚合子投影）不使用领域值对象 / 子实体 / 聚合根类型，一律展开为扁平基础字段，无豁免。
- **金额原样**：`BigDecimal` 直接承载，单位与精度与聚合一致，换算只发生在「聚合 → 全量投影」一次。
- 投影用 `@Data`（读模型允许，与聚合根的 Lombok 约定不同）。
- 每个全量投影与行投影都要给字段来源表：字段 / 类型 / 来源（聚合属性、枚举降级、派生、跨聚合、SELECT 列）。
- 缓存副本必须自带 `version` 字段；ES 副本用外部版本控制，不依赖 `_version`。
- 条件族三族互不继承；One / List 字段必填，Page 字段全 `Optional`；条件不含分页参数。
- **只给源端口实际 extends 的族写条件**：不支撑的族不写 record；数据库直读参数在包读源时实现对应 criteria 族（否则进不了查询族 SPI）。
- **副本常量跟随存储放在 §4**，不在 §3 集中堆。
- 投影根接口默认用普通 `interface`；若要封闭体系改 `sealed`，实现类必须声明 `final` / `sealed` / `non-sealed`。
- 条件 → DSL 的转换下沉到条件工厂（`public final` 纯函数），读服务里不拼 DSL。

**反例**：投影里出现 `OrderStatus status`；投影字段直接用领域值对象类型（如 `private Money amount`）；条件族里塞 `pageNumber`。

### 4.4 §4 读源与存储

本章只写「存在哪、按什么查得快」。每个读源一个小节，固定四块：

| 块 | ES | Redis | 数据库直读 |
| --- | --- | --- | --- |
| ① 结构与常量 | 索引名 / 别名 / 分片 / 主键 / 版本策略 + `REPLICA_ID` 等常量 | 键 / 值 / TTL / 支撑族 + 常量 | 行投影回指 / 端口与实现位置 / 表 |
| ② 物理定义 | mapping | 键结构（含 value 形状） | 过滤列与溯源 + SQL 与 resultMap |
| ③ 索引与查询支撑 | 条件字段 → 存储字段 → 是否覆盖 | 键能否直接定位 | 索引清单（缺哪个当场回写 ② §7） |
| ④ 滚动与总数 | —（本副本不支撑滚动时写一句） | — | 排序键 + tiebreaker、count 来源、冻结窗口 |

**硬规则**

- §4 只给结构产物：mapping、键结构、常量、索引与 SQL。不写建索引的理由，不写订阅与物化。
- ES 索引名带版本号（`{agg}_index_v1`），对外用别名，重建时切别名。
- 金额字段用 `scaled_float` 且 `scaling_factor` 与精度一致（两位小数用 100）。
- nested 结构用于子实体集合（如明细），普通字段不用 nested。
- ③ 块必须逐条件核对：ES 支撑的族要能在 mapping 里找到对应字段；Redis 只承接键能定位的查询。
- **数据库直读**：不写副本、不发同步事件、不进对账；但**必须产出投影**：行投影实现投影根接口，目标形状不同时挂裁剪器。
- 直读由「读源端口 + `{Agg}DbReadSource` + Mapper」三件组成；读源不继承 `AbstractProjectionSource`，读服务不注入 Mapper。
- 直读 SQL 里不写死展示文案：JSON 列用 `JSON_EXTRACT` 抽数值，状态名由读源用枚举回填。
- 直读的过滤列必须在写侧 DDL 有对应列或生成列与索引；没有就回写设计文档补，不在读侧另建冗余列。
- **过滤列必须可溯源**：每个过滤列要么是 ② §7.1 决策表里的 A 型展开列，要么是 B 型的 `search_*` 生成列；两者都找不到即阻断。
- 直读若提供滚动，必须写明排序键与 tiebreaker；无法保证唯一且不可变就不提供滚动。

**反例**：mapping 里没有 `customerId`，但条件族按客户检索。

### 4.5 §5 数据同步

本章只写「数据怎么灌进来」。5.1 列全事件，之后每个异构源一个小节，固定四块：

| 块 | 内容 |
| --- | --- |
| ① 订阅接线 | 订阅别名 + 1 个订阅者示例 + `DataSyncAction` 分流 |
| ② 投影器 | 聚合 → 全量投影，1 个完整示例 |
| ③ 物化与清除 | 源构造 + `materialize` / `purge` / `rebuild` |
| ④ 差异 | 与同构源不同的地方（如 Redis 的版本比较），同构部分写「与上节同构」 |

| 子节 | 固定内容 | 形式 |
| --- | --- | --- |
| 5.1 入口总览 | 事件 / 同步动作 / 触发时机 / 进入哪些源 | 4 列表（**事件只在这里列全**） |
| 5.2 ES 写入链路（条件） | 四块 | 代码 |
| 5.3 Redis 写入链路（条件） | 四块 | 代码 |
| 5.4 直读（条件） | 一句「本聚合不适用：同源表由写侧直接落库」 | 正文 |

**硬规则**

- 来源事件只能是数据同步事件，且必须说明「只带标识 + 动作」；§5.1 是全文唯一事件清单，各源小节只写别名。
- 本章仅适用于异构副本（ES / Redis）；数据库同源表没有投影器、物化与同步。
- 投影器纯映射：无存储访问、无版本控制、无业务计算（派生字段除外）。
- 源构造五参顺序固定：`ProjectionSource` → `aggregateType` → `projectionType` → `projector` → `reducers`。
- `materialize` 第一行强转本源投影类型。
- 订阅者**先按 `getDataSyncAction()` 分流**：`PURGE` → `purge(id)`；`UPSERT` → 回查聚合 → `sync(aggregate)`；聚合为 `null` 转 `purge(id)`，不静默返回。
- 写路径与删除路径写在各源 ①③；**对账路径只在 §6.2**，此处留一句回指。
- `rebuild` 从写模型当前快照重建（`findById` → `sync`），不重放单条事件。
- 投影侧的物化实现与订阅接线必须在本文档；写文档只保留业务订阅。

**反例**：`handleEvent` 直接 `sync`，不判动作；聚合查不到就 `return`。

### 4.6 §6 一致性与兜底

| 子节 | 固定内容 | 形式 |
| --- | --- | --- |
| 6.1 版本语义 | 源 / 场景 / `readVersion` 返回值 / 判定 | 4 列表（按源逐行） |
| 6.2 跨副本对账 | 触发 / 方向 / 判据 / 处置 / 装配 | 表 |
| 6.3 读路径一致性边界 | 场景 / 处理 | 表 |

**硬规则**

- 副本缺失时 `readVersion` 返回 `0`（判 STALE → rebuild），**不返回 `-1`**；`-1` 只表示写模型不存在（ORPHAN）。
- 对账从写模型当前快照出发，不重放事件；写模型缺失判 ORPHAN → `purge`。
- 至少写清触发方式（定时 / 写后延迟订阅）与装配位置。
- 6.3 必须覆盖：未命中怎么办、副本落后怎么办、乱序怎么办、直读与副本的可见性差异、裁剪后计数口径、裁剪器缺失的异常。

**反例**：把「读不到就查库兜底」写进读路径，却不写回填与版本判定。

## 5. 代码形式规约

### 5.1 每类对象给多少代码

| 对象 | 代码量 | 其余怎么表达 |
| --- | --- | --- |
| 投影根接口 | 完整（很短） | — |
| 源端口 | 完整（很短） | — |
| 投影 | **1 个完整示例** | 投影表 + 字段来源表 |
| 条件族 | 每族 1 个 record | — |
| 副本常量 | 完整 | 随存储放在 §4 对应小节 |
| 读服务 | **1–2 个方法** | 方法 / 选源 / 两步 表 |
| 裁剪器 | **1 个完整示例** | 另一源「同构」一句 |
| ES mapping | 完整 JSON | — |
| Redis 结构 | 表 | — |
| 直读 SQL | 完整 XML | — |
| 投影器 | **1 个完整示例** | 另一源「同构」一句 |
| 源四方法 | 构造 + 四个覆写 | — |
| 订阅者 | **1 个完整示例** | 订阅别名表 |

判定法同写文档：不写实施者会写错，就写；只是懒得打，就不写。同构源允许「一句同构」，但必须写清省略的是哪个类或哪组字段。

### 5.2 骨架写法约定

| 对象 | 固定写法 |
| --- | --- |
| 投影 | `@Data` + 字段 Javadoc（口径一句话）+ 实现投影根接口 |
| 条件族 | `record` + `implements {One/List/Page}QueryCriteria`；数据库直读参数同族实现（进 SPI 的前提） |
| 副本常量 | `public final class` + 私有构造 + `REPLICA_ID` / `REPLICA_KEY` |
| 投影器 | `extends AbstractAggregateProjector<{Agg}, P>` + 构造传 `P.class` |
| 裁剪器 | `implements IReducer<S, X>` + `projectionType()` + `reduce` 判空 |
| 源 | `extends AbstractProjectionSource<{Agg}, ID, P>` + `implements I{Agg}{Store}Source` |
| 订阅者 | `implements I{Agg}{事件}Handle` + `handleEvent` 先判动作 |
| 读服务 | `implements IQueryApplicationService` + 构造注入源端口 |

### 5.3 命名

| 元素 | 命名 | 示例 |
| --- | --- | --- |
| 投影根接口 | `I{Agg}Projection` | `IOrderProjection` |
| 源端口 | `I{Agg}{Store}Source` | `IOrderEsSource` |
| 源实现 | `{Agg}{Store}Source` | `OrderEsSource` |
| 投影 | `{Agg}{Store/semantic}Projection` | `OrderEsProjection` / `OrderRowProjection` |
| 直读源端口 | `I{Agg}ReadSource` | `IOrderReadSource` |
| 直读源实现 | `{Agg}DbReadSource` | `OrderDbReadSource` |
| 条件族 | `{Agg}{One/List/Page}Query` | `OrderPageQuery` |
| 裁剪器 | `{Agg}{Target}Reducer` | `OrderSummaryReducer` |
| 副本常量 | `{Agg}{Store}Targets` | `OrderEsTargets` |
| 订阅别名 | kebab-case `{动作}-on-{事件}` | 与写文档一致 |

## 6. 副本特征矩阵

| 特征 | 判定信号 | 影响的子节 | 无此特征时的写法 |
| --- | --- | --- | --- |
| 有 ES 副本 | 需要条件检索 / 分页 | 4.1、5.2 | 4.1 写「本聚合无 ES 副本」 |
| 有 Redis 副本 | 需要按标识高频读取 | 4.2、5.3 | 4.2 写「本聚合无缓存副本」 |
| 有子投影裁剪 | 列表 / 详情字段少于全量 | 2.1 裁剪目标、2.4、3.1 | 2.4 写「无裁剪」 |
| 有分页 | 需求含列表翻页 | 2.2 分页行、3.3 | 3.3 写「本聚合无分页场景」 |
| 有跨副本对账 | 副本 ≥ 2 | 6.1、6.2 | 6.2 写「单副本，不适用」 |
| 有数据库直读 | 部分查询直接查同源表 | 4.3、2.3 直读差异 | 4.3 写「本聚合无数据库直读」 |
| 多状态维度 | 聚合有 ≥2 个状态字段 | 3.1 状态字段双写、4.1 多状态索引字段 | 保留单状态 |

新增副本的固定动作（缺一不可）：**§4 加一节结构 + §5 加一节链路 + 新源端口 + 新订阅者接线 + 新 `REPLICA_ID`**。

## 7. 质量自检

### 7.1 设计自检（21 条）

1. 6 节齐全，没有改动清单 / 测试 / 风险 / 接口层章节。
2. §1.1 的 Q 编号与语义 §8 逐条对齐，无增无减。
3. 四构件与领域契约齐全（§2.3），副本标识格式为 `{store}:{agg}`（§4）。
4. 投影里无枚举类型，全部 `Integer` code + `String` name；无领域值对象 / 子实体 / 聚合根类型字段。
5. 金额字段 `BigDecimal` 原样，换算只发生一次。
6. §4 只给结构与索引，无订阅、投影器与物化。
7. ES 有索引名、别名、`REPLICA_ID`、分片、主键、版本策略（§4.1）。
8. Redis 有键结构、TTL、`version` 字段、支撑族（§4.2）。
9. 源端口只 extends 真实支撑的族；Redis 不含 List / Page。
10. 读服务两跳、显式选源、不回源（§2.2）；`totalCount` 取裁剪前、游标不透明（§3.3）。
11. `getReducer` 返回 null 时抛 `ProjectionReducerNotFoundException`。
12. 订阅者按 `getDataSyncAction()` 分流，聚合缺失转 `purge`（§5.x ①）。
13. `readVersion` 副本缺失返回 `0`，不是 `-1`（§6.1）。
14. 新增副本五件事齐全：§4 结构 + §5 链路 + 源端口 + 订阅接线 + `REPLICA_ID`。
15. 全文无「待补」「TODO」；未定项指向写文档的 §10。
16. 每个 Q 在 §1.1 标了澄清状态、在 §2.1 有读源与投影对。
17. 数据库直读的过滤列在写侧 DDL 有索引；JSON 抽取与枚举回填不在 SQL 里写死（§4.3）。
18. 数据库直读写全「读源端口 / 实现 / Mapper」三件，读服务不注入 Mapper。
19. 行投影实现投影根接口，字段与本 Q 的 SELECT 列对齐；枚举 code 落库、name 由读源回填。
20. 两跳时裁剪器两端都是投影；跨聚合或报表行投影使用独立根接口（§2.4）。
21. 直读的每个过滤列都能溯源到 ② §7.1：A 型展开列或 B 型 `search_*` 生成列。

### 7.2 可读性自检（K1–K3，不计入 21 条设计约束）

| # | 自检项 | 判据 |
| --- | --- | --- |
| K1 | §1 零技术名词 | §1 全文不出现 ES / Redis / mapping / 索引 / 投影器 / 副本 / 读服务 |
| K2 | 装置齐备 | 头部有阅读路线表与主线声明；每节有「本节回答」；§4 / §5 / §6 有「承 Qn」标注 |
| K3 | 主线可追 | 声明的主线 Q 在 §2–§6 都有标注，4 跳内到达 §6.1 版本判定 |

## 8. 落地与冻结流程

与写设计**同时冻结**：

1. 读写两侧实施完成。
2. 写文档的 §10.4 回填完毕，§10.6 只留实施备注。
3. 本文档核对：**§2.1 映射逐行有实现 + §2.2 读服务方法可编译**。
4. 回流已清：② §10.2 无「未回」；本份 Q 集合 = 语义文档 §8；状态不为「待对齐」。
5. 三份文档状态改 `已落地（YYYY-MM-DD，commit）`，本轮冻结。
6. 设计要改开下一轮；需求交付后整目录归档。

## 附录 A 空骨架

```markdown
# {Agg}聚合投影读设计文档（读模型）

> 轮次：V{NN} ｜ 状态：草稿 / 待对齐 / 已确认 / 已落地 ｜ 框架版本：{版本}
> 上游写设计：`aggregate-design-V{M}.md` ｜ 上游语义：`semantics-V{M}.md`
> 阅读方式：全文以 Q{x} 为主线，其余 Q 只在 §2.1 映射表与差异行里出现。

| 节 | 回答什么问题 | 交出什么 |
| --- | --- | --- |
| 1 查询清单 | 要支持哪些查询 | Q 编号（全文线头） |
| 2 读服务 | 每条查询由哪个方法回答、怎么回答 | 映射表 + 两跳规则 |
| 3 投影与条件 | 回答出来的形状、按什么筛 | 投影类 + 条件族 |
| 4 读源与存储 | 数据存在哪、按什么索引查得快 | mapping / 键 / SQL / 索引 |
| 5 数据同步 | 数据怎么进来 | 事件 → 订阅 → 投影器 → 物化 |
| 6 一致性与兜底 | 旧了、缺失、不一致怎么办 | 版本 / 对账 / 边界 |

## 1. 查询清单

> 本节回答：这次读侧要支持哪些业务查询。交出：Q 编号，后面每节都按 Q 对齐。

### 1.1 查询清单
| Q | 需求（承 ① §8） | 查询方式 | 澄清状态 |

### 1.2 待澄清项
| 编号 | 待澄清项 | 候选读源 | 结论 |

## 2. 读服务

> 本节回答：每条查询由哪个方法回答、怎么回答。交出：映射表与两跳规则；§3 提供它要的投影与条件。

**主线（Qx）**：……

### 2.1 查询映射
| Q | 读服务方法 | 读源 | 全量投影 | 裁剪目标 | 条件族 |

### 2.2 读服务与两跳
| 方法 | 选源 | 第一步（查全量） | 第二步（裁剪） |

| 分页项 | 约定 |
| 分页位置 | 源内 |
| 总数 | 取裁剪前 |
| 游标 | 不透明，调用方原样回传 |

### 2.3 源端口与四个构件
| 构件 | 本聚合实现 | 职责 |

### 2.4 裁剪器

## 3. 投影与条件

> 本节回答：读服务返回什么形状、按什么筛。交出：投影类与条件族；§4 的索引必须支撑这里的筛。

**主线（Qx）**：……

### 3.1 投影
| 投影 | 用途 | 承载 Q |

| 字段 | 类型 | 来源 |

### 3.2 条件族

### 3.3 分页与总数（条件）
| 项 | 本聚合 |

## 4. 读源与存储

> 本节回答：数据存在哪、按什么索引查得快。交出：每个源的物理结构；§5 讲这些结构怎么被写入。

**主线（Qx）**：……

### 4.1 Elasticsearch 结构（条件）
### 4.2 Redis 结构（条件）
### 4.3 数据库直读结构（条件）
| 过滤列 | 物理列 | 溯源 |
| 用途 | 需要的索引 | 当前状态 |

## 5. 数据同步

> 本节回答：读侧的数据怎么进来。交出：事件 → 订阅 → 投影器 → 物化的完整链路；§6 讲它出错怎么修。

**主线（Qx）**：……

### 5.1 入口总览
| 事件 | 同步动作 | 触发时机 | 进入哪些源 |

### 5.2 Elasticsearch 写入链路（条件）
### 5.3 Redis 写入链路（条件）
### 5.4 数据库直读（条件）

## 6. 一致性与兜底

> 本节回答：副本读旧了、缺失了、互相不一致怎么办。交出：每条查询能接受多大延迟、出问题由谁自愈。

**主线（Qx）**：……

### 6.1 版本语义
| 源 | 场景 | `readVersion` 返回 | 判定 |

### 6.2 跨副本对账
| 触发 | 方向 | 判据 | 处置 | 装配 |

### 6.3 读路径一致性边界
| 场景 | 处理 |
```

## 附录 B 代码模板库

**投影根接口与源端口**

```java
public interface I{Agg}Projection extends IAggregateProjection {
}

public interface I{Agg}ESSource extends IProjectionByIdSearcher<{Agg}EsProjection>,
        IOneQuerySearcher<{Agg}EsProjection, {Agg}OneQuery>,
        IPagedQuerySearcher<{Agg}EsProjection, {Agg}PageQuery> {
    // 按实际支撑的族增删：不支撑 List 族就不要 extends IListQuerySearcher

    <X extends I{Agg}Projection> IReducer<{Agg}EsProjection, X> getReducer(Class<X> target);
}

public interface I{Agg}RedisSource extends IProjectionByIdSearcher<{Agg}CacheProjection> {

    <X extends I{Agg}Projection> IReducer<{Agg}CacheProjection, X> getReducer(Class<X> target);
}

public interface I{Agg}ReadSource extends IProjectionByIdSearcher<{Agg}RowProjection>,
        IPagedQuerySearcher<{Agg}RowProjection, {Agg}PageQuery> {

    <X extends I{Agg}Projection> IReducer<{Agg}RowProjection, X> getReducer(Class<X> target);
}
```

**条件族**

```java
public sealed interface {Agg}OneQuery extends OneQueryCriteria permits {Agg}OneQuery.ByOwner {

    record ByOwner(Long ownerId) implements {Agg}OneQuery {
    }
}

public sealed interface {Agg}PageQuery extends PageQueryCriteria permits {Agg}PageQuery.ByConditions {

    record ByConditions(Optional<Long> ownerId,
                        Optional<Integer> status,
                        Optional<LocalDateTime> createdFrom,
                        Optional<LocalDateTime> createdTo) implements {Agg}PageQuery {
    }
}
```

**副本常量**

```java
public final class {Agg}EsTargets {

    public static final String REPLICA_ID = "es:{agg}";

    public static final ReplicaKey REPLICA_KEY = new ReplicaKey({Agg}.class, REPLICA_ID);

    public static final String INDEX_NAME = "{agg}_index_v1";

    public static final String INDEX_ALIAS = "{agg}_index";

    private {Agg}EsTargets() {
    }
}

public final class {Agg}CacheTargets {

    public static final String REPLICA_ID = "redis:{agg}";

    public static final ReplicaKey REPLICA_KEY = new ReplicaKey({Agg}.class, REPLICA_ID);

    public static final String KEY_PREFIX = "{agg}:";

    private {Agg}CacheTargets() {
    }
}
```

**投影器**

```java
@Component
public class {Agg}EsProjector extends AbstractAggregateProjector<{Agg}, {Agg}EsProjection> {

    public {Agg}EsProjector() {
        super({Agg}EsProjection.class);
    }

    @Override
    public {Agg}EsProjection project({Agg} aggregate) {
        {Agg}EsProjection projection = new {Agg}EsProjection();
        projection.setEntityId(aggregate.getEntityId().toString());
        // 枚举降级：setStatus(aggregate.getStatus().getValue())
        //              setStatusName(aggregate.getStatus().getName())
        // 金额原样：setTotalAmount(aggregate.getTotalAmount().getAmount())
        return projection;
    }
}
```

**裁剪器**

```java
@Component
public class {Agg}{Target}Reducer implements IReducer<{Agg}EsProjection, {Agg}{Target}Projection> {

    @Override
    public Class<{Agg}{Target}Projection> projectionType() {
        return {Agg}{Target}Projection.class;
    }

    @Override
    public {Agg}{Target}Projection reduce({Agg}EsProjection source) {
        if (source == null) {
            return null;
        }
        // 纯字段裁剪
        return new {Agg}{Target}Projection();
    }
}
```

**源**

```java
@Slf4j
@Component
public class {Agg}EsSource extends AbstractProjectionSource<{Agg}, Long, {Agg}EsProjection>
        implements I{Agg}ESSource {

    public {Agg}EsSource({Agg}EsProjector projector, {Agg}{Target}Reducer reducer) {
        super(ProjectionSource.of({Agg}EsTargets.REPLICA_ID),
                {Agg}.class,
                {Agg}EsProjection.class,
                projector,
                List.of(reducer));
    }

    @Override
    public void materialize(IAggregateProjection projection, long version) {
        {Agg}EsProjection esProjection = ({Agg}EsProjection) projection;
        // 索引写入：主键 entityId，External 版本 version，409 冲突 log.debug 丢弃，真实失败上抛
    }

    @Override
    public void purge(Object aggregateId) {
        // 按主键删除文档，不存在视为幂等
    }

    @Override
    public long readVersion(Long aggregateId) {
        // 文档缺失返回 0，不返回 -1
        return 0L;
    }

    @Override
    public void rebuild(Long aggregateId) {
        // findById → sync；写模型不存在则 purge
    }
}
```

**订阅者**

```java
@Component
public class {Agg}DataSyncEsProjectionHandle implements I{Agg}DataSyncEsProjectionHandle {

    @Override
    public void handleEvent({Agg}DataSyncEvent event) {
        Long aggregateId = Long.valueOf(event.getEntityId());
        if (event.getDataSyncAction() == DataSyncAction.PURGE) {
            this.{agg}EsSource.purge(aggregateId);
            return;
        }
        {Agg} aggregate = this.{agg}Repository.findById(aggregateId);
        if (aggregate == null) {
            this.{agg}EsSource.purge(aggregateId);
            return;
        }
        this.{agg}EsSource.sync(aggregate);
    }
}
```

**读服务**

```java
@Service
public class {Agg}ReadService implements IQueryApplicationService {

    private final I{Agg}RedisSource {agg}RedisSource;

    private final I{Agg}ESSource {agg}EsSource;

    /** 详情：按标识读缓存副本，未命中返回 null，不回退 ES。 */
    public {Agg}DetailProjection getDetail(Long aggregateId) {
        {Agg}CacheProjection cached = this.{agg}RedisSource.getById(aggregateId);
        if (cached == null) {
            return null;
        }
        IReducer<{Agg}CacheProjection, {Agg}DetailProjection> reducer =
                this.{agg}RedisSource.getReducer({Agg}DetailProjection.class);
        if (reducer == null) {
            throw new ProjectionReducerNotFoundException("{Agg} 详情裁剪器未注册");
        }
        return reducer.reduce(cached);
    }
}
```

## 附录 C 框架机制参考

本文档只引用、不重复框架机制：

- [投影读模型设计](/best-practices/projection-design)：四角色、落地方式、关键约束与反模式
- [API 索引](/reference/api-index)：框架公共类型与签名速查
- [ES 配置](/best-practices/elasticsearch-config)：RestClient 单 Bean、投影写入、限流
- [事件订阅领域服务](/best-practices/event-subscriber-pattern) / [事件建模](/best-practices/event-modeling)
- [枚举值处理](/best-practices/enum-value)：条件族与投影中枚举降级
- [聚合写模板](/best-practices/design-doc-write-template)
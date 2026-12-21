---
name: ddd-code-review
description: 评审 Pragmatic DDD 生成/手写代码的「类合规」——逐条核对硬约束（注册表 public、禁用 @Data、先 recordOperation 后 collectEvent、Lombok 注解、domain 零基础设施依赖、枚举出入参类型、应用服务落点与注入边界、订阅三要素齐备、多模块依赖方向、扇出根按需约束等）与框架 API 契约；提供设计文档时另做「设计符合性对账」（实现是否与 ②③ 一致）。当用户说「检查一下这段 DDD 代码合不合规」「评审聚合代码」「对照设计文档看看实现对不对」「ddd-reviewer 跑一遍」时触发。不做业务正确性判断，只做框架约定与设计一致性评审；发现违规输出阻断项清单。
---

# ddd-code-review（类合规评审，S7）

> 类型：S7（评审类）
> 版本：v2.3 · 适用框架：3.1.0-SNAPSHOT
> 共享知识：`../kb/`（只读引用，见 `../kb/README.md` 路由表）
> 关联工具：`scripts/review-precheck.sh`（确定性候选预检，不替代评审结论）
> 升级路线：本期作为 Skill；可选升级为隔离角色 `ddd-reviewer`，评审产物**零写入**业务目录。

## 触发

用户意图 = 评审生成代码是否合规：代码片段、单文件、或整个聚合包。

两类触发：

- 只给代码 → 硬约束评审。
- 同时给 ②③ → 额外做「设计符合性对账」（步骤 5），回答「实现是否与设计一致」。

## 输入

- 待评审代码（文件路径、整个聚合包 / 模块，或粘贴片段）。**粘贴片段视为「片段模式」**：只能对片段内可见事实下结论，跨文件约束按步骤 2 证据充分性规则处理。
- **评审范围与依据（可选但建议提供）**：用户显式指定范围 > `git diff` 变更集 > ② §8 改动清单。用于区分「新建 / 本轮新增类」与「存量类」（约束 15 / E4 的降级依据）；未提供时按「仅已给文件」处理并在报告写明假设。
- **可选：② 写聚合 + ③ 读投影**（取每类 `*-V*.md` 中 V 最大的那份）。提供时做「设计符合性对账」（步骤 5），仅给代码时只做硬约束评审。
- **可选：④ 判决名单** `docs/design/aggregates/{agg}/accepted.md`（不存在则跳过）。命中的既有判决按「已接受（按判决不重议）」处理。
- **可选（复审模式）**：上一轮评审报告或 Blocking 编号列表（如 `B1, B2`）。提供时按步骤 6 只复核受影响项与关联闭合项，输出 resolved / unresolved / regressed / new 状态。
- 可选：`.ddd/project-context.md`（项目上下文徽章：根包、模块布局、ID 策略、技术栈）。
- 可选：用户关注的合规维度（默认全量核对）。

## 执行步骤

### 步骤 1：加载评审基准与上下文

- Read `../kb/hard-constraints.md`（全量硬约束 1~27 + E 系列）— **唯一阻断基准**；包落点判据表（约束 15）在 `../kb/bp/aggregate-structure.md`；多模块依赖矩阵（约束 18）在 `../kb/bp/multi-module-layout.md`；E4 判定方法见硬约束卡。
- **评审基准版本**：Read `../kb/_manifest.json` 核对 `kb_version` / `framework_version`（当前 KB v3.10；消费坐标口径 `3.0.0`，开发版新增能力暂不收录）；在报告头部记录所用基准。
- **项目与判决上下文**：Read `.ddd/project-context.md`（若存在）；Read `docs/design/aggregates/{agg}/accepted.md`（若存在，④ 判决名单）并缓存已接受条目——命中的问题在报告标「已接受（按判决不重议）」，不判阻断、不重开讨论。
- **按项目实际构件补读对应卡**（只读取与待评审代码相关者；未列出的以硬约束卡为准）：

| 待评审代码出现 | 补读卡 |
| --- | --- |
| 应用服务 / 工作单元 / 多聚合编排 | `../kb/bp/application-collaboration.md` |
| 规则容器 / 规则注册表 | `../kb/bp/order-rule-pattern.md`、`../kb/bp/registry-design.md` |
| 仓储实现 / `TrackedList` / 乐观锁 | `../kb/bp/repository-design.md` |
| 事件订阅者 / 订阅注册表 | `../kb/bp/event-subscriber-pattern.md` |
| 广播消息体 / 广播订阅者 / 广播装配 | `../kb/bp/broadcast.md` |
| `IDependency` 端口 / 跨聚合读数据 | `../kb/bp/dependency-declaration.md` |
| 投影 / 读服务 / 源端口 | `../kb/bp/projection-design.md`、`../kb/bp/projection-api.md` |
| `@DomainService` 契约 / 领域服务实现 | `../kb/bp/domain-service.md` |
| 多模块工程（各模块 pom） | `../kb/bp/multi-module-layout.md` |
| 配置 / Outbox / 事务装配（评审范围含配置时） | `../kb/bp/mysql-config.md`、`../kb/bp/mybatis-config.md`、`../kb/bp/outbox-config.md` |

- 不确定签名 → Read `../kb/api-contract.md`（权威符号表，含 §16 不存在的符号表）；核对 `io.pragmatic.ddd.*` 的 import 是否均能在契约表找到出处。
- 确定证据模式：**完整上下文**（可读工程 / 模块全部相关文件）或**片段模式**（仅粘贴片段 / 部分文件）。

### 步骤 2：逐条核对（结构化输出）

#### 2.1 统一状态字典

每条硬约束与每个对账项都必须取以下五态之一：

| 状态 | 判定 |
| --- | --- |
| 通过 | 在已给证据范围内核对满足 |
| 违反 | 证据充分且明确违反硬约束；附 `文件:行号` + 证据 + 修复建议 |
| 不适用（N/A） | 按适用性规则不适用；**必须写理由**（如单模块工程对 18、未出现 `registerFanoutRoot` 对 19） |
| 待人工确认 | 证据不足（缺文件 / 缺上下文）或适用性需人工判断；列出**需补文件 / 信息**，不得改为「通过」 |
| 已接受 | 命中 ④ 判决名单的已接受现状；引用判决条目，不判阻断、不重议 |

**硬性原则：不得把「未核对」默认标「通过」**；片段模式下跨文件约束缺关键文件时，一律标「待人工确认（证据不足）」并列出需补文件。

#### 2.2 证据充分性规则（片段模式重点）

| 约束 | 判定所需最小证据 | 片段模式缺件处理 |
| --- | --- | --- |
| 12 / 16 / 22 | 完整类 / 方法体、继承关系、构造器参数类型、仓储两层相关类（领域抽象基类 + 基础设施实现） | 缺完整方法体 / 调用方 / 仓储类 → 待人工确认 |
| 17 | 契约接口 + 实现类 + `{Agg}EventSubscriberRegistry` 注册行 | 缺任一 → 待人工确认 |
| 18 | 各模块 `pom.xml` + 工程模块结构 | 未提供 pom → 待人工确认；单模块工程标 N/A（需项目上下文或用户说明） |
| 19 | 完整注册表（`registerFanoutRoot` 调用位次与后续订阅者） | 缺完整注册表 → 待人工确认；无 `registerFanoutRoot` 调用 → N/A |
| 23 / 24 | 依赖接口目标（外部系统 / 同应用聚合）、实现类、调用点 / 用例 | 缺调用点 / 用例 → 待人工确认（仅可判实现类可见部分） |
| 25 | 广播订阅者类 + 广播装配注册点 | 缺广播装配 → 待人工确认 |
| 26 | 完整工作单元用例（`register` / `commit` 调用链与 `Consumer`） | 仅片段 → 待人工确认 |

其余单文件可判约束（1~11、13~15、20、21、27、E 系列）按可见证据判定；若代码缺失导致无法判断（如未给构造器）同样标「待人工确认」。完整上下文中可直接读文件核对。

#### 2.3 核对顺序与维度表

建议按以下顺序核对（减少漏项）：包落点与命名 → 领域模型 → 规则容器 → 应用层 / 注入 / 事务 → 事件 / 订阅 / 广播 → 投影 / E 系列 → 模块依赖与 API 契约。

对每条硬约束给出五态之一；违反附 `文件:行号` + 修复建议；N/A 写理由；待人工确认写缺件；已接受引判决条目。

| 维度 | 核对项（来自硬约束表；条数与全文以 `../kb/hard-constraints.md` 为准） |
| --- | --- |
| 注册表 | 1 子类 public + 单例；2 localCode/code 唯一且与字段名一致，规则消息码带聚合前缀 + 全大写下划线；操作常量类型 `EntityOperation`、声明最终子类 |
| 规则容器 | 3 无状态，仅注入领域服务契约（本聚合仓储仅按需用于 `supplyOldEntity`，不得注入其他聚合仓储/RPC）；20（阻断）命名 `{Agg}Rule` / `{Agg}RuleRegistry`（注册表 public + 私有构造 + INSTANCE）；20 的「不变量在覆写 `public void init()` 注册、构造器调一次、不降 protected、不另造私有 registerRules()」为提醒级、不阻断；21 外部校验契约实现只取数转 `RuleCheckResult`、不重复判定，应用服务不写 if 校验 |
| 充血方法 | 4 无 if+throw 守卫；5 先 recordOperation 后 collectEvent |
| 事件 | 6 延迟事件写法；7 过去式 + buildEvent + 事件值分级（判断用值、写入回源、不带整份快照、不代发其他聚合事实） |
| Lombok | 8 聚合根/事件禁用 @Data/@Builder，仅 Getter+Setter(PROTECTED)+NoArgsConstructor(PROTECTED) |
| 依赖与边界 | 9 domain 层零 Spring/MyBatis/MQ；13 跨聚合只持其他聚合根 ID（不持对象引用；聚合内嵌值对象允许）；23 `IDependency` 实现按目标落位（跨应用边界→`infrastructure/dependency/{agg}/`、同应用内聚合→`application/{agg}/dependency/`）且只封装转发；24 读聚合按用途选路，写且同事务用工作单元直注、只读走端口 |
| 出入参与投影 | 10 每操作独立 Input；E 系列：E1 / E2 / E3 枚举出入参/投影用 Integer/String 基础类型；E4 投影/条件字段禁用领域值对象/实体/聚合根类型（存量 Advisory） |
| 应用层 | 11 Updater/Factory 不校验不持久化不发事件；12 走 `execute()` / `UnitOfWork` 模板时不得手动重复 `satisfiesRule` / `throwBrokenRule*Exception()`，仅非模板路径才自行两步 |
| 父类能力 | 14 不自定义 ID/审计/版本/软删 |
| 包落点 | 15 参数对象在 `domain/{agg}/param/`（不在 `model/`）；枚举 `model/enums/`、值对象 `model/valueobject/`、事件 `event/`；Input 仍在 `application/{agg}/input/`（按类型 + 所在层双条件判，不得只看 `IParamObject`）；广播消息体/信封在 `domain/{agg}/broadcast/`、广播订阅者在 `infrastructure/broadcast/{agg}/` |
| 应用服务落点与注入 | 16 WriteService / ReadService 落 `application/{agg}/` 根层、不进 `service/`；`service/` 只放 `@DomainService` 契约实现；写侧禁投影源 / `Projector` / `Reducer` / ES·Redis 客户端，读侧禁写仓储 / `IEventManager` / Updater / `WriteService`；两服务互不注入；22（阻断）仓储两层且注入领域抽象基类 `Abstract{Agg}Repository`（若项目声明了可选端口 `I{Agg}Repository` 则注入该端口；不注入基础设施实现类）；22 的「只实现 `doXxx`、不覆写 `save`/`insert`/`update`/`remove`」为提醒级、不阻断 |
| 订阅三要素 | 17 契约（`I{事件}{业务意图}Handle` + `@DomainService(EVENT_SUBSCRIBER, targetName=事件简单类名)`）+ 实现（`service/`，接口名去 `I`）+ 注册行，缺一即违规；注册的 `Class<T>` 须与 `IHandle<T>` 的 `T` 一致；别名 `{动作}-on-{触发事件}` 全局唯一并收口常量类 |
| 订阅绑定与广播 | 17 注册表只登记本聚合 `domain/{agg}/event/` 的事件与本聚合实现；`subscriber/` 只放 `{Agg}EventSubscriberRegistry`（`IHandle` 实现不放这里）；25 广播订阅者落 `infrastructure/broadcast/{agg}/`、按动作命名；广播订阅在广播装配显式 `registerSubscriber`，不得塞进 `{Agg}EventSubscriberRegistry` |
| 多聚合与事务 | 26 多聚合用例由本服务统一编排，不调对方 WriteService；新增条目 Consumer 传空 lambda（可补偿/requireExternal 除外），Resolver 不直接进 register；27 事务由执行器经 `TransactionOperations` 编程式开启，仓储/聚合不加 `@Transactional` |
| 模块依赖 | 18 分层多模块工程：读各模块 `pom.xml`，`application` / `controller` 不依赖 `infrastructure`，`infrastructure` 不依赖 `application`，`domain` 不依赖任何本方模块，仅 `bootstrap` 可同时依赖 `controller` + `infrastructure`；白名单例外不算违规；单模块工程判 N/A |
| 单根分发（按需） | 19 仅当注册表出现 `registerFanoutRoot(...)` 时核对：必须早于该事件第一个 `registerSubscriber`；业务不得占用 `_root_` / `__dispatch__`；仅 MQ 管理器生效（`ThreadPoolEventManager` 为 no-op + WARN，扇出行为只在 MQ 验证）；扇出根事件需有业务后继；未使用扇出根 → N/A |

> 约束 19 按需核对，不适用时判 N/A 而非跳过；约束 18 单模块工程判 N/A 并说明依据。约束 15 / E4 的存量降级见步骤 3。

#### 2.4 确定性预检与可执行检索命令

可先运行随包预检脚本收集机械可判候选（**候选不是结论**，仍须按硬约束表逐条复核）：

```bash
bash scripts/review-precheck.sh <目标路径...>        # 输出候选清单（退出 0）
bash scripts/review-precheck.sh --root . src/main/java
```

跨文件核对建议用以下检索补齐证据（优先 `rg`，无 rg 用等义 `grep -rn`）：

| 核对目标 | 检索示例 |
| --- | --- |
| 聚合根 / 事件 / 值对象注解 | `rg -n "@Data|@Builder|@EqualsAndHashCode" src/main/java` |
| domain 层基础设施导入 | `rg -n "import (org\\.springframework|org\\.apache\\.(ibatis|rocketmq|kafka)|java\\.net\\.http)" <domain目录>` |
| 事务注解位置 | `rg -n "@Transactional" src/main/java`（核对是否落在仓储 / 聚合 / 领域层） |
| 规则容器与注册表 | `rg -n "extends EntityRule|extends BrokenRuleRegistry|void init\\(|registerRules|INSTANCE" src/main/java` |
| 模板重复校验 / 抛异常 | `rg -n "satisfiesRule\\(|throwBrokenRule\\w*Exception\\(" <WriteService 目录>` |
| 订阅三要素与别名 | `rg -n "@DomainService\\(.*EVENT_SUBSCRIBER|IHandle<|registerSubscriber\\(" src/main/java` |
| 广播订阅者与注册 | `rg -n "extends AbstractBroadcastSubscriber|BroadcastSubscriber|registerSubscriber\\(" src/main/java` |
| 扇出根位次 / 保留别名 | `rg -n "registerFanoutRoot|registerSubscriber" <subscriber 目录>` |
| 应用服务注入类型 | `rg -n "(Projector|Reducer|Source|Client|IEventManager|Updater|WriteService|Repository)\\s+\\w+" <application 目录>` |
| 仓储实现与覆写方法 | `rg -n "extends Abstract\\w*Repository|void (save|insert|update|remove)\\(" src/main/java` |
| 多模块依赖方向 | `rg -n "<artifactId>.*-(domain|application|infrastructure|controller|bootstrap)</artifactId>" -g "pom.xml"` |
| 框架 API 符号核对 | `rg -o "import io\\.pragmatic\\.ddd\\.[A-Za-z0-9_.]+" src/main/java | sort -u`，逐项对照 `../kb/api-contract.md`（含 §16 不存在的符号） |
| 投影 / 条件 / Input 字段类型 | `rg -n "private\\s+[A-Z]\\w+\\s+\\w+;" <projection 与 input 目录>` |

> 检索结果只是证据定位；对每条命中的候选按步骤 2.1 的五态下结论，N/A / 待人工确认不得省略理由。

### 步骤 3：输出评审报告

**报告固定包含**：

1. **报告头**：评审对象与文件清单、评审范围依据（用户指定 / `git diff` / ② §8 / 仅已给文件）、证据模式（完整上下文 / 片段）、评审基准（`kb_version` + 消费坐标口径）、是否提供 ②③④。
2. **覆盖矩阵**：每条硬约束 / E 项 / 对账项一行 → 状态（五态之一）+ 证据（`文件:行号` 或文档节号）+ 修复建议 + 修复后需复核项；N/A 写理由；待人工确认写需补文件；已接受写判决条目。
3. **分类汇总**：
   - **阻断项（Blocking）**：违反硬约束（1~27 + E 系列）的**阻断部分**，且不属于存量降级、未被 ④ 判决接受；必须修复后重新评审。硬约束 20 的「init 初始化机制」子项、22 的「覆写模板方法」子项已降为提醒级（见下方「提醒级规则」），不计入阻断。
   - **建议项（Advisory）**：可改进但不阻断（如命名风格）；存量降级项；以及**提醒级项**（约束 20 的 init 初始化机制子项、约束 22 的覆写模板方法子项）。
   - **待人工确认项**：逐条列缺件 / 需确认问题。
   - **已接受判决**：命中 ④ 判决名单的条目（引用条目，不重议）。
4. **结论门槛**：
   - 任一 Blocking → **不通过**；
   - 无 Blocking 但存在待人工确认项 → **有条件通过（待人工确认 N 项，附需补文件）**；
   - 无 Blocking 且无待人工确认项（全量状态为通过 / N/A / 已接受）→ **合规通过**。仅当全量核对完成才可输出「合规通过」。

**报告骨架（固定 Markdown 模板）**：

```markdown
# 评审报告：<聚合 / 评审范围>

- 评审对象：<文件清单或目录>
- 评审范围依据：用户指定 / git diff / ② §8 / 仅已给文件
- 证据模式：完整上下文 / 片段
- 评审基准：KB v3.10（消费坐标 3.0.0）
- 设计文档：②③（有/无）｜④ accepted.md（有/无）
- 结论：合规通过 | 有条件通过（待人工确认 N 项） | 不通过（阻断 N 项）

## 覆盖矩阵

| 约束 / 对账项 | 状态 | 证据（文件:行号 / 文档节） | 修复建议 / 理由 / 缺件 / 判决条目 | 修复后复核项 |
| --- | --- | --- | --- | --- |
| 1 | 通过 / 违反 / N/A / 待人工确认 / 已接受 | ... | ... | ... |
| ...（覆盖 1~27 + E1~E4 + 对账项） | | | | |

## 阻断项（Blocking）

- [B1]（约束 X）`文件:行号` — 证据 — 修复建议 — 修复后复核项

## 建议项（Advisory）

- [A1] ...

## 待人工确认

- [P1]（约束 Y）缺 <文件 / 信息> — 需确认问题

## 已接受判决（④ accepted.md）

- [C1] <条目> — 约束 Z — 按判决不重议

## 未覆盖范围与假设

- ...

## 文档缺口 / 回流建议（仅提供 ②③ 时）

- ...
```

**存量降级规则（必须在报告写明判定依据）**：

- **降级范围仅限约束 15 与 E4**。只对**新建类 / 本轮新增类**判阻断；存量类包位置或投影字段类型不符 → 记建议项并标「待迁移」，不判阻断（位置/类型不符不破坏编译与运行语义，强制迁移会放大变更面）。
- 「新建 / 本轮新增类」判定依据（按优先级）：用户显式指定范围 > `git diff` 变更/新增文件 > ② §8 改动清单 > 无依据时全标「待人工确认（范围依据不足）」，不以猜测降级。
- 若 ④ 判决名单 `docs/design/aggregates/{agg}/accepted.md` 已登记该现状 → 标「已接受（按判决不重议）」，不判阻断，也不重复提迁移建议。

**提醒级规则（硬约束 20 / 22 的指定子项，恒不阻断）**：

- **约束 20 分两级判定**：**阻断部分** = 规则容器 / 注册表命名与结构（`{Agg}Rule extends EntityRule`、`{Agg}RuleRegistry extends BrokenRuleRegistry` 且 public + 私有构造 + INSTANCE）；**提醒部分** = 「全部不变量在覆写 `public void init()` 中 `addRule`、构造器调一次 `init()`、`init()` 不降为 `protected`、不另造私有 `registerRules()`」。
  - 命中「私有 `registerRules()` / 无 `public void init()` / 构造器未调 `init()`」→ 覆盖矩阵约束 20 行记「违反」但归**建议项（Advisory）**，标 `文件:行号` + 修复建议（「改由 `public void init()` 注册并在构造器调一次」），**不阻断、不影响结论门槛**。
  - 需在报告写明风险供人工判断：框架 `EntityRule.reset()` 会清空规则后调 `init()`，若规则注册在私有方法里，`reset()` 后规则集可能为空导致校验通过；构造后规则本身是齐全的，仅 `reset()` 场景受影响。
- **约束 22 分两级判定**：**阻断部分** = 仓储注入类型与两层结构（注入 `Abstract{Agg}Repository` 或可选端口、不注入基础设施实现、抽象基类 → 实现的两层继承）；**提醒部分** = 「只实现 `doInsert` / `doUpdate` / `doRemove`、不覆写 `save` / `insert` / `update` / `remove`」。
  - 覆写 `save()` / `insert()` / `update()` / `remove()` 绕过父类模板（典型：自行调 `triggerDataSyncHook()` 再 `doXxx()`）→ 覆盖矩阵约束 22 行记「违反」但归**建议项（Advisory）**，标 `文件:行号` + 修复建议（「改由 `AbstractRepository` 模板统一触发钩子」），**不阻断、不影响结论门槛**。
- 上述提醒级项均仍需写入报告「建议项（Advisory）」，供人工判断是否接受现状；但不得因这些项把结论判为「不通过」。
- 预检脚本 `review-precheck.sh` 对这些子项的命中输出仅为候选级别，复核时按本规则归建议项，不得升格为阻断。

### 步骤 4：边界声明（重要）

- 硬约束评审**只做框架约定合规**，不做业务逻辑正确性、性能、安全评审。
- 不修改用户代码；修复建议交回用户或 S4 重生成。
- ②③ 文档口径缺口 / 与代码冲突不在评审内自行裁定，写入报告「待人工确认 / 回流建议」，不改文档。
- 隔离角色模式下：评审产物写入临时区，**零写入**业务源码目录。

### 步骤 5：设计符合性对账（提供 ②③ 时执行）

未提供设计文档时跳过，并明说「未提供设计文档，仅做硬约束评审」。

| 对账项 | 基准 | 核对内容 |
| --- | --- | --- |
| 包布局与类清单 | ② §2.1 / §2.2 | 包结构、类清单与文档一致；无未登记新增/缺失类 |
| 操作码与充血方法 | ② §3.1 / §3.2 | 操作码常量数、code、字段名、充血方法签名与文档一致 |
| 规则 | ② §4.4 | 条数、消息码、激活条件、分组（A/B/C）、判定基准（组 C 是否读 `old`） |
| 事件 | ② §5.1 | 类名、载荷字段、即时 / 延迟；业务订阅与投影订阅边界清晰 |
| 应用层类与执行器选型 | ② §6.1–§6.5 | Input / Factory / Updater / Resolver 类齐备；执行器选型与文档一致 |
| 表、列与 Mapper | ② §7.1–§7.5 | 落列形态（A/B）、表与列、索引、生成列、resultMap/差量/CAS/删除片段与文档一致；不一致时**以实际库为准**并标待确认 |
| 值对象抽取决策 | ① §2.4 / ② §2.5 | 业务概念分组表与字段分组抽取决策表存在且覆盖全部多字段组、结论与理由齐全、两处结论一致；抽取值对象与 §2.1 / §2.2 / §7.1 登记一致；缺失或冲突记「待人工确认 / 回流建议」，不判阻断（代码级字段候选启发式检测不在本 Skill 范围） |
| 改动清单 | ② §8 | 逐行核对文件存在、动作（新增/改/删）与落地顺序；无未登记改动 |
| 查询映射 | ③ §2.1 | 每个 Q 逐行映射到方法 / 读源 / 全量投影 / 裁剪目标 / 条件族 |
| 读服务方法 | ③ §2.2 / §3.3 | 方法存在且签名可编译；两跳与分页/总数口径一致 |
| 投影与条件字段 | ③ §3.1 / §3.2 | 投影字段来源表、行投影、条件族、枚举降级与 E4 一致 |
| 读源结构与索引支撑 | ③ §4 | 副本标识 `REPLICA_ID`/`REPLICA_KEY`、索引 mapping、查询支撑对照、直读 SQL 与索引 |
| 物化与版本语义 | ③ §5 / §6 | 订阅别名与物化链路一致；`readVersion` 语义、对账与一致性兜底与文档一致 |

输出：符合 / 偏离 / 无法核对（缺文件或缺文档节，附文档节号 + 代码位置）。阻断级偏离与步骤 3 合并处理；无法核对项并入「待人工确认」；文档缺口（缺节、与代码冲突、与④判决冲突）登记为「回流建议 / 待人工确认」，不静默改文档口径。
若 ②③ 与 ④ 判决名单冲突（设计文档仍写旧口径、判决已接受现状）→ 标「待人工确认（文档与判决冲突）」，不以任何一方静默覆盖。

本节只能发现「写了但和文档不一样」；「文档本身就不对」不在本 Skill 职责内。值对象抽取决策项只核对文档覆盖性与一致性，**不做代码级字段候选启发式检测、不判断抽取结论对错、不判阻断**；建模结论有异议走回流建议交回设计阶段 / 用户确认。

### 步骤 6：复审闭环（复审模式）

输入上一轮报告或 Blocking 编号列表时执行；首次评审跳过。

1. **复核范围**：逐条复核上一轮 Blocking 的修复状态 + 受影响关联闭合项 + 上一轮待人工确认项。关联闭合示例：改了订阅注册 → 复查契约 / 实现 / 注册三要素；改了仓储 → 复查注入端口 / 落点 / 覆写方法；改了事件 → 复查载荷 / 构造 / 即时或延迟 / 订阅；改了规则容器 → 复查 `init()` / `addRule` / 组装配置。
2. **逐条状态**：每条原 Blocking 标 `resolved`（已修复）/ `unresolved`（未修复）/ `regressed`（回归）/ `new`（修复引入新问题）；新发现问题另起编号 `B{n+1}`；`unresolved` / `regressed` / `new`（阻断级）仍计阻断。
3. **交接排序**：修复建议按「契约 / 注册表命名与消息码 → 实现 → 装配 / 注册 → 配置」排序，标明交回 S4 / S5 / S3 或用户。
4. **输出**：报告头部写「复审基线：<上一轮报告编号 / 日期> + 原 Blocking 列表」；覆盖矩阵只重算受影响行并列出沿用行状态；结论沿用步骤 3 门槛（存在未修复 / 回归 / 新阻断 → 不通过；无阻断但有待确认 → 有条件通过；全部 resolved 且无待确认 → 合规通过）。

## 防幻觉

- 评审依据：`../kb/hard-constraints.md`（唯一红线基准，条数以卡为准，含 1~27 + E 系列）+ `../kb/api-contract.md`（符号权威）+ `../kb/bp/aggregate-structure.md`（包落点判据表）+ 步骤 1 路由表加载的对应 BP 卡；不引用框架不存在的约定。
- **阻断只按硬约束表的阻断部分判**；硬约束 20 的 init 初始化子项、22 的覆写模板子项已降为提醒级、不计阻断；bp 卡与判据表里更细的表述用于**给修复建议**，不额外升格为阻断项。
- 证据不足不得臆断为「通过」；跨文件结论必须有对应文件依据；④ 判决引用必须给出条目，不得凭空扩大「已接受」范围。
- `scripts/review-precheck.sh` 输出仅为候选，不得直接当阻断项或「通过」依据；须回查硬约束表与证据后定态。
- N/A 必须写理由；按需约束 19 无 `registerFanoutRoot` 才可判 N/A，不得以「没看到」代替核对。
- 拿不准某条约束是否适用 → 标记「待人工确认」，不臆断违规。

## 验收（本 Skill 清单）

- A3 逐条核对全量硬约束（1~27，含多模块约束 18 与按需约束 19）+ E 系列，覆盖矩阵无缺项；片段模式正确标记「待人工确认」并列出需补文件；零遗漏、零误判、零幻觉符号。
- 存量降级（仅 15、E4）、约束 20 init 初始化子项与 22 覆写模板子项的提醒级规则、④ 判决处理符合步骤 3 规则；私有 registerRules() / 无 public init()、覆写 save/insert/update/remove 只记建议项、不计阻断、不影响结论门槛；结论三分（合规通过 / 有条件通过 / 不通过）门槛正确；报告包含固定模板全部区块。
- 对账扩展（② §2–§8 / ③ §2–§6）在提供 ②③ 时逐项输出符合 / 偏离 / 无法核对；复审模式正确输出 resolved / unresolved / regressed / new。
- A6 已知违规代码对照「角色评审 vs Skill 评审」阻断项召回率一致（样例由项目/流水线自备；阶段 3 可选）。

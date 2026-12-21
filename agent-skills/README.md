# Pragmatic DDD · AI Skills 与知识包（v2.10 · KB v3.10）

> **使用说明看 [`USAGE.md`](./USAGE.md)**（我现在该用哪个、说句话会触发什么、四份文档怎么协作）。
> **安装到其他智能体看 [`INSTALL.md`](./INSTALL.md)**（目录依赖、三种安装方式、版本自检）。
> 本文件是目录与能力总览，面向维护者。

- [1. 这是什么](#1-这是什么)
- [2. 目录结构](#2-目录结构)
- [3. 能力总览（Skill / 引导 / 设计文档）](#3-能力总览skill--引导--设计文档)
- [4. 知识包（KB）使用纪律](#4-知识包kb使用纪律)
- [5. 验证方法](#5-验证方法)
- [6. 阶段 3 已完成项](#6-阶段-3-已完成项)
- [7. 后续可选增强](#7-后续可选增强)

## 1. 这是什么

本目录是一套「7 个 Skill + 1 个共享知识包（KB）+ 1 个隔离评审角色 + 1 个建模引导 + 校验/派生脚本」，以 `USAGE.md`、`INSTALL.md` 与包内 `kb/`、`ddd-*/SKILL.md` 为使用入口。

- `kb/`：共享知识包（派生自 `documentation/best-practices/`，单物理副本，所有 Skill 只读引用）。
- 顶层各 `ddd-*/`：按用户意图拆分的 Skill / 引导，每个目录一个 `SKILL.md`。
- `agents/ddd-reviewer.md`：隔离评审角色（只读、零写入）。
- `scripts/`：KB 漂移与评审清单校验（`verify-kb.sh`）+ 派生（`derive-kb.sh`）+ 评审候选预检（`review-precheck.sh`）+ 设计文档工作区（`design-doc-workspace.sh`）。

## 2. 目录结构

```text
agent-skills/
├── README.md                       ← 本文件（索引）
├── kb/                             ← 共享知识包
│   ├── README.md                   ← KB 索引与溯源
│   ├── _manifest.json              ← 派生清单（source_sha 已回填真实值）
│   ├── hard-constraints.md         ← 防跑偏硬约束（条数以该卡为准）+ 枚举出入参规则
│   ├── api-contract.md             ← 框架真实 API 契约（防幻觉）
│   └── bp/                         ← 36 篇 best-practice 派生卡（含 design-doc 七张 / projection-api / aggregate-identification / code-comment-specification / postgresql-config / multi-module-layout）
├── ddd-project-init/               ← S1 项目初始化
├── ddd-aggregate-scaffold/         ← S2 聚合骨架
├── ddd-infra-config/               ← S3 基础设施配置
├── ddd-aggregate-create/           ← S4 聚合创建（核心）
├── ddd-aggregate-extend/           ← S5 聚合扩展
├── ddd-projection-create/          ← S6 投影读模型创建
├── ddd-code-review/               ← S7 类合规评审（含预检脚本）
├── ddd-modeling-guide/            ← P2 聚合建模引导（长线）
│   ├── SKILL.md
│   └── templates/modeling-worksheet.md
├── ddd-design-doc/                ← D 设计文档产出（全新/加聚合/改聚合，出标准版本化文档）
│   └── SKILL.md
├── agents/ddd-reviewer.md          ← 隔离评审角色（只读、零写入）
├── scripts/                        ← verify-kb.sh（CI 卡口）+ derive-kb.sh + review-precheck.sh（评审预检）+ design-doc-workspace.sh
└── reference/best-practices/       ← 设计文档模板副本（随包只读，不写入目标工程）
```

## 3. 能力总览（Skill / 引导 / 设计文档）

| 入口 | 类型 | 触发意图 | 读哪些 KB |
| --- | --- | --- | --- |
| S1 `ddd-project-init` | 初始化 | 新建 DDD 工程 | aggregate-structure, hard-constraints |
| S2 `ddd-aggregate-scaffold` | 骨架 | 建聚合目录骨架 | aggregate-design, application-collaboration, hard-constraints(9) |
| S3 `ddd-infra-config` | 基础设施 | 配 MySQL/PostgreSQL/MQ/Outbox/ES/Redis/建表 | repository-design, aggregate-database-design, projection-design, event-subscriber-pattern, hard-constraints(9), mysql/postgresql/mybatis/outbox/rocketmq/kafka/elasticsearch/event-manager-config |
| S4 `ddd-aggregate-create` | 创建（核心） | 生成完整聚合 | 全部 bp + hard-constraints + api-contract |
| S5 `ddd-aggregate-extend` | 扩展 | 给聚合加操作/校验/订阅/子实体/投影源 | 对应 bp + hard-constraints |
| S6 `ddd-projection-create` | 投影 | 生成查询侧读模型 | projection-design, event-subscriber-pattern, enum-value(E3), hard-constraints |
| S7 `ddd-code-review` | 评审 | 评审代码合规 | hard-constraints + api-contract |
| P2 `ddd-modeling-guide` | 建模引导 | 聚合边界/聚合度怎么划（只引导，不出文档） | aggregate-design, aggregate-database-design, entity-design |
| D `ddd-design-doc` | 设计文档产出 | 一轮三件套（语义 → 写聚合 → 读投影，带 `-V{NN}`），落地即冻结；现状以代码为准 | design-doc-template（流程权威）/ semantics / write-template / read-template / prerequisites + aggregate-identification / aggregate-evolution-design |
| KB `ddd-kb-consult` | 咨询答疑 | 唯一咨询入口：怎么用 / 用哪个 → `USAGE.md`；为什么这么设计 → KB 卡（不产代码） | `USAGE.md` 或按问题路由到对应 bp + hard-constraints + api-contract |

**上游文档契约**（部署类 Skill 读哪份文档）

| Skill | 读哪份文档 | 无文档时 |
| --- | --- | --- |
| S1 项目初始化 | — | 产出前置条件清单空模板 |
| S2 聚合骨架 | ② §2.1 包布局 | 只建目录，不猜结构 |
| S3 基础设施 | ② §7 + **前置条件清单** | 未确认项不装配 |
| S4 聚合创建 | ② §2–§9（含 §3.1 操作 / §4.4 规则 / §7 DDL） | **不自行推导语义**，先跑 `ddd-design-doc` |
| S5 聚合扩展 | ① 增量 + ② §8 + 现有代码勘察 | 先按勘察清单读现有代码 |
| S6 投影创建 | ③ §2–§6 | **不自行设计读模型**，先跑 `ddd-design-doc` |
| S7 代码评审 | 代码 + 可选 ②③ | 只审硬约束，不做设计符合性对账 |

> 隔离角色 `agents/ddd-reviewer.md` 与 S7 同基准，区别在运行隔离（只读、零写入）。

## 4. 知识包（KB）使用纪律

1. **KB 是产物不是源**：卡从 `documentation/best-practices/` 派生；改框架约定 → 先改源文档，再重派生，**绝不反向改卡**。
2. **单物理副本，只读引用**：Skill 只声明「读哪几篇」，不各带一份拷贝。
3. **fail-fast**：Skill 找不到对应 KB 时停止生成并报告，禁止凭记忆续写。
4. **防幻觉**：KB 中出现的框架类/方法签名以 `kb/api-contract.md` 为唯一权威（含全限定 import + 精确方法签名）；拿不准先 Read 该卡，缺符号则向用户提问。
5. **溯源 + 漂移治理**：每张卡头部标「源文档 + 派生时间 + 框架版本」；`_manifest.json` 记真实 `source_sha`；`scripts/verify-kb.sh` 在源 hash 变化时标卡过期（CI 卡口）；`scripts/derive-kb.sh` 半自动回填 sha256。
6. **模板随包，不写入目标工程**：设计文档模板在 `reference/best-practices/`，Skill 以 `../reference/best-practices/…` 只读引用；目标工程只产出 `docs/design/` 下的设计文档，不复制任何模板文件（模板升级靠重新安装 / 重新打包）。

## 5. 验证方法

验收项：

- **A1 卡能命中**：给一句任务，AI 能否从 KB 路由表找到正确卡。
- **A2 代码一次编译通过**：按 KB + S4 生成代码，`mvn compile` 无错。
- **A3 硬约束未被违反 + 零幻觉符号**：逐条核对 `hard-constraints.md`。
- **A5 独立工程跑通**：框架仓库外新建独立 Maven 工程，跑通 S1→S3→S4→S6→S7 零阻断。
- **A6 角色有效**：已知违规代码对照「角色评审 vs Skill 评审」阻断项召回率，且角色产物目录零写入（`git status` 无改动）。

唯一硬标准：**零上下文的 AI 能否靠 KB 一次写对代码**。

## 6. 阶段 3 已完成项

| 项 | 交付 |
| --- | --- |
| `_manifest.json` 真实 sha | 38 张卡的 `source_sha` 与 `product_sha` 均已回填，无 TODO 残留 |
| CI 卡口 | `scripts/verify-kb.sh`：报 STALE（源变了）/ BROKEN（源或卡找不到）/ UNSEEDED（sha 未回填）/ PRODUCT DRIFT（卡被手改）/ CHECKLIST DRIFT（评审技能维度表与硬约束编号不一致），任一命中退出 1 |
| 派生脚本 | `scripts/derive-kb.sh`（转发 `verify-kb.sh --write` 回填双 sha；卡内容蒸馏仍由 AI + 人审完成，单一实现不漂移） |
| 隔离评审角色 | `agents/ddd-reviewer.md`（只读工具、零写入、同 S7 基准） |
| AGENTS.md 路由表 | 根 `AGENTS.md` 追加「AI Skills 路由（兜底）」段 |
| 建模引导 P2 | `ddd-modeling-guide/SKILL.md` + `templates/modeling-worksheet.md` |
| 设计文档产出 D | `ddd-design-doc/SKILL.md`（聚合识别 + 一轮三件套 + 落地冻结：语义定稿后出写聚合与读投影，落地后不再改；实现交 S4/S5） |

## 7. 后续可选增强

- **KB 完备性走查**：定期核对 `api-contract.md` 是否覆盖所有 Skill 会用到的框架符号。
- CI 接入：把 `verify-kb.sh` 挂到 PR 检查（源文档改 → 卡过期 → 阻断合并直至重派生）。
- 派生脚本增强：结构化剥离 + AI 语义裁剪 + 人审的端到端半自动流水线。
- 隔离角色接真实 Agent 运行时（如 CodeBuddy `agent`），验证零写入与召回率。

---

> **版本**：v2.10（KB v3.10：值对象抽取能力补齐 —— `value-object` 新增「何时抽成值对象」判据；① 语义文档 §2.4 值对象（业务概念分组）与 ② 写聚合文档 §2.5 字段分组与值对象抽取决策表双层落点；`ddd-modeling-guide` 新增值对象识别步骤、`ddd-design-doc` 验收 14 条、`ddd-code-review` 步骤 5 对账新增值对象抽取决策项（不阻断、不做代码级启发式候选检测）；重蒸馏 `bp.value-object` / `bp.design-doc-semantics` / `bp.design-doc-write-template`；36 张 bp 卡，共 38 张）
> **状态**：草稿，待按上方验收项走查
> **适用框架版本**：3.1.0-SNAPSHOT（KB 跟踪 main；Maven 消费坐标取已发布 3.0.0；开发版新增能力暂不收录；以 `kb/_manifest.json` 的 `framework_version` 为单一权威）

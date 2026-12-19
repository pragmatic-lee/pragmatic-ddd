# BP 卡：聚合写设计文档模板（写模型）

> 源：`documentation/best-practices/design-doc-write-template.md` · 派生时间：2026-12-19（事件值分级硬规则、枚举 `IEnumValue<T>`、规则容器 `public init()`、`sqlSessionTemplate.update`、§10.6 实施备注） · 框架版本：3.1.0-SNAPSHOT
> 流程权威：`bp.design-doc-template`（一轮四阶段、落地核对、冻结、回流矩阵、一致性校验）。

## 1. 定位

三件套中的第二份，把 ① 本轮的业务语义翻译成可实施的技术形态。

| 文档 | 性质 | 份数 | 结束方式 |
| --- | --- | --- | --- |
| ① 业务语义（`bp.design-doc-semantics`） | 契约 | 每轮一份 | 落地后冻结 |
| ② **写聚合（本卡）** | 契约 | 每轮一份 | 落地后冻结 |
| ③ 读投影（`bp.design-doc-read-template`） | 契约 | 每轮一份 | 落地后冻结 |

落盘：`docs/design/changes/active/{需求}/{agg}/aggregate-design-V{NN}.md`（需求交付后随目录移到 `changes/archive/`），统管横切（改动清单 / 测试 / 风险 / 实施备注）。

**启动条件**（缺一不落笔）：① 已标「已确认」且头部写了 `语义基线：semantics-V{M}.md`；三件套固定产出，无点单闸门（不适用时薄写）。头部另写代码基线与 `状态：草稿 / 待对齐 / 已确认 / 已落地`。

## 2. 固定 11 节骨架

| # | 章节 | 关键产物 |
| --- | --- | --- |
| 1 | 开始 | 生命周期 4 行表 / 职责一句 / 事实源边界 + 元素级追溯 / 本次类型（新建 / 加聚合 / 改聚合 / 纯技术） |
| 2 | 领域模型静态结构 | 包布局 / 类清单 / 聚合根（完整）/ 子实体 / 值对象与枚举 |
| 3 | 状态与操作设计 | 操作清单 / 操作注册表 / 允许矩阵 / 每维度一张迁移图 / 跨聚合一致性强度 |
| 4 | 业务规则设计 | 规则注册表 / 外部契约 / 容器（组 A/B/C 各 1 例）/ 覆盖对照 / 旧快照范围 |
| 5 | 领域事件设计 | 事件清单（含影响副本）/ 1 个骨架示例 / 数据同步事件 |
| 6 | 应用层设计 | Input / 工厂 / Updater / 写服务 / 规则装配 / 执行顺序 / 补偿 / 订阅登记 |
| 7 | 聚合持久化 | 7.1 落列形态决策（值对象 / 形态 A·B / 判据 / search 列）/ 7.2 表 / 7.3 DDL / 7.4 TypeHandler / 7.5 Mapper 四片段 / 7.6 约束 |
| 8 | 改动清单 | 步 / 改动 / 依赖 / 产出 / 可编译 / 配单测 |
| 9 | 测试清单 | 规则单测（按消息码）/ 夹具 / 行为 / 场景 / 仓储 |
| 10 | 对照、风险与回填 | 设计增量（纯技术 B5/B9）/ 待回流登记（业务口径 B1–B4、B6–B8、B10，标「已回 ① vN / 未回」）/ 业务待确认 / 框架签名 / 设计风险 / 实施备注（§10.6） |
| 11 | 附录 | 参考资料 / 与语义文档的对应 / 框架机制参考 |

条件子节不删、不重编号，正文写「本聚合不适用：{原因}」。

## 3. 关键硬约束

**领域模型**

- 聚合根 `@Getter` + `@Setter(PROTECTED)` + `@NoArgsConstructor(PROTECTED)`；禁 `@Data` / `@EqualsAndHashCode` / `@Builder`。
- 业务方法纯赋值，无 `if + throw`、无数据组装；先 `recordOperation` 后 `collectEvent`。
- ID 构造期已确定用即时事件（默认），未确定才用 `() -> buildEvent(this)`，并写明判定依据。
- 事件带聚合标识与订阅方判断所需的少量状态 / 属性值（判断直接用、不必回源），不带整份业务快照；写入用数据由订阅方回源取。
- 值对象 `extends ValueObject` + `equalityComponents()`；枚举 `implements IEnumValue<T, 自身>`（`T` 按 `bp/enum-value.md` 选型判据取 `Integer` 或 `String`）+ `of(T)`。
- **包布局必须符合 `bp/aggregate-structure.md` 落点判据表**（硬约束 15）：参数对象列 `domain/{agg}/param/`（不得列进 `model/`）、事件列 `event/`、值对象列 `model/valueobject/`、Input 列 `application/{agg}/input/`；类清单与包布局逐行对得上。

**规则**

- 规则容器 `{Agg}Rule extends EntityRule<{Agg}>`、注册表 `{Agg}RuleRegistry extends BrokenRuleRegistry`；规则在覆写的 `public void init()` 中 `addRule`（构造器主动调一次 `init()`；`reset()` 时也会重建）。
- 三组固定：A 全局（总是）、B 准入（`hasOperation(PLACE)`）、C 状态前置（`hasOperation(动作)`）。
- 组 C 全部读 `old`；容器 `requireOldEntity()=true`，`supplyOldEntity` 走本聚合仓储端口 `findById`。
- 覆盖对照列：编号 / 规则 / 消息码 / 组 / 激活条件 / 读取字段（写明 `old.x` 还是当前态）。

**应用层**

- 执行器选型必须有表：`CommandExecutor` / `OutboxCommandExecutor` / `CompensableCommandExecutor`，与工作单元工厂成对匹配。
- 一个工作单元只允许记一个操作；需两个操作的必须拆用例（主操作与回写分开）。
- 订阅登记只登记业务订阅；投影侧订阅归读文档。

**持久化**

- 表边界 = 聚合边界；主表有 `version` + 四审计列 + 软删列；子表不设 `version`；无物理外键。
- 子表差量**先 DELETE 后 INSERT**（合并 / 改数量产生同 id 先删后插）。
- `doUpdate` 用 `sqlSessionTemplate.update("{Agg}Mapper.update", aggregate)`，判 `affected == 0` 抛乐观锁异常；resultMap 映射 `entityDelete` 到软删列。

**对照与回填**

- 设计增量、语义缺口、业务待确认、框架签名、设计风险、实施备注六类集中在 §10。
- 框架签名只登记不臆造；归档前必须回填 §10.4 与 §10.6。

## 4. 代码形式比例

| 对象 | 给多少 |
| --- | --- |
| 聚合根 / 子实体 / DDL / 注册表 / 装配类 | 完整 |
| 值对象 / 枚举 / 事件 / Input | 1 个完整示例 + 表 |
| 规则容器 | 组 A/B/C 各 1 条示例 + 判定方法，其余按 §4.4 表展开 |
| 写服务 | 1–2 个方法 + 用例差异表 |
| Mapper | 固定 4 片段（resultMap / CAS / 差量 / 删除） |

判定法：不写实施者会写错，就写；只是懒得打，就不写。

## 5. 回流与一致性

发现上游缺东西时按 `bp.design-doc-template` §5 回流矩阵处理，本份只负责**登记**：

| 发现 | 去哪 |
| --- | --- |
| 业务口径（规则 / 动作 / 字段 / 事件载荷 / 状态） | 回 ① 定稿后再对齐；§10.2 记「已回 ① vN」 |
| 纯技术形态（表 / 索引 / TypeHandler / 执行顺序 / 常量） | 就地改；§10.1 记设计增量 |
| 实施备注 | §10.6，属代码不回流；同时做**规则挂载对账**（拿 §4.4 逐行核对代码 `addRule`） |

硬约束：① 出新稿后本份置「待对齐」；不得静默一致化；落地前 §10.2 不得有「未回」。

## 6. 自检要点（20 项，摘要）

生命周期四项齐 / 追溯覆盖全部元素 / 类清单与包布局一致 / **包落点符合判据表（参数对象在 `param/`）** / 无 `@Data` 与 `if+throw` / recordOperation 先于 collectEvent / 组 C 读 old 且逐条列改写操作 / 执行器选型覆盖全部用例 / 一工作单元一操作 / 差量先删后插 / DDL 三件套 / 测试按消息码 + 组 C 不激活回归 / §10 六小节无空格 / 前置条件已确认 / §7.1 形态逐值对象有结论且 A 型已获确认 / 无手写 `search_*`、生成列不入写语句、A 型全列同写。

## 7. 被读于

S3 `ddd-infra-config`、S4 `ddd-aggregate-create`、S5 `ddd-aggregate-extend`、S7 `ddd-code-review`、`ddd-design-doc`。

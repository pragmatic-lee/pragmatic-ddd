# BP 卡：分层多模块项目结构（multi-module-layout）

> 源：`documentation/best-practices/multi-module-layout.md` · 派生时间：2026-11-17 · 框架版本：2.1.0

## 1. 本质与定位

把四层分包从「包级约定」升级为「Maven 模块级物理隔离」：`domain` / `application` / `infrastructure` / `controller` 各一个 artifact，外加 `bootstrap` 装配模块。

- **本文只规定模块切分**。模块内的包骨架与类落点仍以 `bp/aggregate-structure.md` 落点判据表为唯一权威（本卡不复制）。
- 两条拆分轴不要混：**按限界上下文**（每模块独立根包）vs **按层**（全工程同一根包）。本卡只讲按层；两者叠加后「包首段推模块」失效。

## 2. 何时拆

| 该拆 | 不必拆 |
| --- | --- |
| 要求分层在**编译期**硬隔离 | 靠评审守分层即可 |
| 领域单测必须零 Spring 上下文 | 单测可带容器 |
| 各层独立版本 / `domain` 被第二个应用复用 | 单体一次发版 |
| 多人并行、模块归属清晰 | 1~2 人维护 |

判据不含代码量：收益是约束强度，不是代码体积。

## 3. 标准模块图与依赖矩阵（唯一权威）

```text
{app}/                        # parent：packaging=pom，只做 dependencyManagement + modules
├── {app}-domain/             # 聚合/实体/值对象/事件/规则/契约（零技术依赖）
├── {app}-application/        # Input/WriteService/ReadService/Factory/Updater/服务实现/订阅登记
├── {app}-infrastructure/     # Repository/投影实现/ACL 网关/配置 + mapper XML
├── {app}-controller/         # Controller + api/（Request/Response）
└── {app}-bootstrap/          # Application 主类 + application.properties（唯一可执行模块）
```

| 模块 | 允许依赖 | 禁止依赖 |
| --- | --- | --- |
| `{app}-domain` | `pragmatic-ddd-core`、Lombok(`provided`)、slf4j-api | Spring / MyBatis / MQ / ES·Redis 客户端 / 任何本方模块 |
| `{app}-application` | `{app}-domain`、core、`spring-context` | **`{app}-infrastructure`**、MyBatis / MQ / ES·Redis、`{app}-controller` |
| `{app}-infrastructure` | `{app}-domain`、core、`pragmatic-ddd-mybatis`、`pragmatic-ddd-rocketmq` 或 `-kafka`、`spring-context` | **`{app}-application`**、`{app}-controller` |
| `{app}-controller` | `{app}-application`、`{app}-domain`（只读投影类型）、`spring-web` | **`{app}-infrastructure`** |
| `{app}-bootstrap` | `{app}-controller`、`{app}-infrastructure` | 业务类、配置类 |

- **为什么必须有 bootstrap**：`application` 编不到 `infrastructure`，但运行期需要它的 Bean（仓储实现、投影源、ACL 网关）。只有横向模块能同时依赖两侧，故 bootstrap 是**结构性必需**。
- **白名单例外**：`controller → domain`（Projection 类型在领域层，转 Response 必须可见）；`bootstrap → controller + infrastructure`（唯一职责）。
- **bootstrap 只放**：主类、`application.properties`、可选启动期自检；**禁放**业务类与 `@Configuration`。

## 4. 模块 → 包映射（同根包）

| 包首段 | 模块 |
| --- | --- |
| `{root}.domain.*` | `{app}-domain` |
| `{root}.application.*` | `{app}-application` |
| `{root}.infrastructure.*` | `{app}-infrastructure` |
| `{root}.api.*` / `{root}.controller.*` | `{app}-controller` |
| 根包下仅 `Application` | `{app}-bootstrap` |

- 包名**不随模块名变**：同根包 + 层名作包首段 → 判据表不用改、迁移零 import 改动、评审可机械核对。
- **前提**：每层只能一个模块。再按类型细分（`persistent` / `dependency` 各一个模块）会让映射失效。
- 反例：每模块换独立根包（`com.acme.domain.*` / `com.acme.app.*`）——收益为零，代价是全部 import 与生成模板重写。

## 5. 构建与装配要点

| 项 | 做法 |
| --- | --- |
| 版本 | 框架依赖走 BOM 不写版本；模块间依赖同样不写版本（parent `dependencyManagement` + `${project.version}`） |
| Lombok | 每个使用模块各自 `provided` |
| 可执行插件 | `spring-boot-maven-plugin` 只在 `{app}-bootstrap` |
| 配置文件 | `application.properties` 只在 bootstrap；其他模块不得出现同名文件 |
| Mapper XML | `{app}-infrastructure/src/main/resources/mapper/{agg}/` |

跨 jar 五条（否则编译通过、启动失败）：

1. 同根包才能靠 `@SpringBootApplication` 默认扫描；换根包必须 `scanBasePackages`。
2. 每个 jar 自带 `META-INF/spring/...AutoConfiguration.imports`，不集中写在 bootstrap。
3. 跨 jar 的 `@ConditionalOnBean` 顺序依赖 `spring-autoconfigure-metadata.properties`；缺失会导致 Bean 偶发缺失。
4. Mapper XML 必须 `classpath*:`（`classpath:` 只命中首个 jar，infrastructure 的 XML 会静默漏加载）；框架固定 Mapper 同此。
5. TypeHandler 上下文仍全局唯一，装配收敛于单次 `registerInto`，不因多模块重复注册。

## 6. 落地顺序（先接口化，再拆 pom）

| 步骤 | 动作 | 验收 |
| --- | --- | --- |
| 1 依赖体检 | 应用层包内搜 `import .*\.infrastructure\.` | 待改造清单 |
| 2 接口化 | 注入类型换领域契约：`Abstract{Agg}Repository`（或项目自选的 `I{Agg}Repository` 端口）/ `I{Agg}{Store}Source` / `I{目标}Dependency` | 清单归零 |
| 3 拆 pom | parent + 5 子模块，按 §3 矩阵声明依赖 | `mvn validate` 通过 |
| 4 迁目录 | 按 §4 映射移动源码，包名不变 | `mvn compile` 通过 |
| 5 验依赖 | 查 application / controller 依赖树 | 无 `infrastructure`；bootstrap 可启动 |

- 第 2 步通常不改方法体：`IRepository` 已提供 `findById` / `existsById` / `currentVersion`。
- 实现类独有的方法：属写侧编排必需 → 提升为契约方法；否则说明应用层不该调它。

> 顺序不可颠倒：先拆 pom 会立刻暴露应用层对基础设施具体类的编译期依赖，返工不可避免。

## 7. 常见反模式

| 反模式 | 正确做法 |
| --- | --- |
| 拆了模块但 application 仍 `import` infrastructure | 先接口化，否则拆模块无意义 |
| bootstrap 塞工具类 / 配置类 | 只放主类与配置文件 |
| 每模块各一份 `application.properties` | 只在 bootstrap |
| 每个模块都配 `spring-boot-maven-plugin` | 只在 bootstrap |
| 每模块独立根包 | 同根包，层名作包首段 |
| infrastructure 再按类型拆模块 | 每层单模块 |
| `classpath:` 加载 Mapper XML | `classpath*:` |
| domain 引 `spring-context` | 用 core 提供的契约；技术依赖留外层 |

## 8. 被读于

S1 `ddd-project-init`（多模块形态）、S2 `ddd-aggregate-scaffold`（跨模块建骨架）、S4 `ddd-aggregate-create` / S5 `ddd-aggregate-extend`（模块 + 包双坐标）、S6 `ddd-projection-create`（契约在 domain、实现在 infrastructure）、S7 `ddd-code-review` / `ddd-reviewer`（硬约束 18）。

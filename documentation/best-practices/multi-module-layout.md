# 分层多模块项目结构

> 本文说明如何把四层分包从「包级约定」升级为「Maven 模块级物理隔离」：`domain` / `application` / `infrastructure` / `controller` 各成一个 artifact，另加一个 `bootstrap` 装配模块。
> **本文只规定模块切分**；模块内部的包骨架与类落点仍以 [聚合目录落地骨架](./aggregate-structure.md) 为唯一权威（落点判据表不在此复制）。两者正交，叠加使用。

## 1. 先分清两条拆分轴

| 拆分轴 | 切法 | 模块根包 | 典型场景 |
| --- | --- | --- | --- |
| 按限界上下文 | 每个上下文一个模块，模块内再四层分包 | 每模块**独立**根包 | 多业务域、独立发布、团队边界清晰 |
| **按层（本文）** | 每层一个模块，模块内再按聚合分包 | 全工程**同一个**根包 | 单体业务系统要在编译期守住分层 |

- 本文只讲「按层」。选它意味着：分层的约束从「靠人看 import」变成「靠 Maven 编译」。
- 两条轴可以叠加（上下文模块内再按层拆），但叠加后**包首段推不出模块**，本文 §4 的映射规则只对「每层单模块」成立。

## 2. 什么时候值得拆

| 维度 | 该拆 | 不必拆 |
| --- | --- | --- |
| 主要动机 | 分层要在编译期硬隔离，不服就只能改 pom | 只想「看起来分层」，实际靠评审守 |
| 领域层测试 | 要求领域单测**完全不启动 Spring** | 领域单测可以带容器 |
| 发布节奏 | 各层独立版本 / 独立复用（如 domain 被第二个应用复用） | 单体一次发版 |
| 团队 | 多人并行，模块归属清晰 | 1~2 人维护 |
| 成本承受 | 能接受 N 个 pom 与跨模块改动 | 改一个功能只想动一处 |

判据不含「代码量」：模块拆分的收益是**约束强度**，不是代码体积。

## 3. 标准模块图与依赖矩阵（唯一权威）

```text
{app}/
├── pom.xml                      # parent：packaging=pom，只做 dependencyManagement 与 modules
├── {app}-domain/                # 领域层：聚合/实体/值对象/事件/规则/契约（零技术依赖）
├── {app}-application/           # 应用层：Input/WriteService/ReadService/Factory/Updater/服务实现/订阅登记
├── {app}-infrastructure/        # 基础设施层：Repository/投影实现/ACL 网关/配置
├── {app}-controller/            # 用户接口层：Controller + api/（Request/Response）
└── {app}-bootstrap/             # 装配：Application 主类 + application.properties（唯一可执行模块）
```

**依赖矩阵**（本节是模块依赖方向的唯一权威；其他文档只允许指向，不得复制）：

| 模块 | 允许依赖 | 禁止依赖 |
| --- | --- | --- |
| `{app}-domain` | `pragmatic-ddd-core`；Lombok(`provided`)；slf4j-api | Spring / MyBatis / MQ / ES·Redis 客户端 / 任何本方模块 |
| `{app}-application` | `{app}-domain`、`pragmatic-ddd-core`、`spring-context`（`@Service` / `@Configuration` 注解） | **`{app}-infrastructure`**、MyBatis / MQ / ES·Redis 客户端、`{app}-controller` |
| `{app}-infrastructure` | `{app}-domain`、`pragmatic-ddd-core`、`pragmatic-ddd-mybatis`、`pragmatic-ddd-rocketmq` 或 `-kafka`、`spring-context` | **`{app}-application`**、`{app}-controller` |
| `{app}-controller` | `{app}-application`、`{app}-domain`（只读投影类型）、`spring-web` | **`{app}-infrastructure`** |
| `{app}-bootstrap` | `{app}-controller`、`{app}-infrastructure` | 业务类、配置类、任何 `{app}-*` 之外的业务依赖 |

三条判定说明：

1. **为什么必须有 bootstrap**：`application` 编不到 `infrastructure`，而运行期需要 `infrastructure` 的 Bean（Repository 实现、投影源、ACL 网关）进入容器。只有横向模块能同时依赖两侧，故 bootstrap 是分层多模块的**结构性必需**，不是可选项。
2. **两条白名单例外**（不属于违规）：
   - `controller` → `domain`：`ReadService` 返回的 Projection 类型定义在领域层，Controller 转 Response 必须可见。
   - `bootstrap` → `controller` + `infrastructure`：这就是它的唯一职责。
3. **bootstrap 是唯一可执行模块**：`spring-boot-maven-plugin` 只在此启用；bootstrap 内只允许 `Application` 主类、`application.properties`、可选的启动期自检测试（如依赖方向的 ArchUnit 断言），**不得出现业务类或 `@Configuration` 配置类**——否则它会变成第二个「随便放东西」的口袋。

## 4. 模块与包的映射（同根包规则）

模块只做**物理**切分，包名不随模块名变化：全工程共用同一个根包，层名仍是包的第一级。

| 包首段（FQCN） | 所属模块 |
| --- | --- |
| `{root}.domain.*` | `{app}-domain` |
| `{root}.application.*` | `{app}-application` |
| `{root}.infrastructure.*` | `{app}-infrastructure` |
| `{root}.api.*`、`{root}.controller.*` | `{app}-controller` |
| （根包下仅 `Application` 主类） | `{app}-bootstrap` |

例如根包 `com.acme.order` 时：`com.acme.order.domain.order.model.Order` 属于 `order-domain`。

- **为什么同名包而不是每模块加包后缀**：包首段 → 模块一一映射后，[落点判据表](./aggregate-structure.md)一个字段都不用改，已有代码迁移零 import 改动，评审仍可机械核对。
- **前提条件**：每层只能有**一个**模块。若把 `infrastructure` 再拆成 `persistent` / `dependency` 两个模块，包首段推不出模块，本条失效。
- **反例**：每模块改根包（`com.acme.domain.order.*` / `com.acme.app.order.*`）——收益为零，却要重写全部 import、判据表与生成模板。

## 5. 构建配置要点

| 项 | 做法 |
| --- | --- |
| parent | `packaging=pom`；`<modules>` 列 5 个子模块；`<dependencyManagement>` 里 `import` 框架 BOM（`com.pragmatic-ddd:pragmatic-ddd-bom`），并为 5 个本方模块声明 `${project.version}` |
| 子模块依赖 | 框架依赖不写版本（BOM 管）；**模块间依赖也不写版本**（parent 的 dependencyManagement 管） |
| Lombok | 每个用到 Lombok 的模块各自声明 `provided`，父 pom 统一版本 |
| 可执行插件 | `spring-boot-maven-plugin` 只在 `{app}-bootstrap` 启用；其余模块不得配置 repackage |
| 配置文件 | `application.properties` 只放 `{app}-bootstrap/src/main/resources`；其他模块**不得**出现同名文件（避免多份配置互相覆盖） |
| Mapper XML | 归属 `{app}-infrastructure/src/main/resources/mapper/{agg}/` |

## 6. 跨 jar 的运行期装配契约

模块变成 jar 后，以下五条必须显式满足，否则「编译通过、启动失败」：

1. **同根包才能靠默认扫描**：`@SpringBootApplication` 在主类所在根包下扫描；同根包规则（§4）天然覆盖 controller 与 infrastructure。一旦某模块换了根包，必须显式 `scanBasePackages`。
2. **每个 jar 自带自动配置**：在 jar 内提供 `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`；不要把全部自动配置集中写在 bootstrap。
3. **跨 jar 的 `@ConditionalOnBean` 顺序**：条件装配的评估顺序依赖 `spring-autoconfigure-metadata.properties`；缺失时顺序不稳定，会出现「Bean 偶发缺失」。已踩过的坑，必须随自动配置类一并提供。
4. **Mapper XML 必须 `classpath*:`**：`classpath:` 只命中首个 jar，`{app}-infrastructure` jar 内的 XML 会静默漏加载。框架自带 Mapper 同样在 jar 内，配置保持一致：`classpath*:mapper/**/*.xml` 与 `classpath*:io/pragmatic/ddd/mybatis/**/*.xml`。
5. **TypeHandler 上下文仍全局唯一**：声明/装配分离后，聚合侧 TypeHandler 声明随 infrastructure jar 进入 classpath，装配仍收敛于单次 `registerInto`，不得因多模块各注册一次。

## 7. 落地顺序：先接口化，再拆 pom

顺序反了必然返工——拆完 pom 会立刻暴露应用层对基础设施具体类的编译期依赖。

| 步骤 | 动作 | 验收 |
| --- | --- | --- |
| 1 依赖体检 | 在应用层包内搜 `import .*\.infrastructure\.` | 得到待改造清单 |
| 2 接口化 | 注入类型从实现类换为领域契约：仓储换 `Abstract{Agg}Repository`（或项目自选的 `I{Agg}Repository` 端口）、投影源换 `I{Agg}{Store}Source`、网关换 `I{目标}Dependency` | 清单归零 |
| 3 拆 pom | 建 parent + 5 个子模块，按 §3 矩阵声明依赖 | `mvn validate` 通过 |
| 4 迁目录 | 按 §4 映射把源码目录移入对应模块，包名不变 | `mvn -q compile` 通过 |
| 5 验依赖 | 查 application / controller 的依赖树 | 树中无 `infrastructure`；bootstrap 可启动 |

- 第 2 步通常不需要改方法体：`IRepository` 基接口已提供 `findById` / `existsById` / `currentVersion`，仓储实现类上的这些方法在接口上同样可得。
- 第 2 步若遇到「实现类独有、契约没有」的方法，先判断它是否属于写侧编排必需；属于则提升为契约方法，不属于则说明应用层不该调用它。

## 8. 与硬约束的关系

- 硬约束 9（领域零基础设施依赖）在分层多模块下升级为**双检**：源码无 Spring / MyBatis / MQ 导入，且 `{app}-domain` 的 pom 无对应依赖。单模块工程只做源码级检查。
- 模块依赖方向本身是硬约束 18，判定依据是本卡 §3 矩阵，判法是读各模块 pom（含 parent 继承），不看包名。

## 9. 常见反模式

| 反模式 | 正确做法 |
| --- | --- |
| 拆了模块，但 application 仍 `import` infrastructure 实现类 | 先接口化（§7 第 2 步），否则拆模块没有意义 |
| 把 bootstrap 当「工具类收集站」 | bootstrap 只放主类 + 配置文件 |
| 每模块各写一份 `application.properties` | 只在 bootstrap 保留一份 |
| 每个模块都配 `spring-boot-maven-plugin` | 只在 bootstrap 启用 |
| 每模块换独立根包 | 全工程同一根包，层名作包首段 |
| infrastructure 再按类型拆成多个模块 | 每层单模块，否则包首段 → 模块映射失效 |
| 用 `classpath:` 加载 Mapper XML | 用 `classpath*:` 跨 jar 扫描 |
| 领域模块为图方便引入 `spring-context` | 契约与注解用框架 core 提供的类型；技术注解留在外层 |

## 10. 参考

- 模块内包骨架与类落点：[聚合目录落地骨架](./aggregate-structure.md)
- 四层职责与依赖方向：[推荐项目结构](../getting-started/project-structure.md)
- 持久化与 Mapper 装配：[MyBatis 配置设计原则](./mybatis-config.md)

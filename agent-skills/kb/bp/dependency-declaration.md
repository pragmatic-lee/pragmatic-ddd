# BP 卡：外部依赖声明落地模式（dependency-declaration）

> 源：`documentation/best-practices/dependency-declaration.md` · 派生时间：2026-12-19（实现按目标落位、实现内容边界、读聚合三类场景、直注 vs 端口判别） · 框架版本：3.1.0-SNAPSHOT

## 1. 本质与定位

外部依赖声明（`io.pragmatic.ddd.dependency`）是**领域层元数据声明**：描述「本聚合依赖了哪个外部目标」，不负责远程调用。与 `@DomainService` 对称——一个声明「需要什么能力」，一个声明「依赖什么外部聚合/系统」。

- 真正调用/协议转换/异常分类由**防腐适配器（ACL）**实现：跨应用边界放基础设施层；同应用内另一个聚合放应用层（见 §3 落位决策）。**不要因为 ACL 在基础设施层，就认为所有 `IDependency` 实现都放基础设施层。**
- 声明即血缘：即便运行期不强制校验，声明仍是架构可视化/依赖分析唯一来源（先定义后实现，目标未就绪先声明端口+打桩）。
- 实现内容要薄：只做简单封装与转发，不含业务计算、领域规则判断与复杂编排。

| 维度 | 外部依赖声明（领域层） | 防腐适配器（基础设施层） |
| --- | --- | --- |
| 形态 | `@ExternalDependency` + `IDependency` 接口 | `@Component` 实现领域端口 |
| 职责 | 声明「依赖了什么」 | 封装「怎么调用外部」 |
| 远程调用 | 否 | 是 |

## 2. 命名与包结构

```text
domain/{agg}/dependency/             I{目标}Dependency（继承 IDependency，标 @ExternalDependency）
infrastructure/dependency/{agg}/     跨应用边界依赖实现（{目标}GatewayAdapter 等）
application/{agg}/dependency/        同应用内其他聚合依赖实现（{目标}DependencyAdapter 等）
```

| 元素 | 格式 | 示例 |
| --- | --- | --- |
| 依赖声明接口 | `I{目标}Dependency`（继承 `IDependency`，标 `@ExternalDependency`） | `IUserDependency` |
| 外部系统依赖接口 | `I{目标系统}ClientDependency`（`type=EXTERNAL_SYSTEM`） | `IPaymentGatewayDependency` |
| `targetName` | 小写下划线/连字符，全局唯一，与适配器一致 | `user` / `payment-gateway` |
| 跨应用边界依赖实现 | `{目标}GatewayAdapter`/`{目标}ClientAdapter`（`@Component`，基础设施层） | `UserGatewayAdapter` |
| 同应用内聚合依赖实现 | `{目标}DependencyAdapter`（`@Component`，应用层，桥接另一聚合的应用服务） | `UserDependencyAdapter` |

## 3. 落地方式（核心）

**实现落位决策（写什么、放在哪）**

- **内容边界**：实现类只做简单封装与转发，不含业务计算、领域规则判断与复杂编排；业务逻辑归调用方（应用服务/充血方法）或 ACL 响应转换环节。
- **落位按依赖目标选层**：

| 依赖目标 | 实现位置 | 原因 |
| --- | --- | --- |
| 跨出本应用边界（外部系统 / 第三方 API、微服务远程 API、中间件能力如发 MQ、定时任务、缓存/搜索/对象存储） | 基础设施层 `infrastructure/dependency/{agg}/`（共享 `shared/`） | 只依赖领域层 `IDependency` 契约，符合依赖倒置，依赖方向由外向内 |
| 同一应用内的另一个聚合 | 应用层 `application/{agg}/dependency/`（`{目标}DependencyAdapter`，桥接对方应用服务） | 放基础设施层会迫使基础设施层反向依赖应用层、破坏包依赖结构 |

- **不属于 `IDependency`**：写数据库 / 读写自身存储由**仓储**承载；数据异构到 ES 由**投影 / 投影器**承载——已有专门抽象，不走 `IDependency`。
- **读另一个聚合的数据：按用途选路**

| 场景 | 走法 |
| --- | --- |
| 写侧业务逻辑要另一个聚合的数据做决策（如按用户等级算折扣） | `IDependency` 端口，方法返回领域值 |
| 规则校验要查另一个聚合（如校验下单资格） | `IDomainService` 契约（`BUSINESS_RULE` 类），应用层实现，规则容器只持接口引用 |
| 查询展示要合并另一个聚合的数据 | 投影 / 读源；JOIN 其他聚合业务表默认不允许，确需时用独立根接口 `I{Agg}ViewProjection` |

- **「直注组件」还是「走 `IDependency`」判别主线**：看**本用例中对方聚合是否要被写（改状态）**——**要写且同一事务** → 工作单元直注（本服务直接注入对方仓储/Factory/Updater/规则，统一 `register` + `commit`）；**不写、只取数据/能力** → 走端口（写侧决策→`IDependency`；规则校验→`IDomainService`；查询展示→投影读源）。只读却直接注入对方仓储不是不行，但会丢掉依赖声明（架构血缘）与解耦边界，约定只读一律走端口。对照：支付订单+扣减库存→工作单元直注；下单按用户等级算折扣→`IUserDependency`；规则校验下单资格→`IDomainService`；销售单推采购单（只读销售单）→`ISalesOrderDependency`。

1. **领域层声明**：`domain/{agg}/dependency/` 下接口 `extends IDependency` + `@ExternalDependency(targetName="User", type=DependencyType.AGGREGATE, description="...")`；`targetName` 必填全局唯一，`type` 默认 `AGGREGATE`，跨系统显式 `EXTERNAL_SYSTEM`。
2. **实现**：跨应用边界 → `infrastructure/dependency/{agg}/` 下 `@Component implements I{目标}Dependency`（ACL，封装调用）；同应用内聚合 → `application/{agg}/dependency/` 下 `@Component` 的 `{目标}DependencyAdapter`（桥接对方应用服务）；目标未就绪先打桩。
3. **应用层消费**：服务/事件订阅者构造注入端口消费；**领域模型不感知远程调用**。
4. **写外部+幂等**：声明端口后适配器继承 `AbstractIdempotentWriteGateway<P,R,ExtReq,ExtResp,K>`，以 `bizId`（业务幂等键）先查后写：
   ```java
   @Component
   public class UserPointsDependencyAdapter
       extends AbstractIdempotentWriteGateway<IncreasePointsCommand, Void, PointsRequest, PointsResponse, String>
       implements IUserPointsDependency {
       @Override public void increasePoints(IncreasePointsCommand command) { write(command); }
       @Override protected String uniqueKey(IncreasePointsCommand p) { return p.bizId(); }
       // toExternalRequest / doWrite / queryByKey 等钩子封装真实调用
   }
   ```
5. **外部返回值转换后可入领域**：ACL `toDomainResult` 转为领域值（基本类型/String/值对象/枚举）后，可作为聚合字段随本聚合事务落库；单值标识符用 `String`/基本类型，复合结构才用值对象。

## 4. 关键机制与避坑

- `targetName` 必填、全局唯一，须与适配器指向的外部目标一致（血缘可视化关联）。
- 运行期不强制校验：声明未实现/不可用不报错；端口注入缺失由容器负责。
- 仅标记「依赖了什么」：远程调用/协议转换/异常分类归 ACL，禁塞进依赖接口。
- 接口以 `I` 开头、继承 `IDependency`，供架构扫描识别。
- 消费在应用层：外部调用经订阅者/应用服务触发，**不进本聚合 DB 事务**，避免外部不可用致本地事务回滚风暴。
- 被禁入领域的是**外部契约对象**（对方 Response/DTO），不是数据本身；转换后领域值可入聚合。
- **实现内容只做封装转发**：实现类不含业务计算、领域规则与复杂编排，业务逻辑归调用方或 ACL 转换环节。
- **实现位置按依赖目标选**：跨应用边界→基础设施层；同应用内聚合→应用层；写库归仓储、ES 异构归投影，不走 `IDependency`。
- **读聚合数据按用途选路**：写侧决策用 `IDependency`，规则校验用 `IDomainService`（`BUSINESS_RULE`），查询展示用投影读源（跨表 JOIN 时才用 `I{Agg}ViewProjection`）。

> ⚠️ `targetName` 不一致是高频坑：声明与实现用同一全局唯一 `targetName`。

## 5. 常见反模式

| 反模式 | 正确做法 |
| --- | --- |
| 领域层直接写 HTTP/RPC | 定义 `I{目标}Dependency` + 基础设施 ACL |
| 外部 Response/DTO 直接作聚合字段 | ACL `toDomainResult` 转领域值后再入聚合 |
| `targetName` 与适配器目标不一致 | 声明与实现同一全局唯一 `targetName` |
| 把 `@ExternalDependency` 当运行时可用性保证 | 端口注入缺失由容器负责，声明只管血缘 |
| 调用/异常分类写进依赖接口 | 接口只定义签名，实现侧封装转换 |
| 只写 ACL 不声明 | 先定义端口再实现适配器 |
| 一个接口塞多个目标 | 一目标一端口（一接口一职责） |
| 写外部不幂等 | 继承 `AbstractIdempotentWriteGateway`，以 `bizId` 先查后写 |
| 把业务计算/领域规则写进依赖实现 | 实现只做封装转发，业务逻辑归调用方或 ACL 转换环节 |
| 把同应用内聚合依赖的实现放基础设施层 | 放应用层，由应用层桥接转发 |
| 用 `IDependency` 表达写库 / ES 异构 | 写库用仓储、ES 异构用投影 |

## 6. 被读于

S5 `ddd-aggregate-extend`、S7 `ddd-code-review`、咨询。

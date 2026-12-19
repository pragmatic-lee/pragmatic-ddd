# 快速开始

> 5 分钟跑通你的第一个 Pragmatic DDD 聚合根。

## 0. 从源码安装（可选）

> `pragmatic-ddd` 已发布到 Maven 中央仓库，**通常不需要本节** —— 直接按 [§1 引入依赖](#1-引入依赖) 从中央仓库拉取即可。
> 仅当你要基于源码二次开发、或使用尚未发布的版本时，才需要按本节从源码安装。

**① 下载源代码**：从仓库克隆 / 下载 `pragmatic-ddd` 源码到本地。

**② 打包并本地安装**：进入工程根目录（含 `install-local.sh`），执行：

```bash
./install-local.sh          # 全量打包并安装 7 个框架模块到本地 ~/.m2 仓库
```

- 脚本内部执行 `mvn -f pom.xml install`，等价于「源码 package 打包 + install 到本地仓库」；
- 默认跳过单元测试执行（`-DskipTests`），避免测试依赖外部环境导致安装失败；
- 若本机无 `~/.m2` 之外的特别配置，安装完成后可用 `mvn -v` 确认环境，再验证本地仓库：

```bash
# 验证是否已安装成功（应能看到 com/pragmatic-ddd 相关坐标）
ls ~/.m2/repository/com/pragmatic-ddd/pragmatic-ddd-core/2.2.0/
```

> 该脚本还支持选择性安装与连带示例构建，详见仓库根目录 `install-local.sh` 头部注释，或查看 [从源码安装说明](../../README.md#从源码安装可选)。

## 1. 引入依赖

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>com.pragmatic-ddd</groupId>
            <artifactId>pragmatic-ddd-bom</artifactId>
            <version>2.2.0</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <dependency>
        <groupId>com.pragmatic-ddd</groupId>
        <artifactId>pragmatic-ddd-core</artifactId>
    </dependency>
</dependencies>
```

::: tip Spring Boot 项目：把胶水交给 Starter
若你的项目是 Spring Boot 3.2.x+，可额外引入 `com.pragmatic-ddd:pragmatic-ddd-spring-boot`，事务抽象、配置源、事件总线、Outbox 链路、号段 ID 与「就绪后启动」将由自动装配就位，本文后续的 Bean 装配可整体省去；但聚合与领域侧的 Bean 仍需自己提供（主题路由 `ITopicResolver`、聚合 `TypeHandlerDeclaration`、订阅者注册）。详见 [Spring Boot Starter 集成](/integration/spring-boot)。
:::

## 2. 定义聚合根

```java
import io.pragmatic.ddd.base.*;
import io.pragmatic.ddd.operation.OperationRegistry;

public class Order extends AggregateRoot<Long> {

    private String customerName;
    private long amount;
    private String status;            // 示例为简化用 String；正式建模用 IEnumValue 枚举值对象（见 enum-value.md）

    public Order(Long id, String customerName, long amount) {
        this.setEntityId(id);
        this.customerName = customerName;
        this.amount = amount;
        this.status = "CREATED";
        this.markNew();       // 标记为新建，仓储据此走 insert
        this.markCreated();   // 填充审计时间
    }

    // 业务方法
    public void cancel() {
        this.status = "CANCELLED";
        this.markModified();
        this.recordOperation(OrderOperationRegistry.CANCEL);   // 先记录操作
        this.collectEvent(new OrderCancelledEvent(String.valueOf(this.getEntityId())));
        // 版本由 collectEvent 内部回填（getNewVersion()），业务方法不要手动调用
    }

    // --- 框架要求的两个抽象方法 ---

    @Override
    protected BrokenRuleRegistry brokenRuleRegistry() {
        return OrderRuleRegistry.INSTANCE;
    }

    @Override
    protected OperationRegistry operationRegistry() {
        return OrderOperationRegistry.INSTANCE;
    }

    // getter 省略
    public long getAmount() { return amount; }
    public String getStatus() { return status; }
}
```

本例启用了操作体系，需补一张操作注册表（业务方法 `recordOperation` 与事件 `operationCode` 的来源）：

```java
public class OrderOperationRegistry extends OperationRegistry {
    public static final OrderOperationRegistry INSTANCE = new OrderOperationRegistry();

    public static final EntityOperation CANCEL = EntityOperation.of("CANCEL", "取消订单");

    private OrderOperationRegistry() {
    }
}
```

> 若暂不需要操作体系，可让 `operationRegistry()` 返回 `null`，并去掉业务方法里的 `recordOperation`——但这样事件的 `operationCode` 为 null、无法按操作激活规则（详见 [操作注册表设计](../best-practices/operation-registry-design.md)）。

## 3. 定义规则

```java
// 3.1 消息码注册表（注意：必须是 public）
public class OrderRuleRegistry extends BrokenRuleRegistry {

    public static final MessageCode AMOUNT_POSITIVE =
            MessageCode.of("ORDER_AMOUNT_POSITIVE", "订单金额必须大于0");

    public static final OrderRuleRegistry INSTANCE = new OrderRuleRegistry();
}

// 3.2 规则容器
public class OrderRule extends EntityRule<Order> {

    public OrderRule() {
        super(true); // failFast=true
        init();
    }

    @Override
    public void init() {                       // 框架钩子，必须 public（reset() 会调用）
        addRule((order, old) ->
                        order.getAmount() > 0 ? RuleCheckResult.pass()
                                              : RuleCheckResult.fail(),
                OrderRuleRegistry.AMOUNT_POSITIVE);
    }
}
```

## 4. 定义领域事件

```java
import io.pragmatic.ddd.event.BaseDomainEvent;

public class OrderCancelledEvent extends BaseDomainEvent {

    public OrderCancelledEvent(String entityId) {
        super(entityId);  // 自动生成 eventId + 时间戳
    }
}
```

## 5. 定义仓储

```java
// 仓储分三层：领域层端口（注入用）→ 领域层抽象基类（触发钩子）→ 基础设施层实现
public interface IOrderRepository extends IRepository<Long, Order> {
}

// 领域层抽象基类：统一触发 triggerDataSyncHook，子类只写 doXxx
public abstract class AbstractOrderRepository extends AbstractRepository<Long, Order>
        implements IOrderRepository {
}

// 基础设施层实现：不要直接 implements IRepository 覆写 insert/update
public class OrderRepository extends AbstractOrderRepository {

    @Override
    protected void doInsert(Order order) { /* INSERT ... */ }

    @Override
    protected void doUpdate(Order order) { /* UPDATE ... WHERE version = oldVersion */ }

    @Override
    protected void doRemove(Order order) { /* DELETE ... */ }

    @Override
    public Order findById(Long id) { /* SELECT ... */ return null; }
}
```

> `IRepository.save()`（新增 / 更新 / 删除路由）、`existsById`、`currentVersion` 是默认方法；**必须实现** `findById`，并通过 `doInsert` / `doUpdate` / `doRemove` 实现真实落库（不要覆写 `insert` / `update` / `remove` / `save`，否则绕过 `triggerDataSyncHook` 导致副本无事件）。应用层注入领域端口 `IOrderRepository`，不注入实现类 `OrderRepository`。详见 [仓储写操作](../core/repository-write.md)、[仓储设计原则](../best-practices/repository-design.md)。

## 6. 执行命令

```java
// 1. 构建聚合根
Order order = new Order(1L, "张三", 100);

// 2. 构建命令执行器（需要 IEventManager + 事务抽象，这里用本地实现示意）
IEventManager eventManager = new ThreadPoolEventManager(LocalEventManagerConfig.defaultConfig());
eventManager.start();

// 事务抽象：把聚合落库绑定到数据库事务，单聚合多表整体原子
// 注意：SpringTransactionOperations 位于 pragmatic-ddd-spring-boot 模块，由 Spring 容器提供
// （platformTransactionManager 即 Spring 的 PlatformTransactionManager Bean）。
// 仅用 core 的非 Spring 场景需自行实现 TransactionOperations（core 只有 SPI）；
// 或引入 starter 让自动装配就位（见 §1 tip）。
TransactionOperations txOps = new SpringTransactionOperations(platformTransactionManager);

CommandExecutor executor = new CommandExecutor(eventManager, txOps);
IOrderRepository repository = new OrderRepository();   // 注入领域端口，不注入基础设施实现
OrderRule rule = new OrderRule();

// 3. 执行：领域逻辑 → 规则校验 → 同事务落库 → 提交后发布事件 → 清空
Order result = executor.execute(order, rule, repository, Order::cancel);

// 4. 关闭
eventManager.shutdown();
```

## 7. 运行结果

执行流程按固定模板进行：

```
1. 领域逻辑    → order.cancel()：修改状态、记录操作、收集事件
2. 规则校验    → order.satisfiesRule(rule)：校验金额 > 0
3. 落库        → repository.save(order)：因 isNew=true 走 insert
4. 发布事件    → eventManager.publish(OrderCancelledEvent)
5. 清空状态    → order.clearWorkUnitState()
```

::: tip 试跑（Dry-run）
如果只想校验不落库，用 `executor.tryExecute(order, rule, repository, Order::cancel)`，返回 `DryRunResult`。注意：**试跑不落库、不发事件，但已执行领域逻辑、会改变聚合的内存状态并清空暂存事件**，因此试跑过的聚合实例**必须丢弃**，不可再用于真实 `execute`（详见 [核心：应用服务](../core/application-service.md)）。
:::

---

下一步：

- [领域建模](../core/domain-modeling.md)：深入了解实体、值对象、聚合根
- [业务规则引擎](../core/business-rules.md)：规则校验的完整能力
- [应用服务](../core/application-service.md)：命令执行器与工作单元

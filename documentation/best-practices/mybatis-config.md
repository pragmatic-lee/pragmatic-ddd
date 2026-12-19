# MyBatis 配置设计原则（会话工厂与 Mapper）

> 本文档只讲 **ORM 层**：`SqlSessionFactory`、`SqlSessionTemplate`、TypeHandler 声明与装配分离、Mapper XML 加载。数据源与事务管理器见 [MySQL 配置设计原则](./mysql-config.md)；MyBatis 模块内部实现（枚举 / JSON / 集合三通道）见 [MyBatis 集成](./../integration/mybatis.md)。

## 1. 职责边界

- **`MyBatisConfig`（本文）**：产 `SqlSessionFactory` 与 `SqlSessionTemplate`，接收框架合并出的唯一 `TypeHandlerContext`，并把**框架固定 Mapper**与业务 Mapper 一并纳入扫描。
- **`MySqlConfig`（见 [MySQL 配置设计原则](./mysql-config.md)）**：只产 `DataSource` 与 `PlatformTransactionManager`。
- **聚合专属 `{Agg}MybatisTypeHandlerConfig`**：每个聚合一个，只**声明**本聚合的枚举、值对象与集合列（`TypeHandlerDeclaration`），落在 `infrastructure/config/{agg}/`，不构建解析器/序列化器。

依赖方向单向：`MyBatisConfig → MySqlConfig`。`MyBatisConfig` 的 `sqlSessionFactory` 以 `DataSource` 为入参，Spring 按类型注入，与类名无关。

## 2. SqlSessionFactory 构建

构建要点集中在三处：**原生 `Configuration` 注入 TypeHandler**、**全局开关**、**Mapper XML 加载策略**。

### 2.1 原生 Configuration 对象，而不是 configLocation

不使用 `setConfigLocation` 加载 `mybatis-config.xml` 来装配 TypeHandler，而是**创建原生 `Configuration` 对象**，在构建阶段把框架合并出的唯一 `TypeHandlerContext` 灌入，再通过 `setConfiguration` 注入会话工厂。

```java
@Bean
public SqlSessionFactory sqlSessionFactory(DataSource dataSource,
                                           TypeHandlerContext typeHandlerContext) throws Exception {
    org.apache.ibatis.session.Configuration configuration = new org.apache.ibatis.session.Configuration();

    // 复杂类型处理器必须在 XML 解析前灌入；全局只有一个上下文，只注册一次
    typeHandlerContext.registerInto(configuration);

    configuration.setMapUnderscoreToCamelCase(true);
    configuration.setCacheEnabled(true);
    configuration.setLazyLoadingEnabled(true);
    configuration.setAggressiveLazyLoading(false);
    configuration.setLogImpl(Slf4jImpl.class);

    SqlSessionFactoryBean sessionFactory = new SqlSessionFactoryBean();
    sessionFactory.setDataSource(dataSource);
    sessionFactory.setConfiguration(configuration);
    sessionFactory.setMapperLocations(loadMapperLocations());
    return sessionFactory.getObject();
}
```

> `setConfiguration` 与 `setConfigLocation` **互斥**，同时设置会抛 `IllegalStateException`。既然 TypeHandler 必须通过原生 `Configuration` 注入，就不要再用 `mybatis-config.xml`。

### 2.2 全局开关

| 开关 | 值 | 说明 |
| --- | --- | --- |
| `mapUnderscoreToCamelCase` | `true` | 下划线列 → 驼峰属性自动映射 |
| `cacheEnabled` | `true` | 开启全局缓存 |
| `lazyLoadingEnabled` | `true` | 开启延迟加载（支撑子集合懒加载） |
| `aggressiveLazyLoading` | `false` | 按需加载，不激进触发 |
| `logImpl` | `Slf4jImpl.class` | 统一走 SLF4J 日志 |

### 2.3 TypeHandler 装配：声明与装配分离

**MyBatis 的 `TypeHandlerRegistry` 对 `List.class` 只有全局单槽**（`register` 是 `put` 覆盖而非追加），因此**一个 `Configuration` 只能装配一份 `TypeHandlerContext`**。若每个聚合各产出一个 `TypeHandlerContext` Bean，只有最后一个生效，其余聚合的集合列会静默退化为 `List<JSONObject>`，直到业务取值时才抛 `ClassCastException`。

正确形态是「聚合侧只声明、框架侧统一装配」：

| 角色 | 类型 | 职责 |
| --- | --- | --- |
| 聚合侧 | `TypeHandlerDeclaration` | 只声明本聚合的 `enumRules` / `voTypes` / `collections` / `customHandlers`，不持有解析器、序列化器、方言适配器 |
| 框架侧 | `TypeHandlerAssembler` | 合并全部声明，校验冲突后产出唯一的 `TypeHandlerContext` |
| 装配侧 | `MyBatisConfig` | 以单个 `TypeHandlerContext` 入参，构建阶段 `registerInto(configuration)` 一次 |

```java
// 聚合侧：infrastructure/config/{agg}/{Agg}MybatisTypeHandlerConfig.java
@Bean
public TypeHandlerDeclaration orderTypeHandlerDeclaration() {
    return TypeHandlerDeclaration.of(
            Map.of(OrderStatus.class, EnumRule.CODE),
            List.of(Customer.class, Money.class),
            List.of(CollectionMapping.of(OrderRow.class, "items", OrderItem.class)
                    .columnLabel("order_items").build()));
}
```

引入 `pragmatic-ddd-spring-boot` 后，唯一的 `TypeHandlerContext` 由 `DddMybatisTypeHandlerAutoConfiguration` 自动产出（收集容器内全部声明后合并），业务无需手写装配器调用；JDBC JSON 方言优先取显式声明的 `JdbcJsonValue` Bean，否则按数据源产品名探测（MySQL / PostgreSQL），探测失败回落透传实现。

**自定义 handler 通道（第四通道）**：框架三通道未覆盖或不满足的类型，用 `CustomTypeHandlerMapping(javaType, handler)` 显式配对声明，随声明走同一套合并校验：

```java
// 框架未覆盖的类型：自定义 handler 全库生效
TypeHandlerDeclaration.of(
        Map.of(OrderStatus.class, EnumRule.CODE),
        List.of(Customer.class, Money.class),
        List.of(),
        List.of(new CustomTypeHandlerMapping(GiftCode.class, new GiftCodeHandler())));
```

| 约束 | 说明 |
| --- | --- |
| 与框架三通道同键 | 启动期 fail-fast：枚举改 `EnumRule`、VO 换 `JsonSerializer` SPI、集合列用 `ElementConverter`；确需接管某类型则从框架通道移除声明（补位语义） |
| 多声明同键 | 同 handler 实例幂等；不同实例 fail-fast |
| 泛型一致性 | handler 可解析出 `TypeHandler<T>` 实参时必须与 javaType 同型或子型，否则 fail-fast |
| 无状态约定 | handler 实例等价单例，不得持有可变状态、不得依赖框架共享组件 |
| 触碰内置默认 | 注册 `Long` / `String` 等基础类型会全局覆盖 MyBatis 内置映射，装配期打 WARN；个别列特殊处理直接在 XML 显式 `typeHandler`，不进声明 |

handler 选择优先级：**XML 映射点显式指定 > registry 注册（框架通道 + 自定义通道）> MyBatis 内置默认**；前两层可叠加（XML 能在注册之上再局部覆盖）。

合并期的冲突全部在**启动阶段 fail-fast**：

| 冲突 | 处理 |
| --- | --- |
| 同一枚举被声明为两种 `EnumRule` | 抛错，指出冲突的两种策略 |
| 同一类型同时出现在 `enumRules` 与 `voTypes` | 抛错（枚举通道与 JSON 通道只能选其一） |
| `voTypes` 含未实现 `IValueObject` 的类型 | 抛错 |
| 集合元素是枚举但未在 `enumRules` 声明策略 | 抛错（不再隐式按 CODE 处理） |
| 同列标签被声明为不同元素类型 / 不同转换器 | 抛错，要求用 `table(...)` 或 SQL `AS` 别名隔离 |
| 声明 `scope` 非 `default` | 抛错（多数据源分组尚未接入装配入口） |
| 运行期遇到未登记的列标签 | 抛错并列出已登记标签（不再做类型兜底） |

**列标签即契约**：`CollectionMapping` 声明的标签必须与 Mapper XML 的 `<result column="...">` / SQL `AS` 别名**逐字符一致**，否则运行期抛「未登记的集合列标签」。

**为什么必须手动装配而非包扫描**：`UniversalEnumTypeHandler`、`GenericJsonTypeHandler`、`ListTypeHandler` 都是运行时按类型动态构建的（泛型类需针对每个值对象 new 实例，集合处理器需运行期装配查表配置），包扫描只能发现"类存在"，无法生成对应实例。

> 没有任何集合列声明时不注册 `List.class` 处理器（空标签表会占掉全局槽位并清空元素类型信息）。单独装配测试时，`@Import` 必须带上 `MySqlConfig`、`MyBatisConfig` 与对应聚合的声明配置。

## 3. 纯 XML Mapper 加载

### 3.1 不使用 @MapperScan

本框架的 Mapper 走**传统纯 XML 直调**：不使用 `@MapperScan`，不在 Java 中持有 Mapper 接口类，仓储按 `namespace.statementId` 通过 `sqlSession.insert/update/select/delete` 调用语句，与 [仓储设计原则](./repository-design.md) 的纯 XML 约定一致。

### 3.2 必须使用 classpath*:

```java
private Resource[] loadMapperLocations() throws IOException {
    PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
    return Stream.of(
                    resolver.getResources("classpath*:io/pragmatic/ddd/mybatis/outbox/*.xml"),
                    resolver.getResources("classpath*:io/pragmatic/ddd/mybatis/id/*.xml"),
                    resolver.getResources("classpath*:io/pragmatic/ddd/mybatis/compensation/*.xml"),
                    resolver.getResources("classpath*:mapper/**/*.xml"))
            .flatMap(Arrays::stream)
            .toArray(Resource[]::new);
}
```

- **必须用 `classpath*:`（带星号）**：单 `classpath:` 只能在单个 classpath 根内匹配，跨 jar 时扫不到 `pragmatic-ddd-mybatis` 依赖内的框架 XML。
- **不要只扫 `mapper/**`**：框架 XML 的物理路径是 `io/pragmatic/ddd/mybatis/...`，与业务 `mapper/` 并列，`mapper/**` 命中不了。
- **框架 Mapper 建议无条件注册**：MyBatis 解析 XML 不校验表是否存在，多注册安全；漏注册只会在对应功能首次调用时暴露。

### 3.3 框架固定 Mapper 清单

`pragmatic-ddd-mybatis` 内置三组与业务无关的 Mapper，**必须由使用方的 `SqlSessionFactory` 扫描加载**：

| 能力 | Mapper XML（jar 内） | 表 | namespace（固定） |
| --- | --- | --- | --- |
| Outbox | `io/pragmatic/ddd/mybatis/outbox/OutboxMapper.xml` | `outbox_message` | `io.pragmatic.ddd.mybatis.outbox.OutboxMapper` |
| 补偿（durable） | `io/pragmatic/ddd/mybatis/compensation/CompensationMapper.xml` | `compensation_log` | `io.pragmatic.ddd.mybatis.compensation.CompensationMapper` |
| 号段 ID | `io/pragmatic/ddd/mybatis/id/IdSegmentMapper.xml` | `id_segment` | `io.pragmatic.ddd.mybatis.id.IdSegmentMapper` |

对应的语句常量类：`OutboxStatements` / `CompensationStatements` / `IdSegmentStatements`（与 XML 的 `namespace.statementId` 一一对应）。

**触发矩阵**：

| 使用的能力 | 必须注册 | 必须建表 | 缺失症状 |
| --- | --- | --- | --- |
| Outbox（`OutboxCommandExecutor` / `OutboxRelay`） | `outbox/*.xml` | `outbox_message` | 启动正常，首发事件抛 `Mapped Statements collection does not contain value for ...OutboxMapper.insertBatch` |
| 补偿 durable（`pragmatic-ddd.compensation.mode=durable`） | `compensation/*.xml` | `compensation_log` | 同上，`...CompensationMapper.insert` |
| DB 号段 ID（`IdGeneratorDefinition` / `DbSegmentAllocator`） | `id/*.xml` | `id_segment`（含渠道初始行） | 取号时 `...IdSegmentMapper.selectForUpdate` 找不到 |
| 纯内存补偿 / 不用 Outbox / 用 Redis 号段 | 不需要 | 不需要 | — |

> 注意：`pragmatic-ddd-spring-boot` 的 `DddOutboxAutoConfiguration` / `DddCompensationAutoConfiguration` / `DddIdGeneratorAutoConfiguration` **只做 Bean 装配**（以容器内 `SqlSessionTemplate` 为前置条件），**不负责加载 Mapper XML**。starter 不能替代本节配置。

**PostgreSQL 方言**：三组 Mapper 均提供 PG 版 XML，目录为 `io/pragmatic/ddd/mybatis/{outbox,compensation,id}/postgres/*.xml`（namespace 与 MySQL 版相同，每条语句带 `databaseId="postgres"`）。使用 PG 时有三条硬约束：

1. 扫描 glob 换成 `{outbox,compensation,id}/postgres/*.xml`，**只扫一种方言**；
2. 必须为 `SqlSessionFactory` 设置 `databaseId`（Spring 用 `VendorDatabaseIdProvider`，原生用 `configuration.setDatabaseId("postgres")`），否则方言语句全部不注册；
3. 可空参数逐个显式 `jdbcType`，否则 PG 报 `could not determine data type of parameter $n`。

完整装配骨架、PG 建表脚本、JSON 列策略与语句改写见 [PostgreSQL 配置设计原则](./postgresql-config.md)。

### 3.4 框架表建表脚本

建表脚本同样在 jar 内，按所用能力取用：

```text
io/pragmatic/ddd/mybatis/outbox/schema/outbox-schema-mysql.sql
io/pragmatic/ddd/mybatis/compensation/schema/compensation-log-schema-mysql.sql
io/pragmatic/ddd/mybatis/id/schema/id-segment-schema-mysql.sql
```

PostgreSQL 版路径为同目录 `*-postgres.sql`，类型映射与建表约束见 [PostgreSQL 配置设计原则 §5](./postgresql-config.md#_5-框架-mapper-与建表脚本)。

三张表的索引要点：

- `outbox_message`：主键 `id`；`(status, created_at)` 支撑 Relay 认领；`claim_token` 支撑批量取回。
- `compensation_log`：主键 `action_key`；`(status, updated_at)` 支撑补偿轮询。
- `id_segment`：主键 `biz_key`；建表脚本不含种子数据，使用前需为每个渠道插入初始行。

## 4. SqlSessionTemplate

`SqlSessionTemplate` 是 Spring 托管的**线程安全** SqlSession，绑定上述工厂，供仓储实现（`doInsert` / `doUpdate` / `doRemove`）直接操作 MyBatis，并**自动加入执行器经 `TransactionOperations` 开启的当前事务**中（事务由应用层执行器编程式管理，不用 `@Transactional` 注解）。

```java
@Bean
public SqlSessionTemplate sqlSessionTemplate(SqlSessionFactory sqlSessionFactory) {
    return new SqlSessionTemplate(sqlSessionFactory);
}
```

## 5. 常见反模式

| 反模式 | 问题 | 正确做法 |
| --- | --- | --- |
| 用 `mybatis-config.xml` + `setConfigLocation` 装配 TypeHandler | 与 `setConfiguration` 互斥，装配分散难审查 | 原生 `Configuration` 统一注入后 `setConfiguration` |
| `sqlSessionFactory` 入参用 `List<TypeHandlerContext>`、每个聚合各产一个上下文 Bean | MyBatis 对 `List.class` 只有全局单槽，后注册覆盖前注册，其余聚合的集合列静默退化 | 聚合侧产出 `TypeHandlerDeclaration`，由框架合并为唯一上下文 |
| 用包扫描装配复杂 TypeHandler | 泛型/动态构建的处理器无法被发现 | `TypeHandlerContext.registerInto` 在构建阶段手动注入 |
| 只扫 `classpath:mapper/**/*.xml` | 跨 jar 扫不到框架 XML，Outbox/号段功能运行期报绑定异常 | 用 `classpath*:` 并显式列出三个框架目录 |
| 认为 starter 会自动注册框架 Mapper | 自动配置只装配 Bean，不加载 XML | 在 `MyBatisConfig` 显式扫描框架 XML |
| 只 `@Import(MySqlConfig.class)` 做单测 | 缺 `SqlSessionTemplate`，或 Mapper XML 解析期缺 handler | 同时导入 `MySqlConfig` + `MyBatisConfig` + 聚合 TypeHandler 声明 |
| 枚举单列与 JSON 通道各自 new 解析器/序列化器 | 同一枚举两处解析结果不一致 | 只产出 `TypeHandlerDeclaration`，全局组件由装配器统一构建 |
| 集合声明标签与 Mapper XML 不一致 | 运行期抛「未登记的集合列标签」 | 标签与 `<result column>` / SQL `AS` 逐字符对齐 |
| MySQL 用错 JSON 方言 | 写 JSON 列失败 | 显式声明 `JdbcJsonValue` Bean，或依赖自动配置按数据源探测 |
| PG 场景仍套用 MySQL 装配 | 扫错方言 XML、未设 `databaseId` 或可空参数漏 `jdbcType`，运行期才报错 | 按 [PostgreSQL 配置设计原则](./postgresql-config.md) 装配 |

## 下一步

- [MySQL 配置设计原则](./mysql-config.md)：数据源、连接池与事务管理器
- [MyBatis 集成](./../integration/mybatis.md)：枚举 / JSON / 集合三通道的内部实现
- [仓储设计原则](./repository-design.md)：仓储如何按 `namespace.statementId` 直调语句
- [Outbox 链路装配](./outbox-config.md)：`OutboxMapper` 与事务性发件箱

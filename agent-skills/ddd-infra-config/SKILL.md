---
name: ddd-infra-config
description: 为 Pragmatic DDD 工程装配基础设施：MySQL 数据源、MyBatis SqlSessionTemplate、RocketMQ/Outbox 事件总线、Elasticsearch 源、Redis 源等配置类，以及聚合根/子实体建表 SQL。当用户说「配置 MySQL/MyBatis/RocketMQ」「接 Outbox 事务消息」「建表 SQL」「配置 ES/Redis 源」时触发。配置类放在 infrastructure/config，通用配置单一来源，聚合级配置放 config/{agg}。不改业务代码，只做技术装配。
---

# ddd-infra-config（基础设施配置）

> 类型：S3（基础设施配置类）
> 版本：v2.2 · 适用框架：3.1.0-SNAPSHOT
> 共享知识：`../kb/`（只读引用，见 `../kb/README.md` 路由表）

## 1. 定位

把框架运行所需的技术能力装配进 Spring 容器：数据源、ORM、事件总线、索引/缓存源。配置即"插头"，业务逻辑在领域/应用层（不在此写业务）。

## 2. 输入

- 已初始化的工程（S1 产物）。
- **前置条件清单（必读）**：数据库类型与版本、事件总线、Outbox 开关、补偿模式、ES / Redis 版本与安全开关。**未确认项不生成对应装配**（阻断映射见 `bp.design-doc-prerequisites` §4）。
- **上游写设计文档 ② §7**：表结构、索引、特殊列（`version` / 软删 / 审计）决定建表 SQL 与 TypeHandler 声明。
- 待装配能力清单：MySQL / PostgreSQL + MyBatis（默认）/ RocketMQ / Kafka / Outbox / ES 源 / Redis 源。
- 真实连接信息：仅填 `application.yaml` 的 `${ENV}` 占位（不硬编码）。

## 3. 工作流程

### 3.1 数据源与 MyBatis

职责分两层，两个配置类单向依赖（`MyBatisConfig → MySqlConfig`）：

- `infrastructure/config/MySqlConfig`：只产 `DataSource`（Hikari）与 `PlatformTransactionManager`，开 `@EnableTransactionManagement`；不 import 任何 MyBatis 类型。连接参数读 `application.properties` 的 `${ENV}` 占位。
- `infrastructure/config/MyBatisConfig`：产 `SqlSessionFactory` 与 `SqlSessionTemplate`；用原生 `Configuration` 注入**框架合并出的唯一** `TypeHandlerContext`（入参单个，**不得**用 `List<TypeHandlerContext>`）， **不用 `setConfigLocation` / `mybatis-config.xml`**。聚合侧只产 `TypeHandlerDeclaration`（`MyBatisConfig` 不感知具体聚合类型）。
- Mapper XML 必须用 `classpath*:` 扫四路：框架三组（`io/pragmatic/ddd/mybatis/{outbox,id,compensation}/*.xml`）+ 业务 `mapper/**/*.xml`；用单 `classpath:` 扫不到 jar 内框架 XML。
- 通用配置放 `infrastructure/config/`（单一来源），聚合级配置放 `infrastructure/config/{agg}/`。
- 不注解 `@MapperScan` 扫描 Java 接口（本框架 Mapper 为纯 XML，`SqlSessionTemplate` 用 `namespace` 查）。

### 3.2 事件总线

- RocketMQ：应用级配置类（示例 `RocketMQConfig`）装配 `IEventManager`（发布 + 订阅注册中心 `IEventRegistry`；不存在框架类 `RocketMqConfig`，配置载体是 `RocketMqProperties.bind(source)` / 门面 `RocketMqConfiguration`）；Kafka 与本地线程池实现三选一、互斥启用（`pragmatic-ddd.event.bus` 切换）；订阅者显式 `registerSubscriber`（见 `event-subscriber-pattern.md`，框架不扫 `@Component`）。
- Outbox：选 Outbox 场景配 `OutboxCommandExecutor` + `OutboxUnitOfWork` + `Supplier<IUnitOfWork>`，与应用层 `AbstractApplicationService` 注入的执行器一致；Outbox 与 RocketMQ 直发互斥二选一；序列化器必须与所选事件总线共用同一 `IEventSerializer` 实现（RocketMQ 用 `Fastjson2EventSerializer`、Kafka 用 `KafkaEventSerializer`，不可跨模块混用）；`EagerOutboxPublisher` 线程池必须是有界池（如 `newFixedThreadPool(n)`，不用无界的 `newCachedThreadPool()`）。

### 3.3 索引 / 缓存源

- ES 源：`ElasticsearchConfig` + 源 Bean（投影读模型用，见 `projection-design.md`）。
- Redis 源：缓存副本源 Bean（同投影扩展模式）。

### 3.4 建表 SQL

- 按 `kb/bp/aggregate-database-design.md` §5 生成：主表（`version` + 四审计列 + 值对象列）、子实体表（自身标识列 + 逻辑外键 `order_id` 普通索引）、值对象 JSON 列、投影副本表（`REPLICA_ID` 唯一、副本列）。
- **标识模式先问用户，不得默认其一**（卡 §5 两种模式，命名统一 `{聚合名}_id`）：模式一 `order_id` 为 `AUTO_INCREMENT` 主键并直接充当 `entityId`（ID 后生成，仓储需 `useGeneratedKeys` + `keyProperty="entityId"` 回填，插入必须先主表后子表）；模式二 `id` 为物理自增主键、`order_id` 为 `UNIQUE KEY`（ID 代码生成，插入顺序无约束）。子表逻辑外键 `order_id` 两种模式均不入领域、不入 resultMap。
- 用到框架能力时还需建框架表（脚本随 `pragmatic-ddd-mybatis` jar 发布，直接取出执行）：Outbox → `outbox_message`；补偿 durable → `compensation_log`；DB 号段 ID → `id_segment`。
- SQL 落在 `infrastructure/.../schema/*.sql`（或 `resource/`），与仓储 XML 同模块。

### 3.5 自检 + 交付

- 核对：执行器/工作单元装配与应用层 `AbstractApplicationService` 构造一致；敏感值全占位；建表含 `version`/审计列。
- 提示：业务聚合用 S4 填仓储实现 + Mapper XML（见 `repository-design.md`）。

## 4. 生成规则

- 配置类 `@Configuration`（通用）或 `@Component`（源 Bean），按层放置。
- 通用配置单一来源，聚合级隔离；不重复声明同 Bean。
- 订阅注册显式一行一条（别名 + 事件类 + 实例）。

## 5. 强制约束

- 安全红线：数据库/MQ/ES 连接串与密钥**全部** `${ENV}` 占位，禁止硬编码。
- 硬约束 9：配置在 `infrastructure`，`domain` 层不出现任何 Spring/Mapper/MQ 导入。
- 事件版本语义：物化版本由 `源.sync(aggregate)` 以 `aggregate.getOldVersion()` 写入（订阅者 `findById` 后 `oldVersion` = 本次新版本，与 `event.getVersion()` 同源；不用 save 前旧实例的 `oldVersion`，见 `event-subscriber-pattern.md`）。
- 事务编程式边界：事务由执行器经 `TransactionOperations` 开启，仓储 / 聚合上不得加 `@Transactional`。
- Outbox 序列化器与所选事件总线共用同一 `IEventSerializer` 实现（RocketMQ `Fastjson2EventSerializer` / Kafka `KafkaEventSerializer`，不可跨模块混用）；eager 线程池必须是有界池（不用 `newCachedThreadPool()`）。

## 6. 检查清单

- [ ] 数据源/SqlSessionTemplate 装配完成（`MySqlConfig` + `MyBatisConfig` 分开）
- [ ] 框架固定 Mapper XML 已扫入（outbox / id / compensation，`classpath*:`）
- [ ] 事件管理器/注册中心注入（Kafka / RocketMQ / 本地三选一互斥）
- [ ] Outbox 或 RocketMQ 二选一，未混用
- [ ] Outbox 序列化器与所选总线同一实现；eager 线程池为有界池
- [ ] 事务走执行器 `TransactionOperations` 编程式开启，仓储/聚合未加 `@Transactional`
- [ ] ES/Redis 源 Bean 就位（若需）
- [ ] 建表 SQL 含 version + 审计列 + 逻辑外键索引；标识模式已按用户选定（模式一含自增回填顺序，模式二含 `{聚合名}_id` 唯一索引）；所用框架能力的表已建
- [ ] 聚合侧只产 `TypeHandlerDeclaration`，`MyBatisConfig` 的 `TypeHandlerContext` 入参为单个且只 `registerInto` 一次；集合列标签与 Mapper XML `<result column>` / SQL `AS` 逐字符一致
- [ ] 所有秘密 `${ENV}` 占位
- [ ] domain 层零基础设施依赖（硬约束 9）

## 7. 防幻觉

- 配置类/Bean 名以 `kb/bp/mysql-config.md` / `kb/bp/postgresql-config.md`（PostgreSQL 场景） / `kb/bp/mybatis-config.md` / `kb/bp/outbox-config.md` / `kb/bp/rocketmq-config.md` / `kb/bp/elasticsearch-config.md` / `kb/bp/event-manager-config.md` 为准；不确定先 Read 对应卡，或向用户确认其自备实现。KB 自足，不依赖外部示例工程。

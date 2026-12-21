# 值对象最佳实践

> 本文档介绍 Pragmatic DDD 中值对象的设计与编码最佳实践：什么是值对象、与枚举/参数对象/实体的取舍、编写规范与常见反模式。前置阅读：[聚合设计原则](./aggregate-design.md)。

## 1. 什么是值对象

值对象是由属性组合判等的可嵌入数据结构（如地址、金额、区间），不可变。核心特征是**结构相等**：两个值对象只要属性相同即相等，没有独立于属性的身份。

与[普通实体](./entity-design.md)（`AbstractEntity`）对比：实体的等同性由 `entityId` 决定，字段变化不改变身份；值对象没有身份，判等即比属性。

值对象是**纯粹的数据载体**：只负责承载字段值，**不在内部校验字段**——字段值的合法性统一由校验规则类执行（见 [§6](#6-校验职责值对象不做校验)）。

## 2. 值对象 vs 枚举

| 类型 | 特征 | 例子 |
| --- | --- | --- |
| 值对象（继承 `ValueObject` / 实现 `IValueObject`） | 由多个字段组合、按结构判等的数据 | 地址、金额、区间 |
| 枚举（实现 `IEnumValue<T, 自身>`） | 固定离散常量集合 | 订单状态、支付方式 |

**经验法则**：能用有限个常量表达的分类用枚举；需要由多个字段组合且按结构判等的数据用值对象。枚举的定义与持久化规范见 [枚举值对象最佳实践](./enum-value.md)。

## 3. 值对象 vs 参数对象

| 类型 | 定位 | 特征 |
| --- | --- | --- |
| 值对象 | 领域内的可嵌入数据结构 | 判等是领域行为；可持久化（MyBatis JSON 列） |
| 参数对象（`IParamObject`） | 入参载体 | 纯数据容器、`@Data` 即可；不参与持久化、无值语义 |

## 4. 何时抽成值对象

值对象不是「字段一多就包起来」，而是把**共同表达一个业务概念的字段组**作为整体建模。抽取与否须在设计文档中显式决策：① 语义文档登记业务概念分组（见 [语义文档模板 §4.2](./design-doc-semantics.md#42-第-2-章-聚合结构与属性) 的 2.4），② 写聚合文档登记字段分组与抽取结论（见 [写聚合文档模板 §4.2](./design-doc-write-template.md#42-2-领域模型静态结构) 的 §2.5）。

### 4.1 抽取信号（满足多条时强烈建议抽）

| # | 信号 | 例子 |
| --- | --- | --- |
| 1 | 两个及以上字段共同表达**一个业务名词概念**，单独看字段名语义不完整 | `amount + currency` → `Money`；`province/city/detail` → `Address` |
| 2 | 这些字段**总是一起读、一起写、一起替换**（同一动作的同一 Input / Updater 赋值块、同一事件载荷、同一方法参数组） | 改地址时整体替换 |
| 3 | **无独立身份 / 生命周期**：不单独建表、不被其他聚合按 ID 引用 | 见 [聚合数据库设计原则](./aggregate-database-design.md) |
| 4 | 按**结构判等**有业务意义（两方字段全同即业务上相等） | 金额、时间段、区间 |
| 5 | 需要**成组校验 / 成组展示**（校验逻辑仍归规则类，值对象只承载字段组） | 地址完整性校验 |

### 4.2 明确不抽的情形

| 情形 | 正确形态 | 依据 |
| --- | --- | --- |
| 单值标识符、ID、普通字符串 / 数值 | 基础类型，不包装为值对象 | [依赖声明规范](./dependency-declaration.md) |
| 有限离散常量集合 | 枚举 `IEnumValue` | [枚举值对象最佳实践](./enum-value.md) |
| 纯入参载体 | 参数对象 `IParamObject` | 本文 §3 |
| 有独立生命周期 / 独立访问 / 独立表行 | 子实体 `AbstractEntity` | [普通实体设计](./entity-design.md) |
| 仅查询 / 投影用的字段组 | 投影内 `@Data` 静态类 | [读投影设计](./projection-design.md) |
| 只是表里偶然相邻，没有业务概念内聚 | 保持平铺字段 | 本文 §4.1 判据 |

### 4.3 判定流程（三问）

1. 它是不是一个业务上的「名词概念」（能起一个准确的名字）？否 → 不抽，保持平铺字段。
2. 是否有独立身份 / 生命周期？是 → 子实体；否 → 继续。
3. 是否有限离散常量集合？是 → 枚举；否 → 值对象。

## 5. 编写规范

### 5.1 继承 `ValueObject` 基类

结构相等用 `ValueObject` 基类，覆写 `equalityComponents()` 返回参与判等的成分（**顺序敏感**）。`equals` / `hashCode` 由基类以 `final` 提供，子类不可覆盖；`toString` **不是** `final`，需要自定义展示时可在子类覆写（默认实现为「类名 + `equalityComponents()` 数组」）。相等判定要求**精确类匹配**（子类间即使成分相同也不相等）。

```java
@Override
protected Object[] equalityComponents() {
    return new Object[]{province, city, detail};
}
```

### 5.2 实现 `IValueObject` 标记

复杂值对象通过 MyBatis JSON TypeHandler 整体读写数据库 JSON 列——**必须实现 `IValueObject` 标记接口**才会被自动登记。`ValueObject` 基类已实现 `IValueObject`，继承基类即自动满足标记。

### 5.3 不可变

- 字段不提供公开 setter，判等由 `ValueObject` 基类托管
- 通过全参业务构造完成初始化；**构造期不做字段校验**，字段值的合法性由校验规则类统一校验（见 §6）
- 不可变性由使用者保证：Lombok 约定 `@Getter` + `@Setter(AccessLevel.PROTECTED)`（仅供持久化重建）+ `@NoArgsConstructor(access = AccessLevel.PROTECTED)`；**禁用 `@Data` / `@EqualsAndHashCode` / `@Builder`**

### 5.4 示例

```java
@Getter
@Setter(AccessLevel.PROTECTED)          // 仅供 MyBatis JSON 重建
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Address extends ValueObject {

    private String province;
    private String city;
    private String detail;

    public Address(String province, String city, String detail) {
        this.province = province;
        this.city = city;
        this.detail = detail;
    }

    @Override
    protected Object[] equalityComponents() {
        return new Object[]{province, city, detail};
    }
}
```

`new Address("浙江", "杭州", "xxx").equals(new Address("浙江", "杭州", "xxx"))` 为 `true`。

## 6. 校验职责：值对象不做校验

值对象是**纯粹的数据载体**，只负责承载字段值，**不在内部校验字段**（构造期、方法内都不做）。

字段值的合法性校验统一由**校验规则类**在应用层触发执行：

- **内部不变量**：在 `EntityRule` 子类的 `public void init()` 里 `addRule` 编写
- **外部依赖校验**：定义校验规则领域服务（`extends IDomainService`），注入 `EntityRule` 执行

详见 [聚合业务规则（OrderRule 范式）](./order-rule-pattern.md)。

**为什么**：同一值对象在不同业务上下文中合法性约束可能不同（如订单金额要求 `> 0`，退款金额要求 `>= 0`）。把校验写死在值对象内部会耦合固定、无法按场景复用；统一由规则类按场景校验，值对象保持纯粹、可预测。

## 7. 常见反模式

| 反模式 | 问题 | 正确做法 |
| --- | --- | --- |
| 值对象提供公开 setter | 破坏不可变性 | `@Setter(PROTECTED)` 仅限持久化重建路径 |
| 值对象覆盖 equals/hashCode | 与 `ValueObject` 基类 final 冲突 | 交给基类，只覆写 `equalityComponents()` |
| 用值对象表达固定离散常量 | 大量实例化、判断繁琐 | 改用枚举 `IEnumValue` |
| 用枚举承载多字段复合数据 | 语义丢失、判等困难 | 改用值对象 |
| 用 `@Data` / `@Builder` | 破坏结构判等 | 用 `@Getter` + `@Setter(PROTECTED)` |
| 值对象构造期内做字段校验 | 校验逻辑固化在数据载体、难以按场景调整 | 校验交由校验规则类统一执行（见 §6） |
| 聚合根 / 子实体字段平铺（如地址拆成 `province / city / detail`） | 业务概念丢失，无法整体替换与成组校验 | 按 §4 判据成组抽为值对象；确不抽时在设计文档中写明理由 |

---

## 下一步

- [聚合设计原则](./aggregate-design.md)：聚合根中的值对象使用与 Lombok 约定
- [普通实体设计](./entity-design.md)：有身份的子实体
- [聚合业务规则（OrderRule 范式）](./order-rule-pattern.md)：值对象字段校验的统一执行
- [枚举值对象最佳实践](./enum-value.md)：`IEnumValue` 的定义与 CODE 持久化
- [核心：领域建模](../core/domain-modeling.md)：`ValueObject` / `IValueObject` / `IEnumValue` 基类机制详解
- [MyBatis 集成](../integration/mybatis.md)：JSON TypeHandler 与 `IValueObject` 登记

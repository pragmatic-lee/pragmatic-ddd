# BP 卡：值对象最佳实践（value-object）

> 源：`documentation/best-practices/value-object.md` · 派生时间：2026-12-21（新增「何时抽成值对象」判据） · 框架版本：3.1.0-SNAPSHOT

## 1. 什么是值对象

由属性组合判等的可嵌入数据结构（地址、金额、区间），**不可变**。核心特征是**结构相等**：属性相同即相等，没有独立于属性的身份。

| 类型 | 特征 | 例子 |
| --- | --- | --- |
| 值对象（继承 `ValueObject`/实现 `IValueObject`） | 多字段组合、按结构判等 | 地址、金额、区间 |
| 枚举（实现 `IEnumValue<T,自身>`） | 固定离散常量集合 | 订单状态、支付方式 |

经验法则：有限常量分类用枚举；多字段组合且按结构判等的数据用值对象。

## 2. 值对象 vs 参数对象

| 类型 | 定位 | 特征 |
| --- | --- | --- |
| 值对象 | 领域内可嵌入数据结构 | 判等是领域行为；可持久化（MyBatis JSON 列） |
| 参数对象（`IParamObject`） | 入参载体 | 纯数据容器、`@Data` 即可；不参与持久化、无值语义 |

## 3. 何时抽成值对象

把**共同表达一个业务概念的字段组**作为整体建模；抽取与否须在设计文档显式决策（① 语义文档 §2.4 业务概念分组，② 写聚合文档 §2.5 字段分组与抽取决策表）。

| 抽取信号（满足多条建议抽） | 例子 |
| --- | --- |
| 2+ 字段共同表达一个业务名词概念，单看字段名语义不完整 | `amount+currency → Money`；`province/city/detail → Address` |
| 总是一起读、一起写、一起替换（同一 Input/Updater 赋值块、同一事件载荷、同一参数组） | 改地址整体替换 |
| 无独立身份 / 生命周期：不单独建表、不被其他聚合按 ID 引用 | 见 `aggregate-database-design` |
| 按结构判等有业务意义 | 金额、时间段、区间 |
| 需要成组校验 / 成组展示（校验仍归规则类） | 地址完整性 |

| 明确不抽的情形 | 正确形态 |
| --- | --- |
| 单值标识符 / ID / 普通字符串 / 数值 | 基础类型 |
| 有限离散常量集合 | 枚举 `IEnumValue` |
| 纯入参载体 | 参数对象 `IParamObject` |
| 有独立生命周期 / 独立访问 / 独立表行 | 子实体 `AbstractEntity` |
| 仅查询 / 投影用字段组 | 投影内 `@Data` 静态类 |
| 表里偶然相邻、无业务概念内聚 | 保持平铺字段 |

判定三问：① 是不是一个业务「名词概念」？否 → 不抽；② 有独立身份 / 生命周期？是 → 子实体；③ 有限离散常量集合？是 → 枚举；否则 → 值对象。

## 4. 编写规范

### 4.1 继承 `ValueObject` 基类

覆写 `equalityComponents()` 返回参与判等的成分（**顺序敏感**）；`equals`/`hashCode` 由基类以 `final` 提供，子类不可覆盖；`toString` **不是** `final`，需要自定义展示时可在子类覆写（默认实现为「类名 + `equalityComponents()` 数组」）；相等判定要求**精确类匹配**（子类间成分相同也不相等）。

```java
@Override
protected Object[] equalityComponents() {
    return new Object[]{province, city, detail};
}
```

### 4.2 实现 `IValueObject` 标记

经 MyBatis JSON TypeHandler 整体读写 DB JSON 列——**必须实现 `IValueObject`** 才会被自动登记。`ValueObject` 基类已实现 `IValueObject`，继承即满足。

### 4.3 不可变

- 字段不提供公开 setter；判等由基类托管。
- 全参业务构造完成初始化；**构造期不做字段校验**。
- 不可变性由 Lombok 保证：`@Getter`+`@Setter(AccessLevel.PROTECTED)`（仅持久化重建）+`@NoArgsConstructor(PROTECTED)`；**禁用 `@Data`/`@EqualsAndHashCode`/`@Builder`**。

```java
@Getter
@Setter(AccessLevel.PROTECTED)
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

## 5. 校验职责：值对象不做校验

值对象是**纯粹数据载体**，不在内部校验字段（构造期、方法内都不做）。字段合法性统一由**校验规则类**在应用层执行：内部不变量在 `EntityRule` 子类的 `public void init()` 里 `addRule`；外部依赖校验定义校验规则领域服务（`extends IDomainService`）注入 `EntityRule` 执行。详见 `order-rule-pattern.md`。

> 原因：同一值对象在不同上下文中合法性不同（订单金额 `>0`、退款金额 `>=0`），写死在值对象内会耦合固定；统一由规则类按场景校验，值对象保持纯粹。

## 6. 常见反模式

| 反模式 | 正确做法 |
| --- | --- |
| 提供公开 setter | `@Setter(PROTECTED)` 仅限重建 |
| 覆盖 equals/hashCode | 交给基类，只覆写 `equalityComponents()` |
| 用值对象表达固定离散常量 | 改用枚举 `IEnumValue` |
| 用枚举承载多字段复合数据 | 改用值对象 |
| 用 `@Data`/`@Builder` | 用 `@Getter`+`@Setter(PROTECTED)` |
| 构造期内做字段校验 | 校验交由校验规则类统一执行 |
| 聚合根 / 子实体字段平铺（如地址拆成 `province/city/detail`） | 按「何时抽成值对象」判据成组抽值对象；不抽须在设计文档写明理由 |

## 7. 被读于

S4 `ddd-aggregate-create`、S5 `ddd-aggregate-extend`、S7 `ddd-code-review`。

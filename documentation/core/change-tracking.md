# 变更追踪

> 本文档说明 `io.pragmatic.ddd.track` 包提供的变更追踪能力：把一对多 / 键值集合的状态拆为基线 / 新增 / 删除三桶，使持久化只做增量 `INSERT` / `DELETE` / `UPDATE`，而非"全删全插"。相关文档：[领域建模](./domain-modeling.md) · [仓储总览](./repository.md) · [MyBatis 集成](../integration/mybatis.md)。

## 1. 概述

### 1.1 核心定位

变更追踪容器用于管理聚合内部**有独立 DB 行的集合元素**（子实体或独立表值对象）的生命周期差量。容器在内存中维护三桶状态，应用层按领域语义调用 `append` / `remove` / `update` / `put`，持久化阶段只消费差量发增量 SQL。

```text
initCollection / initMap   基线（DB 加载时已有，不变）
appendList / putMap        新增 / 待 PUT 桶 → 持久化发 INSERT
removeList / removeKeys    删除桶 → 持久化发 DELETE
```

| 容器 | 行标识来源 | 适用场景 |
| --- | --- | --- |
| `TrackedList<T, ID>` | `T implements ITrackable<ID>` → `T.id()` | 有序子项集合，子项有独立行标识 |
| `TrackedMap<K, V>` | `key` 即行标识 | 键值映射，key 提供原地 `UPDATE` 能力 |

### 1.2 适用对象与边界

适用对象：**有独立 DB 行的对象类型**（实体或独立表值对象），不处理基础类型（`String`/`Integer`）或无身份的内嵌值对象。内嵌值对象的集合整体随父表替换，无需本容器。

### 1.3 概念层级

```text
ITrackable<ID>                  行标识契约（TrackedList 元素必须实现）
  ↑
TrackedList<T, ID>             一对多集合追踪（基线 / append / remove 三桶）
TrackedMap<K, V>               键值追踪（基线 / put / removeKeys 三桶，支持物理 UPDATE）
```

## 2. 核心概念详解

### 2.1 `ITrackable<ID>` 行标识契约

```java
public interface ITrackable<ID> {
    ID id();  // 持久化行标识（用于 DELETE/UPDATE 定位行记录）
}
```

所有被 `TrackedList` 追踪的元素必须实现此接口。`ITrackable.id()` 返回的是持久化层的行标识，与 `IEntity.getEntityId()`（领域身份）属于不同层次，不可混用：实体通常返回领域 ID，独立表值对象返回业务键。

:::: tip 与 IEntity 的区别
`ITrackable.id()` 是持久化层的行标识，与 `IEntity.getEntityId()`（领域身份）属于不同层次，不可混用。实体通常返回领域 ID，独立表值对象返回业务键。
::::

### 2.2 `TrackedList<T, ID>` 一对多集合追踪

#### 2.2.1 三桶设计

```text
initCollection（基线）    ← DB 加载时已有的子项，不变
appendList（新增桶）      ← 本次新增的子项 → 持久化发 INSERT
removeList（删除桶）      ← 本次移除的子项 → 持久化发 DELETE
```

构造器有两种形态：无参构造（`initCollection = 空`）用于新建聚合；带 `List<T>` 构造用于 DB 加载，且**直接赋引用、不遍历、不拷贝**（MyBatis 懒加载代理原样传入，不触发子查询）。

**惰性物化**：首次经 `getInitCollection()` 访问基线时，若其仍为不可变的懒加载代理，则触发子查询并物化为内部可变 `ArrayList`（一次性拷贝、替换字段引用，`initMaterialized = true`）。物化后 `initCollection` 即为本地可变集合，所有变更操作（`replace` / `update` / `removeById` / `removeAll` / `clearAndAppend`）均正常执行，读路径保持 O(1)。**首次访问后才可对基线做就地修改**，因此对懒加载代理必须先经过物化读路径再变更。

#### 2.2.2 基本用法

```java
public class Order extends AggregateRoot<Long> {

    private TrackedList<OrderItem, Long> items;

    public Order() {
        this.items = new TrackedList<>();  // 空基线（新建订单）
    }

    // 从 DB 加载时（通常由 MyBatis 反射填充内部 initCollection，无需此 setter）
    public void setItems(List<OrderItem> loadedItems) {
        this.items = new TrackedList<>(loadedItems);  // 带基线
    }

    // 新增子项
    public void addItem(OrderItem item) {
        this.items.append(item);
    }

    // 持久化时获取增量
    public List<OrderItem> getItemsToInsert() {
        return this.items.getAppendedItems();
    }

    public List<OrderItem> getItemsToDelete() {
        return this.items.getRemovedItems();
    }
}
```

#### 2.2.3 更新子项

用 `replace(newItem)` 表达「改一行」：同一行标识替换基线条目 → 更新桶（发 UPDATE），且不改变元素在集合中的位置；命中新增桶则替换待插入行；命中删除桶则复活为更新（行还在，只是被改了）。**不要**再用 `remove(旧) + append(新)`，那会变成 DELETE + INSERT 并重置审计字段。

```java
public void updateItem(OrderItem newItem) {
    this.items.replace(newItem);
}
```

`replace` 的完整路由（与实现一致）：

| `item.id()` 的情况 | 落桶 | 落库语义 |
| --- | --- | --- |
| 为空 | 新增 | INSERT（模式一，待回填） |
| 在基线 / 更新桶 | 更新 | UPDATE 同一行 |
| 在新增桶 | 新增（原位替换） | INSERT |
| 在删除桶且在基线 | 更新（复活） | UPDATE |
| **不在基线且不在任何桶** | **新增** | **INSERT** |

由此得到两条推论：

- **更新桶内的 id 必在基线**，所以 `replace` 过的对象一定能在 `getAllItems()` 里看到；
- `replace` **不是换行手段**：要整表物理换行（重置自增 id / 审计字段 / 绕开唯一键）用 `clearAndAppend(...)`；同理，「不加载基线直接 `replace` 一个库里已有的行」会变成 INSERT，要改一行必须先按聚合加载基线。

#### 2.2.4 按行标识移除

```java
public void removeItem(Long itemId) {
    this.items.removeById(itemId);
    // 命中新增桶：直接移出（净零，不发 DELETE）
    // 命中基线/更新桶：移入删除桶（发 DELETE）
}
```

#### 2.2.5 全量替换

```java
public void replaceAllItems(List<OrderItem> newItems) {
    this.items.clearAndAppend(newItems);
    // 当前所有基线移入删除桶（发 DELETE）
    // 新列表进入新增桶（发 INSERT）
}
```

这是**物理换行的唯一出口**：执行后同一 id 会合法地同时存在于删除桶与新增桶（先删后插）。此后对该 id 的写入仍落在待插入的新行上：

| 换行后对该 id 调用 | 效果 | 落库语义 |
| --- | --- | --- |
| `append(newItem)` | 替换待插入行，删除桶保持 | DELETE 旧行 + INSERT 新行 |
| `replace(newItem)` | 同上 | DELETE 旧行 + INSERT 新行 |
| `removeById(id)` | 移出新增桶 | 只 DELETE 旧行、不 INSERT |

即：新增桶判断优先于删除桶，"删后复活"（进更新桶）只在**没有待插入行**时才生效。

#### 2.2.6 读取逻辑视图

```java
// 当前逻辑视图 = 基线 + 新增（不含已移除）
List<OrderItem> currentItems = this.items.getAllItems();

// 仅基线
List<OrderItem> initItems = this.items.getInitItems();

// 仅新增
List<OrderItem> appendedItems = this.items.getAppendedItems();

// 仅删除
List<OrderItem> removedItems = this.items.getRemovedItems();
```

### 2.3 `TrackedMap<K, V>` Map 追踪

`TrackedMap` 与 `TrackedList` 对称设计：构造不遍历、不可变读 API、去回调。Map 的 `key` 是内置行标识，因此**不需要** `ITrackable` 约束；`key` 同时提供"原地定位"能力——同一 `key` 上 `put` 替换 value 语义上即"对 key 这一行发一条 UPDATE"，无需删旧插新。

| 操作 | 落库语义 | 消费 API |
| --- | --- | --- |
| `put(k, v)` 且 k 不在基线 | INSERT | `getInsertedEntries()` |
| `put(k, v)` 且 k 已在基线 | UPDATE 同一行 | `getUpdatedEntries()` |
| `remove(k)` 且 k 在基线 | DELETE | `getRemovedEntries()` |

```java
TrackedMap<String, OrderItem, Long> itemMap = new TrackedMap<>();

itemMap.put("SKU-001", item1);     // 新增（INSERT 候选）
itemMap.put("SKU-001", item2);     // 同 key 替换（UPDATE 候选）
itemMap.remove("SKU-002");         // 删除（DELETE 候选）
OrderItem item = itemMap.get("SKU-001"); // 读取
```

若需"删旧插新"语义，可对同一 key 先 `remove` 再 `put`：该 key 从 `getUpdatedEntries()` 移到 `getInsertedEntries()`（净重新新增），持久化发 INSERT 新行。

## 3. 与 MyBatis 集成

`pragmatic-ddd-mybatis` 与变更追踪容器是"零侵入"配合：实体层不写任何 MyBatis 代码，容器通过 MyBatis 的 `<association>` 嵌套 `<collection>` 直接把子项填进内部 `initCollection` / `initMap` 字段。

### 3.1 前置条件

| 项 | 要求 |
| --- | --- |
| TrackedList 子项 | 必须实现 `ITrackable<ID>`，`id()` 返回持久化行标识 |
| TrackedMap 子项 | 无需 `ITrackable`，key 即行标识 |
| 延迟加载 | `lazyLoadingEnabled=true`、`aggressiveLazyLoading=false`（非强制，但推荐以享懒加载） |

```xml
<!-- mybatis-config.xml -->
<settings>
    <setting name="lazyLoadingEnabled" value="true"/>
    <setting name="aggressiveLazyLoading" value="false"/>
</settings>
```

:::: warning 字段非 final 约束
MyBatis 通过反射直接设置容器内部的 `initCollection` / `initMap` 字段，因此这两个字段**不能是 `final`**。当前 `TrackedList` / `TrackedMap` 已用非 final 字段，无需额外配置。
::::

### 3.2 领域实体（零 MyBatis 代码）

```java
public class Order {

    private Long id;
    private String orderNo;
    private TrackedList<OrderItem, Long> items;  // MyBatis 直接映射内部 initCollection

    public void addItem(OrderItem item) {
        this.items.append(item);
    }

    public void removeItem(Long itemId) {
        this.items.removeById(itemId);
    }

    public List<OrderItem> getItems() {
        return this.items.getAllItems();
    }

    // 暴露容器给仓储消费差量
    public TrackedList<OrderItem, Long> itemsTrace() {
        return this.items;
    }
}
```

子项实现 `ITrackable`：

```java
public class OrderItem implements ITrackable<Long> {

    private Long id;
    private String sku;
    private int qty;

    @Override
    public Long id() {
        return this.id;
    }
}
```

### 3.3 ResultMap 映射

核心是把 `<collection>` 直接指向容器内部字段 `initCollection`：

```xml
<mapper namespace="io.pragmatic.ddd.example.OrderMapper">

    <!-- TrackedList 的嵌套 resultMap：映射到内部 initCollection 字段 -->
    <resultMap id="TrackedItemsMap" type="io.pragmatic.ddd.track.TrackedList">
        <collection property="initCollection" ofType="OrderItem"
                    select="selectItemsByOrderId" column="id" fetchType="lazy"/>
    </resultMap>

    <!-- 主 resultMap -->
    <resultMap id="OrderMap" type="Order">
        <id property="id" column="id"/>
        <result property="orderNo" column="order_no"/>
        <association property="items" resultMap="TrackedItemsMap"/>
    </resultMap>

    <select id="selectById" resultMap="OrderMap">
        SELECT id, order_no FROM t_order WHERE id = #{id}
    </select>

    <select id="selectItemsByOrderId" resultType="OrderItem">
        SELECT id, sku, qty FROM t_order_item WHERE order_id = #{id}
    </select>
</mapper>
```

映射时序：

```text
t0  orderMapper.selectById(id)
      → MyBatis 创建 Order，<association> 创建 TrackedList（无参构造：initCollection = 空）
      → <collection property="initCollection" fetchType="lazy">
        → 设置 initCollection = 懒加载代理（未执行子查询）★

t1  首次调用 getItems() / getAllItems() / getInitCollection()
      → 惰性物化：遍历代理 → 触发 selectItemsByOrderId → 返回真实子项
      → 物化为内部可变 ArrayList（一次性拷贝）★

t2  此后读路径为 O(1)，就地修改（remove/clear）直接作用于本地集合
```

若不需要懒加载，去掉 `fetchType="lazy"` 即可在加载时立即带齐子项（无参构造后立即物化）。

### 3.4 仓储读取

```java
@Repository
public class OrderRepository {

    private final OrderMapper orderMapper;

    public Order load(Long id) {
        return orderMapper.selectById(id);  // 一行：Order + TrackedList + 懒加载代理全自动
    }
}
```

### 3.5 仓储增量写入

持久化消费两桶差量，只发增量 SQL：

```java
@Repository
public class OrderRepository {

    private final OrderMapper orderMapper;
    private final OrderItemMapper itemMapper;

    public void save(Order order) {
        orderMapper.update(order);

        TrackedList<OrderItem, Long> items = order.itemsTrace();

        if (!items.getRemovedItems().isEmpty()) {
            List<Long> ids = items.getRemovedItems().stream()
                    .map(OrderItem::id).toList();
            itemMapper.batchDeleteByIds(ids);
        }

        if (!items.getAppendedItems().isEmpty()) {
            itemMapper.batchInsert(order.getId(), items.getAppendedItems());
        }
    }
}
```

`TrackedMap` 多一态 `UPDATE`，消费方式如下：

```java
public void save(Product product) {
    productMapper.update(product);

    TrackedMap<String, Attribute> attrs = product.attributesTrace();

    if (!attrs.getInsertedEntries().isEmpty())
        attrMapper.batchInsert(product.getId(), attrs.getInsertedEntries());
    if (!attrs.getUpdatedEntries().isEmpty())
        attrMapper.batchUpdate(product.getId(), attrs.getUpdatedEntries());
    if (!attrs.getRemovedEntries().isEmpty())
        attrMapper.batchDelete(product.getId(), attrs.getRemovedEntries());
}
```

:::: tip 读 API 不触发子查询
`getAppendedItems()` / `getRemovedItems()` / `getInsertedEntries()` / `getUpdatedEntries()` / `getRemovedEntries()` 只读变更桶，**不访问基线**，因此仓储写入阶段不会触发懒加载子查询。`getAllItems()` / `getInitItems()` 访问基线时：首次触发惰性物化（子查询），物化后不再触发、读路径 O(1)。`update()` / `removeById()` / `replace()` 也会触发物化建索引。
::::

### 3.6 TrackedMap 的映射注意点

MyBatis 的 `<collection>` 只能映射到 `List`，不能直接映射到 `Map<K, V>`。两种方案：

**方案 A：仓储显式查询后构造（简单明确，放弃懒加载）**

```java
@Mapper
public interface AttributeMapper {
    @MapKey("name")
    @Select("SELECT name, val FROM t_product_attr WHERE product_id = #{id}")
    Map<String, Attribute> selectAttributesByProductId(Long id);
}
```

```java
public Product load(Long id) {
    Product product = productMapper.selectById(id);
    Map<String, Attribute> attrMap = attributeMapper.selectAttributesByProductId(id);
    product.setAttributes(attrMap);  // 内部 new TrackedMap<>(attrMap)
    return product;
}
```

**方案 B：实体用 List 中转（支持懒加载）**

```xml
<resultMap id="TrackedAttrsMap" type="io.pragmatic.ddd.track.TrackedMap">
    <collection property="initMap" ofType="Attribute"
                select="selectAttrs" column="id" fetchType="lazy"/>
</resultMap>
```

```java
public void setAttributes(List<Attribute> list) {
    Map<String, Attribute> map = new LinkedHashMap<>();
    for (Attribute attr : list) {
        map.put(attr.getName(), attr);  // 触发懒加载
    }
    this.attributes = new TrackedMap<>(map);
}
```

方案 A 最直接但放弃懒加载；方案 B 支持懒加载，但多一次 List→Map 转换。

## 4. 关键机制与避坑指南

### 4.1 惰性物化与惰性索引

`TrackedList` 构造时直接赋引用（不遍历）。传入 MyBatis 懒加载代理时，代理原样保存在 `initCollection`，不触发子查询。

**惰性物化**：首次访问基线（`getInitCollection()`）时，若其仍为不可变懒加载代理，则触发子查询并物化为内部可变 `ArrayList`（`initMaterialized = true`，一次性拷贝、替换字段引用）。物化后才可对基线做就地修改（remove/clear），读路径 O(1)。

**惰性索引**：首次调用 `update` / `replace` / `removeById` 时，先经惰性物化拿到可变基线，再按 `id()` 建 `initMap` 精确索引。

| 操作 | 触发物化/子查询 | 说明 |
| --- | --- | --- |
| 无参 `new TrackedList<>()` | 否 | `initCollection = 空 ArrayList`，已物化 |
| MyBatis 反射设 `initCollection = proxy` | 否 | 设引用，不读元素 |
| `getAllItems()` / `getInitItems()` | 首次是、之后否 | 首次触发物化；物化后 O(1) |
| `getAppendedItems()` / `getRemovedItems()` | 否 | 只读 append/remove 桶，不访问基线 |
| `update(old, new)` | 首次是、之后否 | 先物化再触发 `initMap()` 建索引 |
| `removeById(id)` | 首次是、之后否 | 同上 |
| `getInserted/Updated/RemovedEntries()` | 否 | 只读 putMap + removeKeys（TrackedMap） |

:::: tip 惰性索引
`TrackedList` 构造时直接赋引用（不遍历、不拷贝），传入 MyBatis 懒加载代理时不会触发子查询。首次访问基线时才触发子查询并物化为本地可变 `ArrayList`；物化后不再重复触发，读路径 O(1)，就地修改正常执行。
::::

### 4.2 结构差量 vs 字段修改

本容器只负责集合的**结构差量**：哪些子行要 INSERT（append）/ DELETE（remove）。"更新集合中某项"= 用新对象替换旧对象 = `remove(旧) + append(新)`，旧项发 DELETE、新项发 INSERT。容器**不引入**"原地 UPDATE 字段"的第四态；子项字段修改的源头由调用方负责——外部产生新对象，调用 `update(old, new)`。`TrackedMap` 例外：`put` 同 key 即物理 UPDATE 同一行。

### 4.3 行标识定位契约

`TrackedList` 定位基线项时**优先按 `id()` 精确匹配**（走惰性 `initMap`，见类注释"行标识契约"），`update(old, new)`、`replace(item)` 与 `removeById(id)` 均以 `initMap` 按行标识迭代/命中；**命中不到基线的 id 在 `replace` / `append` 中按新增处理**（进新增桶，不落更新桶），因此更新桶内的 id 必在基线。仅在部分需要 `equals()` 的物理移除场景退用 `equals()` 兜底。子项应保证 `equals` / `hashCode` 按 `id()` 等同，否则删除可能误删或漏删。`TrackedMap` 以 key 为唯一索引，无需子项等同性。

### 4.4 读 API 不可变快照

所有读 API 返回不可变快照（`List.copyOf` / `Map.copyOf` / `Set.copyOf`）。调用方拿到的是副本，对返回集合的修改不影响容器内部状态；如需变更集合内容，必须调用容器提供的变更方法（`append` / `replace` / `removeById` / `put` / `remove` 等）。

### 4.5 MyBatis 字段非 final

MyBatis 直接反射设置 `TrackedList.initCollection` / `TrackedMap.initMap` 字段，二者必须为非 final。当前实现已满足，无需额外配置；若自行扩展容器切勿将内部基线字段声明为 `final`。`TrackedList` 的 `getInitCollection()` 为 `protected`，MyBatis 通过反射直接写字段（不经该方法），不会触发物化。

## 5. 异常与错误处理体系

### 5.1 `TrackedList.update` 行标识未命中

`TrackedList.update(oldItem, newItem)` 在 `oldItem.id()` 未命中基线时抛 `IllegalArgumentException`：

```java
public void update(T oldItem, T newItem) {
    T removed = initMap().remove(oldItem.id());
    if (removed == null) {
        throw new IllegalArgumentException(
                "oldItem.id()=[" + oldItem.id() + "] not found in init collection");
    }
    // ...
}
```

规避方式：调用 `update` 前确保 `oldItem.id()` 来自 `getInitItems()` / `getAllItems()` 中的真实基线项；新建尚未持久化（无 id）的子项应走 `append` 而非 `update`。

### 5.2 错误用法汇总

| 错误用法 | 后果 | 正确做法 |
| --- | --- | --- |
| 对无 id 的新子项调用 `update` | 抛 `IllegalArgumentException` | 用 `append` |
| 直接修改读 API 返回的快照集合 | 不影响容器，变更丢失 | 调用 `append` / `removeById` / `put` |
| 子项 `equals/hashCode` 不按 id | 删除误删/漏删 | 按 `id()` 实现等同性 |
| `ITrackable.id()` 与 `getEntityId()` 混用 | 行定位错位 | 区分持久化行标识与领域身份 |

## 6. 总结速查

| 概念 | 使用方式 | 最关键约束 |
| --- | --- | --- |
| `ITrackable` | 子项实现 `id()` 返回行标识 | 与 `IEntity.getEntityId()` 不同层次，不可混用 |
| `TrackedList` | `append` / `replace` / `removeById` / `update` | 构造不遍历（懒加载友好）；首次访问基线惰性物化；`update` 未命中基线抛 `IllegalArgumentException` |
| `TrackedMap` | `put` / `remove` | key 即行标识；同 key `put` = 物理 UPDATE |
| 读 API | `getAppended/Removed/Init/AllItems`、`getInserted/Updated/RemovedEntries` | 均返回不可变快照 |
| MyBatis 集成 | `<association>` 嵌套 `<collection property="initCollection">` | 内部字段非 final；关闭 aggressive 懒加载 |

**下一步阅读**

- [仓储总览](./repository.md)：仓储如何利用变更追踪做增量持久化
- [MyBatis 集成](../integration/mybatis.md)：枚举 / JSON / 集合 TypeHandler 的装配
- [领域建模](./domain-modeling.md)：实体 / 值对象 / 聚合根基础

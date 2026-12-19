# 变更追踪

> 本文档说明 `io.pragmatic.ddd.track` 包提供的变更追踪能力：把一对多集合的状态拆为基线 / 新增 / 更新 / 删除四桶（键值集合为基线 / put / removeKeys 三桶，putMap 按 key 是否在基线分流 INSERT / UPDATE），使持久化只做增量 `INSERT` / `UPDATE` / `DELETE`，而非"全删全插"。相关文档：[领域建模](./domain-modeling.md) · [仓储总览](./repository.md) · [MyBatis 集成](../integration/mybatis.md)。

## 1. 概述

### 1.1 核心定位

变更追踪容器用于管理聚合内部**有独立 DB 行的集合元素**（子实体或独立表值对象）的生命周期差量。容器在内存中维护四桶状态，应用层按领域语义调用 `append` / `replace` / `removeById` / `alignWith` / `put`，持久化阶段只消费差量发增量 SQL。**改一行用 `replace`**（发 UPDATE），不再 `removeById(旧) + append(新)`（那会变成 DELETE + INSERT 并重置审计字段）。

```text
TrackedList（四桶）
  initCollection   基线（DB 加载时已有，不变）
  appendList       新增桶 → INSERT
  updatedMap       更新桶 → UPDATE 同一行
  removedMap       删除桶 → DELETE

TrackedMap（三桶）
  initMap          基线
  putMap           待写桶：key 不在基线 → INSERT；key 已在基线 → UPDATE
  removeKeys       删除桶 → DELETE
```

仓储消费顺序固定为 **DELETE → UPDATE → INSERT**（`getRemovedItems()` → `getUpdatedItems()` → `getAppendedItems()`）。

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
TrackedList<T, ID>             一对多集合追踪（基线 / 新增 / 更新 / 删除四桶）
TrackedMap<K, V>               键值追踪（基线 / put / removeKeys 三桶，putMap 按 key 分流 INSERT / UPDATE）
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

#### 2.2.1 四桶设计

```text
initCollection（基线）    ← DB 加载时已有的子项，不变
appendList（新增桶）      ← 本次新增的子项 → 持久化发 INSERT
updatedMap（更新桶）      ← 本次改字段的子项（同一行） → 持久化发 UPDATE
removedMap（删除桶）      ← 本次移除的子项 → 持久化发 DELETE
```

**为什么必须有更新桶**：若把"改一行"表达为 `removeById(旧) + append(新)`，会退化为 DELETE + INSERT，不仅多一次 IO，还会重写该行的 `created_at` / `created_by`、破坏外键引用。`replace` 把同 id 的新对象放进更新桶，落库是一条 UPDATE。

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
// 当前逻辑视图 = 基线（原位替换、跳过已删除）+ 新增
List<OrderItem> currentItems = this.items.getAllItems();

// 仅基线（原貌）
List<OrderItem> initItems = this.items.getInitItems();

// 仅新增（待 INSERT）
List<OrderItem> appendedItems = this.items.getAppendedItems();

// 仅更新（待 UPDATE）
List<OrderItem> updatedItems = this.items.getUpdatedItems();

// 仅删除（待 DELETE）
List<OrderItem> removedItems = this.items.getRemovedItems();

// 是否存在未落库变更
boolean dirty = this.items.hasPendingChanges();
```

### 2.3 `TrackedMap<K, V>` Map 追踪

`TrackedMap` 与 `TrackedList` 对称设计：构造不遍历、不可变读 API、去回调。Map 的 `key` 是内置行标识，因此**不需要** `ITrackable` 约束；`key` 同时提供"原地定位"能力——同一 `key` 上 `put` 替换 value 语义上即"对 key 这一行发一条 UPDATE"，无需删旧插新。

| 操作 | 落库语义 | 消费 API |
| --- | --- | --- |
| `put(k, v)` 且 k 不在基线 | INSERT | `getInsertedEntries()` |
| `put(k, v)` 且 k 已在基线 | UPDATE 同一行 | `getUpdatedEntries()` |
| `remove(k)` 且 k 在基线 | DELETE | `getRemovedEntries()` |

```java
TrackedMap<String, OrderItem> itemMap = new TrackedMap<>();

itemMap.put("SKU-001", item1);     // 新增（INSERT 候选）
itemMap.put("SKU-001", item2);     // 同 key 替换（UPDATE 候选）
itemMap.remove("SKU-002");         // 删除（DELETE 候选）

// 读取：没有单 key 的 get，取整体快照后自行索引
OrderItem item = itemMap.getAllEntries().get("SKU-001");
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
public class Order extends AggregateRoot<Long> {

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

> 聚合根仍须 `extends AggregateRoot<Long>`（不要只写 POJO 丢掉聚合根基类，否则丢失版本、事件与数据同步钩子能力）；聚合标识由基类的 `entityId` 承载。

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
<mapper namespace="OrderMapper">

    <!-- TrackedList 的嵌套 resultMap：映射到内部 initCollection 字段 -->
    <resultMap id="TrackedItemsMap" type="io.pragmatic.ddd.track.TrackedList">
        <collection property="initCollection" ofType="OrderItem"
                    select="selectItemsByOrderId" column="id" fetchType="lazy"/>
    </resultMap>

    <!-- 主 resultMap -->
    <resultMap id="OrderMap" type="Order">
        <id property="entityId" column="id"/>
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

t2  此后读路径为 O(1)，就地修改（replace/removeById/removeAll）直接作用于本地集合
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

持久化消费四桶差量，只发增量 SQL，且**顺序固定为 DELETE → UPDATE → INSERT**：

```java
@Repository
public class OrderRepository extends AbstractRepository<Long, Order> {

    @Override
    protected void doUpdate(Order order) {
        orderMapper.update(order);

        TrackedList<OrderItem, Long> items = order.itemsTrace();

        if (!items.getRemovedItems().isEmpty()) {
            List<Long> ids = items.getRemovedItems().stream()
                    .map(OrderItem::id).toList();
            itemMapper.batchDeleteByIds(ids);
        }

        // 改一行：只更新可变字段，不得重写 created_at / created_by
        if (!items.getUpdatedItems().isEmpty()) {
            itemMapper.batchUpdate(items.getUpdatedItems());
        }

        if (!items.getAppendedItems().isEmpty()) {
            itemMapper.batchInsert(order.getEntityId(), items.getAppendedItems());
        }
    }
}
```

> 落库入口不要覆写 `save` / `update` / `insert` / `remove`——`AbstractRepository` 在这四个方法里统一触发 `triggerDataSyncHook`，子类只实现 `doUpdate` / `doInsert` / `doRemove`；`save` 是 `IRepository` 的 `default`，由 `isEntityDelete()` / `isNew()` 路由（详见 [仓储写模型](./repository-write.md)）。

`TrackedMap` 的 `putMap` 按 key 是否在基线分流为 INSERT / UPDATE，消费方式如下：

```java
// 仓储子类内：在 doUpdate（或 doInsert）里消费 TrackedMap 四桶
protected void doUpdate(Product product) {
    productMapper.update(product);

    TrackedMap<String, Attribute> attrs = product.attributesTrace();

    if (!attrs.getInsertedEntries().isEmpty())
        attrMapper.batchInsert(product.getEntityId(), attrs.getInsertedEntries());
    if (!attrs.getUpdatedEntries().isEmpty())
        attrMapper.batchUpdate(product.getEntityId(), attrs.getUpdatedEntries());
    if (!attrs.getRemovedEntries().isEmpty())
        attrMapper.batchDelete(product.getEntityId(), attrs.getRemovedEntries());
}
```

:::: tip 读 API 不触发子查询
`getAppendedItems()` / `getUpdatedItems()` / `getRemovedItems()` / `getInsertedEntries()` / `getUpdatedEntries()` / `getRemovedEntries()` 只读变更桶，**不访问基线**，因此仓储写入阶段不会触发懒加载子查询。`getAllItems()` / `getInitItems()` 访问基线时：首次触发惰性物化（子查询），物化后不再触发、读路径 O(1)。`replace()` / `removeById()` / `alignWith()` 也会触发物化建索引。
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

**惰性物化**：首次访问基线（`getInitCollection()`）时，若其仍为不可变懒加载代理，则触发子查询并物化为内部可变 `ArrayList`（`initMaterialized = true`，一次性拷贝、替换字段引用）。物化后才可对基线做就地修改（replace / removeById / removeAll），读路径 O(1)。

**惰性索引**：首次调用 `replace` / `removeById` / `alignWith` 时，先经惰性物化拿到可变基线，再按 `id()` 建 `initMap` 精确索引。

| 操作 | 触发物化/子查询 | 说明 |
| --- | --- | --- |
| 无参 `new TrackedList<>()` | 否 | `initCollection = 空 ArrayList`，已物化 |
| MyBatis 反射设 `initCollection = proxy` | 否 | 设引用，不读元素 |
| `getAllItems()` / `getInitItems()` | 首次是、之后否 | 首次触发物化；物化后 O(1) |
| `getAppendedItems()` / `getUpdatedItems()` / `getRemovedItems()` | 否 | 只读新增/更新/删除桶，不访问基线 |
| `replace(item)` | 首次是、之后否 | 先物化再触发 `initMap()` 建索引 |
| `removeById(id)` | 首次是、之后否 | 同上 |
| `getInserted/Updated/RemovedEntries()` | 否 | 只读 putMap + removeKeys（TrackedMap） |

:::: tip 惰性索引
`TrackedList` 构造时直接赋引用（不遍历、不拷贝），传入 MyBatis 懒加载代理时不会触发子查询。首次访问基线时才触发子查询并物化为本地可变 `ArrayList`；物化后不再重复触发，读路径 O(1)，就地修改正常执行。
::::

### 4.2 结构差量与字段修改

本容器同时覆盖两类变更：**结构差量**（哪些子行要 INSERT / DELETE）与**同行改字段**（哪些子行要 UPDATE）。

| 业务意图 | 调用 | 落桶 | 落库 |
| --- | --- | --- | --- |
| 新增一行 | `append(item)` | 新增桶 | INSERT |
| 改一行的字段 | `replace(newItem)`（同 id） | 更新桶 | UPDATE 同一行 |
| 删除一行 | `removeById(id)` | 删除桶 | DELETE |
| 整表物理换行 | `clearAndAppend(list)` | 基线全入删除桶 + 入参全入新增桶 | DELETE + INSERT |

**不要**用 `removeById(旧) + append(新)` 表达"改一行"：那是 DELETE + INSERT，会重置审计字段、多一次 IO，并可能撞外键。`TrackedMap` 同理：`put` 同 key 即物理 UPDATE。

### 4.3 行标识定位契约

`TrackedList` 定位基线项时**优先按 `id()` 精确匹配**（走惰性 `initMap`，见类注释"行标识契约"），`update(old, new)`、`replace(item)` 与 `removeById(id)` 均以 `initMap` 按行标识迭代/命中；**命中不到基线的 id 在 `replace` / `append` 中按新增处理**（进新增桶，不落更新桶），因此更新桶内的 id 必在基线。仅在部分需要 `equals()` 的物理移除场景退用 `equals()` 兜底。子项应保证 `equals` / `hashCode` 按 `id()` 等同，否则删除可能误删或漏删。`TrackedMap` 以 key 为唯一索引，无需子项等同性。

### 4.4 读 API 不可变快照

所有读 API 返回不可变快照（`List.copyOf` / `Map.copyOf` / `Set.copyOf`）。调用方拿到的是副本，对返回集合的修改不影响容器内部状态；如需变更集合内容，必须调用容器提供的变更方法（`append` / `replace` / `removeById` / `put` / `remove` 等）。

### 4.5 MyBatis 字段非 final

MyBatis 直接反射设置 `TrackedList.initCollection` / `TrackedMap.initMap` 字段，二者必须为非 final。当前实现已满足，无需额外配置；若自行扩展容器切勿将内部基线字段声明为 `final`。`TrackedList` 的 `getInitCollection()` 为 `protected`，MyBatis 通过反射直接写字段（不经该方法），不会触发物化。

## 5. 异常与错误处理体系

### 5.1 `replace` / `alignWith` 的异常与奇路径

`update(oldItem, newItem)` 自 2.2.0 起 **`@Deprecated`**，且仅做入参校验（新旧 id 不同、或新旧 id 均不在基线及各桶时抛 `IllegalStateException`），**不要再使用**：同 id 改字段直接 `replace(item)`，换行用 `removeById(id) + append(item)` 或 `clearAndAppend(list)`。

`replace(item)` 本身不抛"未命中"异常：id 不在基线且不在任何桶时按新增处理（进新增桶发 INSERT，可能撞唯一键）；因此「改一行」必须先按聚合加载基线。

`alignWith(incoming)` 入参必须是**完整集合**（漏传即删）；传 `null` 抛 `IllegalArgumentException`。

错误用法：新建尚未持久化（无 id）的子项应走 `append`；`replace` 传入未知 id 会被当成新行插入。

### 5.2 错误用法汇总

| 错误用法 | 后果 | 正确做法 |
| --- | --- | --- |
| 用 `removeById(旧) + append(新)` 改一行 | 退化为 DELETE + INSERT，重写审计字段、多一次 IO | 用 `replace(newItem)` |
| 对无 id 的新子项调用 `replace` | id 为空 → 按新增处理（进新增桶） | 新子项用 `append` |
| 不加载基线就直接 `replace` 一个库里已有的行 | 未知 id 按新增，变成 INSERT 并可能撞唯一键 | 先按聚合加载基线再 `replace` |
| 仓储只消费两桶（漏 `getUpdatedItems()`） | **静默丢更新，编译期无任何提示** | 按 DELETE → UPDATE → INSERT 消费四桶 |
| 直接修改读 API 返回的快照集合 | 不影响容器，变更丢失 | 调用 `append` / `replace` / `removeById` / `put` |
| 子项 `equals/hashCode` 不按 id | 删除误删/漏删 | 按 `id()` 实现等同性 |
| `ITrackable.id()` 与 `getEntityId()` 混用 | 行定位错位 | 区分持久化行标识与领域身份 |

## 6. 总结速查

| 概念 | 使用方式 | 最关键约束 |
| --- | --- | --- |
| `ITrackable` | 子项实现 `id()` 返回行标识 | 与 `IEntity.getEntityId()` 不同层次，不可混用 |
| `TrackedList` | `append` / `replace` / `removeById` / `clearAndAppend` / `alignWith` | 构造不遍历（懒加载友好）；首次访问基线惰性物化；`update(old,new)` 已 `@Deprecated` |
| `TrackedMap` | `put` / `putAll` / `remove` / `removeEntry` / `clear` | key 即行标识；同 key `put` = 物理 UPDATE |
| 读 API | `getAppended/Updated/Removed/Init/AllItems`、`getInserted/Updated/RemovedEntries`、`hasPendingChanges` | 均返回不可变快照 |
| MyBatis 集成 | `<association>` 嵌套 `<collection property="initCollection">` | 内部字段非 final；关闭 aggressive 懒加载 |

**下一步阅读**

- [仓储总览](./repository.md)：仓储如何利用变更追踪做增量持久化
- [MyBatis 集成](../integration/mybatis.md)：枚举 / JSON / 集合 TypeHandler 的装配
- [领域建模](./domain-modeling.md)：实体 / 值对象 / 聚合根基础

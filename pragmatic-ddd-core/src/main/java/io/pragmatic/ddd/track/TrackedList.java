package io.pragmatic.ddd.track;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 一对多集合的<b>变更追踪容器</b>，把集合状态拆为 基线 / 新增 / <b>更新</b> / 删除 四个桶，
 * 使持久化按 INSERT / UPDATE / DELETE 增量落库，而非"全删全插"。
 *
 * <h2>行标识契约：{@code T implements ITrackable<ID>}</h2>
 * <p>所有元素必须有唯一的持久化行标识，通过 {@link ITrackable#id()} 获取。
 * 实体返回其 ID，独立表值对象返回其行键（业务键）。</p>
 *
 * <h2>四桶与语义</h2>
 * <ul>
 *   <li>基线：DB 加载态，构造时按引用持有、不遍历；</li>
 *   <li>新增桶（append）：待 INSERT；id 已在基线的对象不走此桶；</li>
 *   <li><b>更新桶（updated）：待 UPDATE</b>——同一个行标识换了字段值，就是"改一行"；</li>
 *   <li>删除桶（remove）：待 DELETE。</li>
 * </ul>
 *
 * <h2>四桶抵消规则</h2>
 * <ul>
 *   <li>新增后删除：直接移出新增桶，不发 DELETE（净零）；</li>
 *   <li>删除后新增：恢复为更新（行还在，只是被改了）；</li>
 *   <li>更新后删除：移出更新桶，进删除桶；</li>
 *   <li>更新后再次更新：覆盖更新桶中的对象。</li>
 * </ul>
 *
 * <h2>物理换行</h2>
 * <p>"改一行"一律发 UPDATE。若要真正换一行（重置自增 ID、重置审计、绕开唯一键），
 * 唯一出口是 {@link #clearAndAppend(List)}：基线全部 DELETE、入参全部 INSERT，
 * 允许同一 id 同时出现在删除桶与新增桶（先删后插）。</p>
 *
 * <h2>顺序契约</h2>
 * <p>替换不改变元素位置；新增追加到尾部；删除不影响其余元素相对顺序；
 * {@link #getAllItems()} = 基线顺序（原位替换后）+ 新增顺序。</p>
 *
 * <h2>惰性 initCollection（MyBatis 懒加载代理友好）</h2>
 * <p>构造器将基线列表直接赋引用（不遍历、不拷贝），传入 MyBatis 懒加载代理时不会触发子查询。
 * 首次真正需要基线数据（按 id 定位或读全量视图）时才物化为内部可变 {@code ArrayList}。</p>
 *
 * <h2>适用对象</h2>
 * <p>本容器只针对<b>有独立 DB 行的对象类型</b>（实体或独立表值对象），
 * 不处理基础类型（{@code String}/{@code Integer}）或无身份的内嵌值对象；
 * 内嵌值对象的集合整体随父表替换，无需本容器。</p>
 *
 * @param <T>  元素类型，必须实现 {@link ITrackable}
 * @param <ID> 行标识类型
 * @author wizard-lee
 */
public class TrackedList<T extends ITrackable<ID>, ID> {

    // ===== 基线 =====
    private List<T> initCollection; // 非 final，供 MyBatis 反射设置

    // ===== 新增桶：待 INSERT（保持调用顺序；非空 id 参与去重）=====
    private final List<T> appendList = new ArrayList<>();
    private final Set<ID> appendIds = new HashSet<>();

    // ===== 更新桶：待 UPDATE（按行标识定位，保持首次进入顺序）=====
    private final Map<ID, T> updatedMap = new LinkedHashMap<>();

    // ===== 删除桶：待 DELETE =====
    private final Map<ID, T> removedMap = new LinkedHashMap<>();

    // ===== 惰性物化标记 =====
    private boolean initMaterialized;

    // ===== 惰性行标识索引 =====
    private Map<ID, T> initMap;

    // ===== 构造器 =====

    /** 空基线。 */
    public TrackedList() {
        this.initCollection = new ArrayList<>();
    }

    /**
     * 带基线构造器。
     * <p>直接赋引用，不遍历——MyBatis 懒加载代理原样传入，不会触发子查询。</p>
     *
     * @param init 从 DB 加载的基线集合
     */
    public TrackedList(List<T> init) {
        this.initCollection = init;
    }

    // ===== 变更 API =====

    /**
     * 新增一个子项（发 INSERT）。
     *
     * <p>若该 id 已在基线（或删除桶中且属于基线），按"改一行"路由到更新桶，
     * 避免重复 INSERT 撞主键。</p>
     *
     * <p>物理换行（{@link #clearAndAppend(List)}）之后，同一 id 会同时存在于新增桶与删除桶；
     * 此时 {@code append} 替换的是<b>待插入的新行</b>（删除桶保持不变，旧行照常 DELETE），
     * 与 {@link #replace(Object)} 一致，不再复活旧行。</p>
     *
     * @param item 待新增的子项
     */
    public void append(T item) {
        Optional.ofNullable(item.id()).ifPresentOrElse(
                id -> this.appendWithId(id, item),
                () -> this.appendList.add(item));
    }

    /** 批量新增。 */
    public void append(List<T> items) {
        items.forEach(this::append);
    }

    /**
     * 按行标识替换集合中的条目：命中基线 / 更新桶发 UPDATE，命中新增桶替换待插入行，
     * 命中删除桶则复活（行还在，只是被改了），不改变元素在集合中的位置。
     *
     * <p>id 为空，或 id 不在基线且不在任何桶时按新增处理（进新增桶、发 INSERT）——
     * 模式一下新行落库前尚无 id，模式二下调用方也可能直接传入预生成 id 的新对象。
     * 需要"整表物理换行"（重置自增 id / 审计字段 / 绕开唯一键）时不要用本方法，
     * 改用 {@link #clearAndAppend(List)}。</p>
     *
     * @param item 携带行标识的新对象
     */
    public void replace(T item) {
        Optional.ofNullable(item.id()).ifPresentOrElse(
                id -> this.replaceWithId(id, item),
                () -> this.appendList.add(item));
    }

    /**
     * 用 {@code newItem} 替换 {@code oldItem}。
     *
     * @param oldItem 被替换的旧对象
     * @param newItem 新对象，行标识必须与旧对象相同
     * @throws IllegalStateException 新旧行标识不同，或旧标识不在基线/各桶中
     * @deprecated 同 id 请直接用 {@link #replace(Object)}；换行请用
     * {@link #removeById(Object)} + {@link #append(Object)} 或 {@link #clearAndAppend(List)}。
     */
    @Deprecated(since = "2.2.0")
    public void update(T oldItem, T newItem) {
        if (!Objects.equals(oldItem.id(), newItem.id())) {
            throw new IllegalStateException(
                    "update(old, new) 要求新旧行标识相同：old.id()=[" + oldItem.id()
                            + "], new.id()=[" + newItem.id()
                            + "]，换行请用 removeById + append 或 clearAndAppend");
        }
        boolean known = this.updatedMap.containsKey(newItem.id())
                || this.appendIds.contains(newItem.id())
                || this.removedMap.containsKey(newItem.id())
                || this.initMap().containsKey(newItem.id());
        if (!known) {
            throw new IllegalStateException(
                    "newItem.id()=[" + newItem.id() + "] not found in init collection or buckets");
        }
        this.replace(newItem);
    }

    /**
     * 按行标识移除子项（发 DELETE）。
     * <p>新增桶中的项直接移除（净零，不发 DELETE）；已更新的项移入删除桶。</p>
     *
     * @param id 行标识；为 null 或不存在时幂等返回
     */
    public void removeById(ID id) {
        if (id == null) {
            return;
        }
        if (this.appendIds.remove(id)) {
            this.appendList.removeIf(item -> Objects.equals(item.id(), id));
            return;
        }
        T updated = this.updatedMap.remove(id);
        T base = this.initMap().get(id);
        if (base != null) {
            this.removedMap.put(id, base);
            return;
        }
        if (updated != null) {
            this.removedMap.put(id, updated);
        }
    }

    /** 清理所有子项（基线全移入删除桶，清空新增与更新桶）。 */
    public void removeAll() {
        this.getInitCollection().forEach(item -> {
            Optional.ofNullable(item.id()).ifPresent(id -> this.removedMap.put(id, item));
        });
        this.appendList.clear();
        this.appendIds.clear();
        this.updatedMap.clear();
    }

    /**
     * 全量替换：当前所有基线移入删除桶，清空新增/更新桶，{@code items} 全部进入新增桶。
     * <p>这是"物理换行"的唯一出口：允许同一 id 同时出现在删除桶与新增桶（先删后插）。</p>
     *
     * @param items 新的子项集合
     */
    public void clearAndAppend(List<T> items) {
        this.removeAll();
        items.forEach(this::appendUnrouted);
    }

    /**
     * 以入参为准对齐集合：基线中不在入参的删除、入参中与基线同标识的原位替换、其余新增。
     *
     * <p>入参必须是<b>完整集合</b>，漏传的项会被删除。同一行标识在入参中重复时以最后一条为准。</p>
     *
     * @param incoming 完整的目标集合
     * @throws IllegalArgumentException 入参为 null
     */
    public void alignWith(List<T> incoming) {
        if (incoming == null) {
            throw new IllegalArgumentException("alignWith(incoming) 的 incoming 不能为 null");
        }
        Set<ID> desiredIds = new HashSet<>();
        incoming.stream()
                .map(T::id)
                .filter(Objects::nonNull)
                .forEach(desiredIds::add);

        // 新增桶尚未落库，直接按入参重建
        this.appendList.clear();
        this.appendIds.clear();

        this.getInitCollection().stream()
                .map(T::id)
                .filter(Objects::nonNull)
                .filter(id -> !desiredIds.contains(id))
                .toList()
                .forEach(this::removeById);

        incoming.forEach(this::replaceOrAppend);
    }

    // ===== 读 API =====

    /** 待 INSERT 的子项。 */
    public List<T> getAppendedItems() {
        return List.copyOf(this.appendList);
    }

    /** 待 UPDATE 的子项。 */
    public List<T> getUpdatedItems() {
        return List.copyOf(this.updatedMap.values());
    }

    /** 待 DELETE 的子项。 */
    public List<T> getRemovedItems() {
        return List.copyOf(this.removedMap.values());
    }

    /**
     * 当前逻辑视图：基线（原位替换、跳过已删除）+ 新增，顺序见类注释「顺序契约」。
     */
    public List<T> getAllItems() {
        List<T> all = new ArrayList<>(this.getInitCollection().size() + this.appendList.size());
        for (T item : this.getInitCollection()) {
            ID id = item.id();
            if (id != null && this.removedMap.containsKey(id)) {
                continue;
            }
            all.add(Optional.ofNullable(id).map(this.updatedMap::get).orElse(item));
        }
        all.addAll(this.appendList);
        return List.copyOf(all);
    }

    /** 基线（DB 加载时的原貌，不含本次新增）。 */
    public List<T> getInitItems() {
        return List.copyOf(this.getInitCollection());
    }

    /** 是否还有未落库的变更（三个变更桶是否全空）。 */
    public boolean hasPendingChanges() {
        return !this.appendList.isEmpty() || !this.updatedMap.isEmpty() || !this.removedMap.isEmpty();
    }

    /**
     * 基线物理集合，惰性物化。
     * <p>首次访问时若基线仍为 MyBatis 懒加载代理，则触发子查询并物化为内部可变
     * {@code ArrayList}（一次性拷贝、替换字段引用）。</p>
     *
     * @return 基线集合
     */
    protected List<T> getInitCollection() {
        if (this.initCollection == null) {
            this.initCollection = new ArrayList<>();
            this.initMaterialized = true;
        } else if (!this.initMaterialized) {
            this.initCollection = new ArrayList<>(this.initCollection);
            this.initMaterialized = true;
        }
        return this.initCollection;
    }

    // ===== 内部实现 =====

    private Map<ID, T> initMap() {
        if (this.initMap == null) {
            this.initMap = new LinkedHashMap<>();
            this.getInitCollection().forEach(item -> Optional.ofNullable(item.id())
                    .ifPresent(id -> this.initMap.put(id, item)));
        }
        return this.initMap;
    }

    private void appendWithId(ID id, T item) {
        if (this.updatedMap.containsKey(id)) {
            this.updatedMap.put(id, item);
            return;
        }
        // 新增桶优先于删除桶：clearAndAppend 物理换行后同一 id 同时在两桶，此时要改的是待插入的新行
        if (this.appendIds.contains(id)) {
            this.replaceInAppend(id, item);
            return;
        }
        if (this.removedMap.remove(id) != null) {
            this.routeAfterRevive(id, item);
            return;
        }
        if (this.initMap().containsKey(id)) {
            this.updatedMap.put(id, item);
            return;
        }
        this.appendList.add(item);
        this.appendIds.add(id);
    }

    private void replaceWithId(ID id, T item) {
        // 新增桶优先：clearAndAppend 物理换行后同一 id 同时在删除桶与新增桶，此时要改的是待插入的新行
        if (this.appendIds.contains(id)) {
            this.replaceInAppend(id, item);
            return;
        }
        if (this.removedMap.remove(id) != null) {
            this.routeAfterRevive(id, item);
            return;
        }
        // 未命中任何桶：按"新增"处理，交由统一新增路由裁决（基线内转更新、基线外进新增桶）
        this.appendWithId(id, item);
    }

    private void routeAfterRevive(ID id, T item) {
        if (this.initMap().containsKey(id)) {
            this.updatedMap.put(id, item);
            return;
        }
        this.appendList.add(item);
        this.appendIds.add(id);
    }

    private void replaceInAppend(ID id, T item) {
        for (int index = 0; index < this.appendList.size(); index++) {
            if (Objects.equals(this.appendList.get(index).id(), id)) {
                this.appendList.set(index, item);
                return;
            }
        }
        this.appendList.add(item);
        this.appendIds.add(id);
    }

    private void replaceOrAppend(T item) {
        if (item.id() == null) {
            this.appendUnrouted(item);
            return;
        }
        boolean exists = this.updatedMap.containsKey(item.id())
                || this.removedMap.containsKey(item.id())
                || this.initMap().containsKey(item.id());
        if (exists) {
            this.replace(item);
            return;
        }
        this.append(item);
    }

    /** 不参与路由的追加：clearAndAppend 的物理换行语义专用。 */
    private void appendUnrouted(T item) {
        this.appendList.add(item);
        Optional.ofNullable(item.id()).ifPresent(this.appendIds::add);
    }
}
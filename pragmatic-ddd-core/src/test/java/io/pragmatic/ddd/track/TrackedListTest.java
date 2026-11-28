package io.pragmatic.ddd.track;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * TrackedList 单元测试（自 base/test1 迁入，迁 JUnit5 + AssertJ）。
 *
 * 注意：TrackedList 构造器按引用持有基线集合并就地变更（设计用于 MyBatis 懒加载代理），
 * 因此传入的基线集合必须是可变 List（这里用 {@link #items} 辅助方法包装）。
 */
class TrackedListTest {

    // ===== 测试辅助 =====

    /**
     * 包级可见测试夹具：实现 ITrackable，按 id 判定相等（非 BrokenRuleRegistry 子类，无需 public）。
     *
     * @author wizard-lee
     */
    static class TestItem implements ITrackable<String> {
        final String id;
        final String label;

        TestItem(String id, String label) {
            this.id = id;
            this.label = label;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof TestItem other)) return false;
            return id.equals(other.id);
        }

        @Override
        public int hashCode() {
            return id.hashCode();
        }

        @Override
        public String toString() {
            return "Item(" + id + "," + label + ")";
        }
    }

    static TestItem item(String id, String label) {
        return new TestItem(id, label);
    }

    /** 返回可变 List，供 TrackedList 构造器按引用持有并就地变更。 */
    @SafeVarargs
    static List<TestItem> items(TestItem... items) {
        return new ArrayList<>(Arrays.asList(items));
    }

    // ===== 构造器 + 变更 =====

    @Test
    void emptyConstructor_appendThenClearAndAppend() {
        TrackedList<TestItem, String> list = new TrackedList<>();

        list.append(item("1", "a"));
        list.append(item("2", "b"));

        assertThat(list.getAllItems()).hasSize(2);
        assertThat(list.getAppendedItems()).hasSize(2);

        list.clearAndAppend(items(item("3", "c"), item("4", "d")));

        assertThat(list.getAllItems()).hasSize(2);
        assertThat(list.getAppendedItems()).hasSize(2);
    }

    @Test
    void initWithList_appendThenGetAllItems() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a"), item("2", "b")));

        list.append(item("3", "c"));
        list.append(item("4", "d"));

        assertThat(list.getAllItems()).hasSize(4);
        assertThat(list.getAppendedItems()).hasSize(2);
    }

    @Test
    void removeAll_movesInitToRemoveAndClearsAppend() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a"), item("2", "b")));

        list.append(item("3", "c"));
        list.removeAll();
        list.append(item("4", "d"));

        assertThat(list.getRemovedItems()).hasSize(2);
        assertThat(list.getAppendedItems()).hasSize(1);
        assertThat(list.getAllItems()).hasSize(1);
    }

    @Test
    void append_onExistingId_routesToUpdated() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a"), item("2", "b")));

        list.append(item("1", "a_dup")); // id=1 已在基线：按「改一行」路由到更新桶

        assertThat(list.getAppendedItems()).isEmpty();
        assertThat(list.getUpdatedItems()).hasSize(1);
        assertThat(list.getRemovedItems()).isEmpty();
        assertThat(list.getAllItems()).extracting(i -> i.label).containsExactly("a_dup", "b");
    }

    @Test
    void update_sameId_movesToUpdatedWithoutChangingOrder() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a"), item("2", "b"), item("3", "c")));

        list.update(item("2", "whatever"), item("2", "b_updated"));

        assertThat(list.getRemovedItems()).isEmpty();
        assertThat(list.getAppendedItems()).isEmpty();
        assertThat(list.getUpdatedItems()).extracting(i -> i.label).containsExactly("b_updated");
        assertThat(list.getAllItems()).extracting(i -> i.id).containsExactly("1", "2", "3");
        assertThat(list.getAllItems()).extracting(i -> i.label).containsExactly("a", "b_updated", "c");
    }

    @Test
    void update_differentId_throwsIllegalStateException() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a")));

        assertThatThrownBy(() -> list.update(item("1", "a"), item("2", "b")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("removeById");
    }

    @Test
    void update_nonExistingId_throwsIllegalStateException() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a")));
        assertThatThrownBy(() -> list.update(item("99", "ghost"), item("99", "nobody")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void clearAndAppend_movesInitToRemoveAndAppendsNew() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a"), item("2", "b")));

        list.clearAndAppend(items(item("3", "x"), item("4", "y")));

        assertThat(list.getRemovedItems()).hasSize(2);
        assertThat(list.getAllItems()).hasSize(2); // 仅含 append 项
        assertThat(list.getAppendedItems()).hasSize(2);
    }

    // ===== 读 API =====

    @Test
    void getInitItems_returnsBaselineSnapshot() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a"), item("2", "b")));
        list.append(item("3", "c"));

        assertThat(list.getInitItems()).extracting(i -> i.id).containsExactly("1", "2");
    }

    @Test
    void append_batchAddsAllToAppend() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a")));

        list.append(items(item("2", "b"), item("3", "c")));

        assertThat(list.getAppendedItems()).hasSize(2);
        assertThat(list.getAppendedItems()).extracting(i -> i.id).containsExactly("2", "3");
    }

    // ===== 不可变契约 =====

    @Test
    void getAppendedItems_isImmutable() {
        TrackedList<TestItem, String> list = new TrackedList<>();
        list.append(item("1", "a"));
        assertThatThrownBy(() -> list.getAppendedItems().add(item("2", "b")))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void getRemovedItems_isImmutable() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a")));
        list.removeAll();
        assertThatThrownBy(() -> list.getRemovedItems().add(item("1", "a")))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void getAllItems_isImmutable() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a")));
        assertThatThrownBy(() -> list.getAllItems().add(item("2", "b")))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void getAllItems_preservesInitThenAppendOrder() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a"), item("2", "b")));
        list.append(item("3", "c"));
        list.append(item("4", "d"));

        assertThat(list.getAllItems()).extracting(i -> i.id).containsExactly("1", "2", "3", "4");
    }

    @Test
    void replace_unknownId_appendsInsert() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a"), item("2", "b")));

        list.replace(item("9", "extra")); // id 不在基线、不在任何桶：按新增处理

        assertThat(list.getAppendedItems()).extracting(i -> i.id).containsExactly("9");
        assertThat(list.getUpdatedItems()).isEmpty();
        assertThat(list.getRemovedItems()).isEmpty();
        assertThat(list.hasPendingChanges()).isTrue();
    }

    @Test
    void replace_unknownId_isVisibleInAllItems() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a"), item("2", "b")));

        list.replace(item("9", "extra"));

        assertThat(list.getAllItems()).extracting(i -> i.id).containsExactly("1", "2", "9");
        assertThat(list.getAllItems()).extracting(i -> i.label).containsExactly("a", "b", "extra");
    }

    @Test
    void replace_unknownIdTwice_lastWins() {
        TrackedList<TestItem, String> list = new TrackedList<>();

        list.replace(item("9", "first"));
        list.replace(item("9", "second"));

        assertThat(list.getAppendedItems()).hasSize(1);
        assertThat(list.getAppendedItems().get(0).label).isEqualTo("second");
        assertThat(list.getUpdatedItems()).isEmpty();
    }

    @Test
    void replace_unknownId_thenRemoveById_isNetZero() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a")));

        list.replace(item("9", "extra"));
        list.removeById("9");

        assertThat(list.getAppendedItems()).isEmpty();
        assertThat(list.getUpdatedItems()).isEmpty();
        assertThat(list.getRemovedItems()).isEmpty();
        assertThat(list.hasPendingChanges()).isFalse();
    }

    @Test
    void replace_afterClearAndAppend_replacesAppendedRow() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a"), item("2", "b")));

        list.clearAndAppend(items(item("1", "a_relaunched")));
        list.replace(item("1", "a_relaunched_v2"));

        // 物理换行不被破坏：改的是待插入的新行，基线旧行仍在删除桶
        assertThat(list.getAppendedItems()).extracting(i -> i.label).containsExactly("a_relaunched_v2");
        assertThat(list.getUpdatedItems()).isEmpty();
        assertThat(list.getRemovedItems()).extracting(i -> i.id).containsExactly("1", "2");
        assertThat(list.getAllItems()).extracting(i -> i.label).containsExactly("a_relaunched_v2");
    }

    @Test
    void append_afterClearAndAppend_replacesAppendedRow() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a"), item("2", "b")));

        list.clearAndAppend(items(item("1", "a_relaunched")));
        list.append(item("1", "a_relaunched_v2"));

        // 物理换行后 append 同 id：改的是待插入的新行，不再复活旧行
        assertThat(list.getAppendedItems()).extracting(i -> i.label).containsExactly("a_relaunched_v2");
        assertThat(list.getUpdatedItems()).isEmpty();
    }

    @Test
    void append_afterClearAndAppend_keepsRemoveBucket() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a"), item("2", "b")));

        list.clearAndAppend(items(item("1", "a_relaunched")));
        list.append(item("1", "a_relaunched_v2"));

        // 旧行仍要 DELETE：删除桶不得被 append 摘掉该 id
        assertThat(list.getRemovedItems()).extracting(i -> i.id).containsExactly("1", "2");
    }

    @Test
    void append_afterClearAndAppend_noDuplicateInAllItems() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a"), item("2", "b")));

        list.clearAndAppend(items(item("1", "a_relaunched")));
        list.append(item("1", "a_relaunched_v2"));

        assertThat(list.getAllItems()).extracting(i -> i.id).containsExactly("1");
        assertThat(list.getAllItems()).extracting(i -> i.label).containsExactly("a_relaunched_v2");
    }

    @Test
    void append_afterClearAndAppend_unknownId_appendsTail() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a")));

        list.clearAndAppend(items(item("1", "a_relaunched")));
        list.append(item("9", "extra"));

        assertThat(list.getAppendedItems()).extracting(i -> i.id).containsExactly("1", "9");
        assertThat(list.getRemovedItems()).extracting(i -> i.id).containsExactly("1");
    }

    @Test
    void append_afterClearAndAppend_thenRemoveById_isDeleteOnly() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a")));

        list.clearAndAppend(items(item("1", "a_relaunched")));
        list.append(item("1", "a_relaunched_v2"));
        list.removeById("1");

        assertThat(list.getAppendedItems()).isEmpty();
        assertThat(list.getUpdatedItems()).isEmpty();
        assertThat(list.getRemovedItems()).extracting(i -> i.id).containsExactly("1");
    }

    @Test
    void update_thenAppendSameId_overridesUpdated() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a"), item("2", "b"), item("3", "c")));

        list.update(item("2", "whatever"), item("2", "b2"));
        list.append(item("2", "b3")); // 已更新，再 append 同 id → 覆盖更新值

        assertThat(list.getRemovedItems()).isEmpty();
        assertThat(list.getAppendedItems()).isEmpty();
        assertThat(list.getUpdatedItems()).extracting(i -> i.label).containsExactly("b3");
        assertThat(list.getAllItems()).extracting(i -> i.id).containsExactly("1", "2", "3");
    }

    // ===== 方案 C：不可变基线（等价 MyBatis 懒加载代理）惰性物化 =====

    @Test
    void update_withImmutableInit_stillWorks() {
        TrackedList<TestItem, String> list = new TrackedList<>(List.of(item("1", "a"), item("2", "b"), item("3", "c")));

        list.update(item("2", "whatever"), item("2", "b_updated"));

        assertThat(list.getUpdatedItems()).hasSize(1);
        assertThat(list.getUpdatedItems().get(0).label).isEqualTo("b_updated");
        assertThat(list.getAllItems()).extracting(i -> i.id).containsExactly("1", "2", "3");
    }

    @Test
    void removeAll_withImmutableInit_stillWorks() {
        TrackedList<TestItem, String> list = new TrackedList<>(List.of(item("1", "a"), item("2", "b")));
        list.append(item("3", "c"));
        list.removeAll();
        list.append(item("4", "d"));

        assertThat(list.getRemovedItems()).extracting(i -> i.id).containsExactly("1", "2");
        assertThat(list.getAppendedItems()).extracting(i -> i.id).containsExactly("4");
        assertThat(list.getAllItems()).extracting(i -> i.id).containsExactly("4");
    }

    @Test
    void clearAndAppend_withImmutableInit_stillWorks() {
        TrackedList<TestItem, String> list = new TrackedList<>(List.of(item("1", "a"), item("2", "b")));

        list.clearAndAppend(List.of(item("3", "x"), item("4", "y")));

        assertThat(list.getRemovedItems()).extracting(i -> i.id).containsExactly("1", "2");
        assertThat(list.getAppendedItems()).extracting(i -> i.id).containsExactly("3", "4");
        assertThat(list.getAllItems()).extracting(i -> i.id).containsExactly("3", "4");
    }

    @Test
    void getInitItems_withImmutableInit_returnsBaseline() {
        TrackedList<TestItem, String> list = new TrackedList<>(List.of(item("1", "a"), item("2", "b")));
        list.append(item("3", "c"));

        assertThat(list.getInitItems()).extracting(i -> i.id).containsExactly("1", "2");
        assertThat(list.getAllItems()).extracting(i -> i.id).containsExactly("1", "2", "3");
    }

    // ===== 四桶：替换 / 抵消 / 顺序 =====

    @Test
    void replace_keepsElementPosition() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a"), item("2", "b"), item("3", "c")));

        list.replace(item("2", "b_new"));

        assertThat(list.getUpdatedItems()).hasSize(1);
        assertThat(list.getAppendedItems()).isEmpty();
        assertThat(list.getAllItems()).extracting(i -> i.id).containsExactly("1", "2", "3");
        assertThat(list.getAllItems()).extracting(i -> i.label).containsExactly("a", "b_new", "c");
    }

    @Test
    void removeThenAppend_sameId_becomesUpdated() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a"), item("2", "b")));

        list.removeById("2");
        list.append(item("2", "b2"));

        assertThat(list.getRemovedItems()).isEmpty();
        assertThat(list.getAppendedItems()).isEmpty();
        assertThat(list.getUpdatedItems()).extracting(i -> i.label).containsExactly("b2");
        assertThat(list.getAllItems()).extracting(i -> i.id).containsExactly("1", "2");
    }

    @Test
    void appendThenRemoveById_isNetZero() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a")));

        list.append(item("9", "extra"));
        list.removeById("9");

        assertThat(list.getAppendedItems()).isEmpty();
        assertThat(list.getRemovedItems()).isEmpty();
        assertThat(list.hasPendingChanges()).isFalse();
    }

    @Test
    void removeById_onUpdated_movesRowToRemoved() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a"), item("2", "b")));

        list.replace(item("2", "b2"));
        list.removeById("2");

        assertThat(list.getUpdatedItems()).isEmpty();
        assertThat(list.getRemovedItems()).extracting(i -> i.id).containsExactly("2");
        assertThat(list.getAllItems()).extracting(i -> i.id).containsExactly("1");
    }

    // ===== alignWith =====

    @Test
    void alignWith_alignsBaselineToIncoming() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a"), item("2", "b"), item("3", "c")));

        list.alignWith(items(item("1", "a1"), item("3", "c1"), item("4", "d")));

        assertThat(list.getRemovedItems()).extracting(i -> i.id).containsExactly("2");
        assertThat(list.getUpdatedItems()).extracting(i -> i.id).containsExactly("1", "3");
        assertThat(list.getAppendedItems()).extracting(i -> i.id).containsExactly("4");
        assertThat(list.getAllItems()).extracting(i -> i.id).containsExactly("1", "3", "4");
        assertThat(list.getAllItems()).extracting(i -> i.label).containsExactly("a1", "c1", "d");
    }

    @Test
    void alignWith_duplicateId_lastWins() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a")));

        list.alignWith(items(item("1", "v1"), item("1", "v2")));

        assertThat(list.getUpdatedItems()).hasSize(1);
        assertThat(list.getUpdatedItems().get(0).label).isEqualTo("v2");
        assertThat(list.getRemovedItems()).isEmpty();
    }

    @Test
    void alignWith_nullId_appendsNewRow() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a")));

        list.alignWith(items(item("1", "a"), item(null, "new")));

        assertThat(list.getAppendedItems()).hasSize(1);
        assertThat(list.getAppendedItems().get(0).label).isEqualTo("new");
    }

    @Test
    void alignWith_emptyList_removesAll() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a"), item("2", "b")));

        list.alignWith(List.of());

        assertThat(list.getRemovedItems()).extracting(i -> i.id).containsExactly("1", "2");
        assertThat(list.getAllItems()).isEmpty();
    }

    @Test
    void alignWith_null_throws() {
        TrackedList<TestItem, String> list = new TrackedList<>();

        assertThatThrownBy(() -> list.alignWith(null)).isInstanceOf(IllegalArgumentException.class);
    }

    // ===== 物理换行：唯一出口 =====

    @Test
    void clearAndAppend_sameId_appearsInRemoveAndAppend() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a"), item("2", "b")));

        list.clearAndAppend(items(item("1", "a2"), item("3", "c")));

        assertThat(list.getRemovedItems()).extracting(i -> i.id).containsExactly("1", "2");
        assertThat(list.getAppendedItems()).extracting(i -> i.id).containsExactly("1", "3");
        assertThat(list.getAllItems()).extracting(i -> i.id).containsExactly("1", "3");
    }

    @Test
    void getUpdatedItems_isImmutable() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a")));
        list.replace(item("1", "a2"));

        assertThatThrownBy(() -> list.getUpdatedItems().add(item("2", "b")))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void hasPendingChanges_tracksAllBuckets() {
        TrackedList<TestItem, String> list = new TrackedList<>(items(item("1", "a")));
        assertThat(list.hasPendingChanges()).isFalse();

        list.replace(item("1", "a2"));
        assertThat(list.hasPendingChanges()).isTrue();

        list.removeAll();
        assertThat(list.hasPendingChanges()).isTrue();
    }
}

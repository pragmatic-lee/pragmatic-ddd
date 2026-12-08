package io.pragmatic.ddd.application.batch;

import java.util.List;

/**
 * 批处理结果：按注册顺序保序的三组明细与汇总计数，整体不可变。
 *
 * @param <K> 批项键类型
 * @param <V> 批项成功产物类型
 * @author wizard-lee
 */
public record BatchResult<K, V>(
        List<BatchItemOutcome.Success<K, V>> succeeded,
        List<BatchItemOutcome.Skipped<K, V>> skipped,
        List<BatchItemOutcome.Failed<K, V>> failed) {

    /** 构造不可变结果。 */
    public BatchResult {
        succeeded = List.copyOf(succeeded);
        skipped = List.copyOf(skipped);
        failed = List.copyOf(failed);
    }

    /** 返回批项总数（含被去重跳过的项）。 */
    public int total() {
        return succeeded.size() + skipped.size() + failed.size();
    }

    /** 是否全部成功（无跳过、无失败）。 */
    public boolean allSucceeded() {
        return skipped.isEmpty() && failed.isEmpty();
    }
}

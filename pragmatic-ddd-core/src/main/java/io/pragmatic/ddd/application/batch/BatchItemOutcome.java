package io.pragmatic.ddd.application.batch;

/**
 * 批项终态：成功 / 跳过 / 失败三选一，由任务执行后产生。
 *
 * @param <K> 批项键类型
 * @param <V> 批项成功产物类型
 * @author wizard-lee
 */
public sealed interface BatchItemOutcome<K, V>
        permits BatchItemOutcome.Success, BatchItemOutcome.Skipped, BatchItemOutcome.Failed {

    /** 返回批项键，供回调与结果消费统一取用。 */
    K key();

    /** 成功终态：携带批项产物。 */
    record Success<K, V>(K key, V value) implements BatchItemOutcome<K, V> {
    }

    /** 跳过终态：携带跳过原因，不写库、不发事件。 */
    record Skipped<K, V>(K key, String reason) implements BatchItemOutcome<K, V> {
    }

    /** 失败终态：携带原始异常；框架不区分异常类型。 */
    record Failed<K, V>(K key, Throwable cause) implements BatchItemOutcome<K, V> {
    }

    /** 构造成功终态。 */
    static <K, V> BatchItemOutcome<K, V> success(K key, V value) {
        return new Success<>(key, value);
    }

    /** 构造跳过终态。 */
    static <K, V> BatchItemOutcome<K, V> skipped(K key, String reason) {
        return new Skipped<>(key, reason);
    }

    /** 构造失败终态。 */
    static <K, V> BatchItemOutcome<K, V> failed(K key, Throwable cause) {
        return new Failed<>(key, cause);
    }
}

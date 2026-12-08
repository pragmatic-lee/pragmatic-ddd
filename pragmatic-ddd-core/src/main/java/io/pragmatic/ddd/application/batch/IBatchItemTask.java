package io.pragmatic.ddd.application.batch;

/**
 * 批项任务契约：由业务侧描述单个批项的加载、判定与执行逻辑。
 *
 * @param <K> 批项键类型
 * @param <V> 批项成功产物类型
 * @author wizard-lee
 */
@FunctionalInterface
public interface IBatchItemTask<K, V> {

    /**
     * 执行单个批项，返回成功 / 跳过 / 失败三态之一。
     *
     * @param context 批项上下文，提供框架执行原语
     * @return 批项终态
     */
    BatchItemOutcome<K, V> run(IBatchItemContext context);
}

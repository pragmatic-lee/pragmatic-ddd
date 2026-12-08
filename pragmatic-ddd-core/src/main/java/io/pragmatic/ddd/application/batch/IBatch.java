package io.pragmatic.ddd.application.batch;

import io.pragmatic.ddd.base.AggregateRoot;
import io.pragmatic.ddd.base.IRule;
import io.pragmatic.ddd.repository.IRepository;

import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * 批处理契约：以 begin → register → commit 三阶段编排一批独立事务的批项。
 *
 * @param <K> 批项去重键类型
 * @param <V> 批项成功产物类型
 * @author wizard-lee
 */
public interface IBatch<K, V> {

    /**
     * 注册标准批项：聚合已由调用方加载，无执行前跳过判定。
     *
     * @param <ID>          聚合根标识类型
     * @param <T>           聚合根类型
     * @param key           批项去重键
     * @param aggregateRoot 目标聚合根
     * @param rule          业务规则，为 null 时视为无规则约束
     * @param repository    仓储
     * @param domainLogic   领域逻辑
     * @return 当前批次，便于连续注册
     */
    <ID, T extends AggregateRoot<ID>> IBatch<K, V> register(
            K key,
            T aggregateRoot,
            IRule<?> rule,
            IRepository<ID, T> repository,
            Consumer<T> domainLogic);

    /**
     * 注册任务批项：适用于需要自行加载聚合、合并数据并按状态跳过的场景。
     *
     * @param key  批项去重键
     * @param task 批项任务
     * @return 当前批次，便于连续注册
     */
    IBatch<K, V> register(K key, IBatchItemTask<K, V> task);

    /**
     * 注册逐项完成回调：每个批项产生终态时触发，用于流式进度推送。
     * 回调在工作线程上同步执行，不得在其中做阻塞或耗时操作。
     *
     * @param callback 逐项回调
     * @return 当前批次
     */
    IBatch<K, V> onItemComplete(Consumer<BatchItemOutcome<K, V>> callback);

    /**
     * 提交批次：按注册顺序执行全部批项，阻塞至全部完成并返回逐项结果。
     * 本方法只能调用一次。
     *
     * @return 批结果
     */
    BatchResult<K, V> commit();

    /**
     * 异步提交：立即返回，不阻塞调用方；全部完成后由 Future 交付结果。
     * 与 onItemComplete 配合可实现流式结果交付。
     *
     * @return 异步结果
     */
    CompletableFuture<BatchResult<K, V>> commitAsync();
}

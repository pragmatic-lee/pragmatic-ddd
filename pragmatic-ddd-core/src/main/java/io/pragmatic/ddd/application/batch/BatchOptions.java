package io.pragmatic.ddd.application.batch;

import java.util.Objects;
import java.util.concurrent.Executor;

/**
 * 批处理执行策略：模式、并发度与执行器。
 *
 * @param mode           执行模式
 * @param maxConcurrency 最大并发数
 * @param executor       任务执行器
 * @param maxInFlight    最大在途数（本期由执行器有界队列与并发度共同承担）
 * @author wizard-lee
 */
public record BatchOptions(BatchMode mode, int maxConcurrency, Executor executor, int maxInFlight) {

    /** 构造执行策略，校验各参数合法性。 */
    public BatchOptions {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(executor, "executor");
        if (maxConcurrency < 1) {
            throw new IllegalArgumentException("maxConcurrency must be at least 1");
        }
        if (maxInFlight < 1) {
            throw new IllegalArgumentException("maxInFlight must be at least 1");
        }
    }

    /** 串行策略：直接在当前线程执行。 */
    public static BatchOptions sequential() {
        return new BatchOptions(BatchMode.SEQUENTIAL, 1, Runnable::run, 1);
    }

    /** 使用框架默认线程池的并行策略。 */
    public static BatchOptions parallel(int maxConcurrency) {
        return new BatchOptions(
                BatchMode.PARALLEL,
                maxConcurrency,
                BatchExecutors.defaultExecutor(),
                maxConcurrency * 2);
    }

    /** 使用调用方注入执行器的并行策略。 */
    public static BatchOptions parallel(Executor executor, int maxConcurrency) {
        return new BatchOptions(
                BatchMode.PARALLEL,
                maxConcurrency,
                Objects.requireNonNull(executor, "executor"),
                maxConcurrency * 2);
    }
}

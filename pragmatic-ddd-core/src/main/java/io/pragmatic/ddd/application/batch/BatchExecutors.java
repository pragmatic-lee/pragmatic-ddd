package io.pragmatic.ddd.application.batch;

import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 批处理默认线程池：框架级共享单例，daemon 线程 + 有界队列 + CallerRunsPolicy 背压。
 *
 * @author wizard-lee
 */
public final class BatchExecutors {

    private static final AtomicBoolean accessed = new AtomicBoolean(false);

    private static volatile BatchConfig config = BatchConfig.defaultConfig();

    private BatchExecutors() {
    }

    private static final class Holder {
        private static final ThreadPoolExecutor INSTANCE = create(config);
    }

    /**
     * 以指定配置初始化默认执行器：须在首次 defaultExecutor() / shutdown() 前调用。
     *
     * @param batchConfig 线程池配置
     */
    public static void configure(BatchConfig batchConfig) {
        Objects.requireNonNull(batchConfig, "batchConfig");
        if (accessed.get()) {
            throw new IllegalStateException("BatchExecutors was already accessed; configure must be called first");
        }
        config = batchConfig;
    }

    /** 返回框架默认共享执行器。 */
    public static ExecutorService defaultExecutor() {
        accessed.set(true);
        return Holder.INSTANCE;
    }

    /** 关闭默认执行器；daemon 线程保证不关闭也不阻塞 JVM 退出。 */
    public static void shutdown() {
        accessed.set(true);
        Holder.INSTANCE.shutdown();
    }

    private static ThreadPoolExecutor create(BatchConfig batchConfig) {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                batchConfig.corePoolSize(),
                batchConfig.maxPoolSize(),
                batchConfig.keepAliveSeconds(),
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(batchConfig.queueCapacity()),
                createThreadFactory());
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        return executor;
    }

    private static ThreadFactory createThreadFactory() {
        AtomicInteger number = new AtomicInteger(1);
        return runnable -> {
            Thread thread = new Thread(runnable);
            thread.setName("batch-executor-" + number.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
    }
}

package io.pragmatic.ddd.springboot.batch;

import io.pragmatic.ddd.application.batch.Batch;
import io.pragmatic.ddd.application.batch.BatchConfig;
import io.pragmatic.ddd.config.IConfigurationSource;
import io.pragmatic.ddd.springboot.configuration.DddConfigurationAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 批处理链路自动装配：产出批处理线程池配置与框架默认执行器 Bean。
 *
 * <p>仅当 classpath 存在 Batch 且 {@code pragmatic-ddd.batch.enabled} 未关闭时生效。
 * 线程池 Bean 声明 destroyMethod，容器关闭时回收；使用方可声明同类型 Bean 覆盖。</p>
 *
 * @author wizard-lee
 */
@AutoConfiguration(after = DddConfigurationAutoConfiguration.class)
@ConditionalOnClass(Batch.class)
@ConditionalOnProperty(prefix = "pragmatic-ddd.batch", name = "enabled", havingValue = "true", matchIfMissing = true)
public class DddBatchAutoConfiguration {

    /** 批处理线程池 Bean 名称，供使用者按限定符注入。 */
    public static final String EXECUTOR_BEAN_NAME = "dddBatchExecutor";

    /**
     * 批处理线程池配置：从框架配置源绑定，缺失字段取默认值。
     *
     * @param source 配置源
     * @return 批处理配置
     */
    @Bean
    @ConditionalOnMissingBean(BatchConfig.class)
    public BatchConfig batchConfig(IConfigurationSource source) {
        return BatchConfig.bind(source);
    }

    /**
     * 批处理执行器：按配置构造 daemon 线程 + 有界队列 + CallerRunsPolicy 的线程池。
     *
     * @param config 批处理配置
     * @return 执行器
     */
    @Bean(name = EXECUTOR_BEAN_NAME, destroyMethod = "shutdown")
    @ConditionalOnMissingBean(name = EXECUTOR_BEAN_NAME)
    public ExecutorService dddBatchExecutor(BatchConfig config) {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                config.corePoolSize(),
                config.maxPoolSize(),
                config.keepAliveSeconds(),
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(config.queueCapacity()),
                createThreadFactory());
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        return executor;
    }

    private static ThreadFactory createThreadFactory() {
        AtomicInteger number = new AtomicInteger(1);
        return runnable -> {
            Thread thread = new Thread(runnable);
            thread.setName("ddd-batch-executor-" + number.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
    }
}

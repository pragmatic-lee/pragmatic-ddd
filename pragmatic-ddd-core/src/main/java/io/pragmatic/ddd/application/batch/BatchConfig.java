package io.pragmatic.ddd.application.batch;

import io.pragmatic.ddd.config.ConfigurationBinder;
import io.pragmatic.ddd.config.IConfigurationSource;

/**
 * 批处理线程池配置：core 侧不可变配置，可从配置源绑定。
 *
 * @param corePoolSize    核心线程数
 * @param maxPoolSize     最大线程数
 * @param queueCapacity   有界队列容量
 * @param keepAliveSeconds 空闲线程保活秒数
 * @author wizard-lee
 */
public record BatchConfig(
        int corePoolSize,
        int maxPoolSize,
        int queueCapacity,
        int keepAliveSeconds) {

    /** 返回默认配置：CPU 核数起、两倍封顶、队列 1000、保活 60 秒。 */
    public static BatchConfig defaultConfig() {
        int cores = Runtime.getRuntime().availableProcessors();
        return new BatchConfig(cores, cores * 2, 1000, 60);
    }

    /**
     * 从配置源按 {@code batch.executor} 前缀绑定配置，缺失字段取默认值。
     * 键约定：batch.executor.core-pool-size / max-pool-size / queue-capacity / keep-alive-seconds。
     *
     * @param source 配置源
     * @return 绑定后的配置
     */
    public static BatchConfig bind(IConfigurationSource source) {
        return ConfigurationBinder.bind(source, "batch.executor", BatchConfig.class, defaultConfig());
    }
}

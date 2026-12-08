package io.pragmatic.ddd.springboot.batch;

import io.pragmatic.ddd.application.batch.BatchConfig;
import io.pragmatic.ddd.config.IConfigurationSource;
import io.pragmatic.ddd.springboot.configuration.DddConfigurationAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 批处理自动装配测试：覆盖默认装配、属性覆盖、用户 Bean 退避、开关关闭与容器关闭回收。
 *
 * @author wizard-lee
 */
class DddBatchAutoConfigurationTests {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    DddBatchAutoConfiguration.class,
                    DddConfigurationAutoConfiguration.class));

    @Test
    void shouldAssembleDefaultBeans() {
        this.runner.run(context -> {
            assertThat(context).hasSingleBean(BatchConfig.class);
            assertThat(context).hasSingleBean(ExecutorService.class);
            assertThat(context.getBean(BatchConfig.class)).isEqualTo(BatchConfig.defaultConfig());
            assertThat(context).hasBean(DddBatchAutoConfiguration.EXECUTOR_BEAN_NAME);
        });
    }

    @Test
    void shouldBindConfigFromProperties() {
        this.runner.withPropertyValues(
                "batch.executor.core-pool-size=2",
                "batch.executor.max-pool-size=4",
                "batch.executor.queue-capacity=50",
                "batch.executor.keep-alive-seconds=10").run(context -> {
                    assertThat(context.getBean(BatchConfig.class))
                            .isEqualTo(new BatchConfig(2, 4, 50, 10));
                });
    }

    @Test
    void shouldBackOffWhenUserDefinesConfigurationSourceAndBeans() {
        BatchConfig customConfig = new BatchConfig(3, 6, 100, 30);
        ExecutorService customExecutor = Executors.newSingleThreadExecutor();
        try {
            this.runner
                    .withBean(IConfigurationSource.class, () -> new DddBatchAutoConfigurationTests.NoOpConfigurationSource())
                    .withBean(BatchConfig.class, () -> customConfig)
                    .withBean(DddBatchAutoConfiguration.EXECUTOR_BEAN_NAME,
                            ExecutorService.class, () -> customExecutor)
                    .run(context -> {
                        assertThat(context.getBean(BatchConfig.class)).isSameAs(customConfig);
                        assertThat(context.getBean(DddBatchAutoConfiguration.EXECUTOR_BEAN_NAME))
                                .isSameAs(customExecutor);
                    });
        } finally {
            customExecutor.shutdownNow();
        }
    }

    @Test
    void shouldSkipWhenDisabled() {
        this.runner.withPropertyValues("pragmatic-ddd.batch.enabled=false").run(context -> {
            assertThat(context).doesNotHaveBean(BatchConfig.class);
            assertThat(context).doesNotHaveBean(ExecutorService.class);
        });
    }

    @Test
    void shouldShutdownExecutorWhenContextCloses() {
        ExecutorService[] holder = new ExecutorService[1];
        this.runner.run(context -> {
            holder[0] = context.getBean(DddBatchAutoConfiguration.EXECUTOR_BEAN_NAME, ExecutorService.class);
            assertThat(holder[0].isShutdown()).isFalse();
        });
        assertThat(holder[0].isShutdown()).isTrue();
    }

    /** 测试用空配置源。 */
    private static final class NoOpConfigurationSource implements IConfigurationSource {

        @Override
        public String getString(String key, String defaultValue) {
            return defaultValue;
        }

        @Override
        public <T> T get(String key, Class<T> type, T defaultValue) {
            return defaultValue;
        }

        @Override
        public boolean contains(String key) {
            return false;
        }

        @Override
        public java.util.Set<String> keys() {
            return java.util.Set.of();
        }
    }
}

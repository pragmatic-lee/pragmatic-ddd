package io.pragmatic.ddd.application.batch;

import io.pragmatic.ddd.config.IConfigurationSource;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 覆盖 BatchConfig 的默认值与配置源绑定。
 *
 * @author wizard-lee
 */
class BatchConfigTest {

    private static IConfigurationSource source(Map<String, String> values) {
        return new IConfigurationSource() {
            @Override
            public String getString(String key, String defaultValue) {
                return values.getOrDefault(key, defaultValue);
            }

            @Override
            public <T> T get(String key, Class<T> type, T defaultValue) {
                String value = values.get(key);
                if (value == null) {
                    return defaultValue;
                }
                if (type == int.class || type == Integer.class) {
                    return type.cast(Integer.parseInt(value));
                }
                return type.cast(value);
            }

            @Override
            public boolean contains(String key) {
                return values.containsKey(key);
            }

            @Override
            public Set<String> keys() {
                return values.keySet();
            }
        };
    }

    @Test
    void defaultConfig_usesCpuBasedSizes() {
        BatchConfig config = BatchConfig.defaultConfig();
        int cores = Runtime.getRuntime().availableProcessors();

        assertThat(config.corePoolSize()).isEqualTo(cores);
        assertThat(config.maxPoolSize()).isEqualTo(cores * 2);
        assertThat(config.queueCapacity()).isEqualTo(1000);
        assertThat(config.keepAliveSeconds()).isEqualTo(60);
    }

    @Test
    void bind_withEmptySource_returnsDefaults() {
        BatchConfig config = BatchConfig.bind(source(new HashMap<>()));

        assertThat(config).isEqualTo(BatchConfig.defaultConfig());
    }

    @Test
    void bind_withPartialOverride_fallsBackToDefaults() {
        Map<String, String> values = new HashMap<>();
        values.put("batch.executor.core-pool-size", "3");

        BatchConfig config = BatchConfig.bind(source(values));

        assertThat(config.corePoolSize()).isEqualTo(3);
        assertThat(config.maxPoolSize()).isEqualTo(BatchConfig.defaultConfig().maxPoolSize());
    }

    @Test
    void bind_withFullOverride_returnsAllConfigured() {
        Map<String, String> values = new HashMap<>();
        values.put("batch.executor.core-pool-size", "2");
        values.put("batch.executor.max-pool-size", "4");
        values.put("batch.executor.queue-capacity", "50");
        values.put("batch.executor.keep-alive-seconds", "10");

        BatchConfig config = BatchConfig.bind(source(values));

        assertThat(config).isEqualTo(new BatchConfig(2, 4, 50, 10));
    }
}

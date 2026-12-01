package io.pragmatic.ddd.rocketmq.grpc;
import io.pragmatic.ddd.rocketmq.RocketMqProperties;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 默认分组策略单元测试：验证由框架配置产出的单消费规格。
 *
 * @author wizard-lee
 */
class SharedConsumerSpecProviderTest {

    /**
     * 默认策略应由框架配置产出唯一的消费组规格，订阅全部框架内 topic。
     */
    @Test
    void provide_buildsSingleSpecFromDefaults() {
        RocketMqProperties defaults = new RocketMqProperties()
                .setProxyAddr("127.0.0.1:8081")
                .setConsumerGroup("g1")
                .setMaxReconsumeTimes(7);

        List<ConsumerSpec> specs = new SharedConsumerSpecProvider()
                .provide(Set.of("t1", "t2"), defaults);

        assertThat(specs).hasSize(1);
        ConsumerSpec spec = specs.get(0);
        assertThat(spec.consumerGroup()).isEqualTo("g1");
        assertThat(spec.topics()).containsExactlyInAnyOrder("t1", "t2");
        assertThat(spec.maxReconsumeTimes()).isEqualTo(7);
        assertThat(spec.clientConfiguration()).isNotNull();
    }
}

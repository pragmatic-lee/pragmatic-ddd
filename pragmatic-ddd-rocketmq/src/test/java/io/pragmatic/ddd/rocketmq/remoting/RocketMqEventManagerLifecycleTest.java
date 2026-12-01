package io.pragmatic.ddd.rocketmq.remoting;
import io.pragmatic.ddd.rocketmq.RocketMqProperties;

import io.pragmatic.ddd.event.IDomainEvent;
import io.pragmatic.ddd.event.spi.ITopicResolver;
import org.apache.rocketmq.client.producer.MQProducer;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证 Remoting 事件管理器的 Producer 生命周期边界。
 *
 * @author wizard-lee
 */
class RocketMqEventManagerLifecycleTest {

    @Test
    void externalProducer_notStartedNorClosedByManager() {
        List<String> invoked = new ArrayList<>();
        MQProducer producer = recordingProducer(invoked);
        RocketMqEventManager manager = RocketMqEventManager.builder()
                .config(new RocketMqProperties().setNameServer("127.0.0.1:9876"))
                .topicResolver(new EmptyTopicResolver())
                .producer(producer)
                .build();

        manager.start();
        manager.shutdown();

        assertThat(invoked).isEmpty();
    }

    @Test
    void sharedSpecProvider_producesSingleSpec() {
        RocketMqProperties defaults = new RocketMqProperties()
                .setConsumerGroup("test-group")
                .setMaxReconsumeTimes(16);
        SharedRemotingConsumerSpecProvider provider = new SharedRemotingConsumerSpecProvider();

        var specs = provider.provide(Set.of("topic-a", "topic-b"), defaults);

        assertThat(specs).hasSize(1);
        assertThat(specs.get(0).consumerGroup()).isEqualTo("test-group");
        assertThat(specs.get(0).topics()).containsExactlyInAnyOrder("topic-a", "topic-b");
        assertThat(specs.get(0).maxReconsumeTimes()).isEqualTo(16);
        assertThat(specs.get(0).consumerFactory().apply("test-group")).isNotNull();
    }

    /**
     * 构造记录所有方法调用的 Producer 代理，用于断言框架未触碰外部 Producer。
     */
    private MQProducer recordingProducer(List<String> invoked) {
        return (MQProducer) Proxy.newProxyInstance(
                MQProducer.class.getClassLoader(),
                new Class<?>[]{MQProducer.class},
                (proxy, method, args) -> {
                    invoked.add(method.getName());
                    return null;
                });
    }

    /**
     * 空 topic 解析器：start 只做路由收集，不构建 Consumer。
     */
    private static final class EmptyTopicResolver implements ITopicResolver {

        @Override
        public Set<String> getAllTopics() {
            return Set.of();
        }

        @Override
        public <T extends IDomainEvent> String resolveForType(Class<T> eventType) {
            return "unused";
        }
    }
}

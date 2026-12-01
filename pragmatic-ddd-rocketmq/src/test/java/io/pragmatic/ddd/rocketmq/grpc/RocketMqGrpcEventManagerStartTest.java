package io.pragmatic.ddd.rocketmq.grpc;
import io.pragmatic.ddd.rocketmq.RocketMqProperties;

import io.pragmatic.ddd.event.IDomainEvent;
import io.pragmatic.ddd.event.spi.ITopicResolver;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 验证 gRPC 事件管理器启动时收集 topic：start 必须触发 initTopics。
 *
 * @author wizard-lee
 */
class RocketMqGrpcEventManagerStartTest {

    /**
     * start 应触发 topic 收集；探针解析器在 getAllTopics 抛出即可证明该方法确实被调用。
     */
    @Test
    void start_triggersTopicCollection() {
        RocketMqGrpcEventManager manager = RocketMqGrpcEventManager.builder()
                .config(new RocketMqProperties().setProxyAddr("127.0.0.1:8081"))
                .topicResolver(new ProbeTopicResolver())
                .build();

        assertThatThrownBy(manager::start)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("probe:getAllTopics");
    }

    /**
     * 探针 Topic 解析器：getAllTopics 一旦被调用即抛出，用于证明 start 触发了 topic 收集。
     */
    private static final class ProbeTopicResolver implements ITopicResolver {

        @Override
        public Set<String> getAllTopics() {
            throw new IllegalStateException("probe:getAllTopics");
        }

        @Override
        public <T extends IDomainEvent> String resolveForType(Class<T> eventType) {
            return "probe_topic";
        }
    }
}

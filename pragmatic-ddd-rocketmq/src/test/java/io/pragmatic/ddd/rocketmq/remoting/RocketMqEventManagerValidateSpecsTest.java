package io.pragmatic.ddd.rocketmq.remoting;

import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 验证 Remoting 消费规格校验规则。
 *
 * @author wizard-lee
 */
class RocketMqEventManagerValidateSpecsTest {

    private static final Function<String, DefaultMQPushConsumer> FACTORY = DefaultMQPushConsumer::new;

    @Test
    void emptySpecs_rejected() {
        assertThatThrownBy(() -> RocketMqEventManager.validateSpecs(List.of(), Set.of("topic-a")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least one RemotingConsumerSpec");
    }

    @Test
    void duplicateGroup_rejected() {
        RemotingConsumerSpec first = new RemotingConsumerSpec("g1", Set.of("topic-a"), FACTORY, 16);
        RemotingConsumerSpec second = new RemotingConsumerSpec("g1", Set.of("topic-b"), FACTORY, 16);

        assertThatThrownBy(() -> RocketMqEventManager.validateSpecs(
                List.of(first, second), Set.of("topic-a", "topic-b")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("duplicate consumerGroup=g1");
    }

    @Test
    void topicAssignedToMultipleGroups_rejected() {
        RemotingConsumerSpec first = new RemotingConsumerSpec("g1", Set.of("topic-a"), FACTORY, 16);
        RemotingConsumerSpec second = new RemotingConsumerSpec("g2", Set.of("topic-a"), FACTORY, 16);

        assertThatThrownBy(() -> RocketMqEventManager.validateSpecs(
                List.of(first, second), Set.of("topic-a")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("assigned to groups");
    }

    @Test
    void unknownTopic_rejected() {
        RemotingConsumerSpec spec = new RemotingConsumerSpec("g1", Set.of("topic-x"), FACTORY, 16);

        assertThatThrownBy(() -> RocketMqEventManager.validateSpecs(List.of(spec), Set.of("topic-a")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unknown topic=topic-x");
    }

    @Test
    void nullFactory_rejected() {
        RemotingConsumerSpec spec = new RemotingConsumerSpec("g1", Set.of("topic-a"), null, 16);

        assertThatThrownBy(() -> RocketMqEventManager.validateSpecs(List.of(spec), Set.of("topic-a")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("consumerFactory required");
    }

    @Test
    void validSpecs_accepted() {
        RemotingConsumerSpec spec = new RemotingConsumerSpec("g1", Set.of("topic-a"), FACTORY, 16);

        assertThatCode(() -> RocketMqEventManager.validateSpecs(List.of(spec), Set.of("topic-a")))
                .doesNotThrowAnyException();
    }
}

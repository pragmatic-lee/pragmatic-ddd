package io.pragmatic.ddd.rocketmq.grpc;

import org.apache.rocketmq.client.apis.ClientConfiguration;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 消费规格校验单元测试：覆盖启动期快速失败的各类非法规格。
 *
 * @author wizard-lee
 */
class RocketMqGrpcSpecValidationTest {

    private static final ClientConfiguration CONNECTION = ClientConfiguration.newBuilder()
            .setEndpoints("127.0.0.1:8081")
            .build();

    private static ConsumerSpec spec(String group, Set<String> topics) {
        return new ConsumerSpec(group, topics, CONNECTION, 3);
    }

    @Test
    void emptySpecs_shouldFail() {
        assertThatThrownBy(() -> RocketMqGrpcEventManager.validateSpecs(List.of(), Set.of("t1")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least one");
    }

    @Test
    void blankGroup_shouldFail() {
        List<ConsumerSpec> specs = List.of(spec("  ", Set.of("t1")));

        assertThatThrownBy(() -> RocketMqGrpcEventManager.validateSpecs(specs, Set.of("t1")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("consumerGroup is blank");
    }

    @Test
    void duplicateGroup_shouldFail() {
        List<ConsumerSpec> specs = List.of(
                spec("g", Set.of("t1")),
                spec("g", Set.of("t2")));

        assertThatThrownBy(() -> RocketMqGrpcEventManager.validateSpecs(specs, Set.of("t1", "t2")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("duplicate consumerGroup");
    }

    @Test
    void emptyTopics_shouldFail() {
        List<ConsumerSpec> specs = List.of(spec("g", Set.of()));

        assertThatThrownBy(() -> RocketMqGrpcEventManager.validateSpecs(specs, Set.of("t1")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("topics empty");
    }

    @Test
    void unknownTopic_shouldFail() {
        List<ConsumerSpec> specs = List.of(spec("g", Set.of("t9")));

        assertThatThrownBy(() -> RocketMqGrpcEventManager.validateSpecs(specs, Set.of("t1")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unknown topic");
    }

    @Test
    void topicAssignedToMultipleGroups_shouldFail() {
        List<ConsumerSpec> specs = List.of(
                spec("g1", Set.of("t1")),
                spec("g2", Set.of("t1")));

        assertThatThrownBy(() -> RocketMqGrpcEventManager.validateSpecs(specs, Set.of("t1")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("assigned to groups");
    }

    @Test
    void nullClientConfiguration_shouldFail() {
        List<ConsumerSpec> specs = List.of(
                new ConsumerSpec("g", Set.of("t1"), null, 3));

        assertThatThrownBy(() -> RocketMqGrpcEventManager.validateSpecs(specs, Set.of("t1")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("clientConfiguration required");
    }

    @Test
    void nullMaxReconsumeTimes_shouldFail() {
        List<ConsumerSpec> specs = List.of(
                new ConsumerSpec("g", Set.of("t1"), CONNECTION, null));

        assertThatThrownBy(() -> RocketMqGrpcEventManager.validateSpecs(specs, Set.of("t1")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("maxReconsumeTimes required");
    }

    @Test
    void partialCoverage_shouldPass() {
        List<ConsumerSpec> specs = List.of(spec("g", Set.of("t1")));

        assertThatCode(() -> RocketMqGrpcEventManager.validateSpecs(specs, Set.of("t1", "t2")))
                .doesNotThrowAnyException();
    }
}

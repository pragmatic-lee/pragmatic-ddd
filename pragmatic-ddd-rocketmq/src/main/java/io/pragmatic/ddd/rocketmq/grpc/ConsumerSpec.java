package io.pragmatic.ddd.rocketmq.grpc;

import org.apache.rocketmq.client.apis.ClientConfiguration;

import java.util.Set;

/**
 * 单个消费组的消费规格：消费组名、订阅 topic 集合、SDK 原生连接配置、重试上限。
 *
 * @author wizard-lee
 */
public record ConsumerSpec(
        String consumerGroup,
        Set<String> topics,
        ClientConfiguration clientConfiguration,
        Integer maxReconsumeTimes) {

    public ConsumerSpec {
        topics = Set.copyOf(topics);
    }
}

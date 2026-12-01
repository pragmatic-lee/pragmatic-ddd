package io.pragmatic.ddd.rocketmq.remoting;

import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;

import java.util.Set;
import java.util.function.Function;

/**
 * 单个消费组的消费规格：消费组名、订阅 topic 集合、Consumer 工厂、重试上限。
 *
 * @author wizard-lee
 */
public record RemotingConsumerSpec(
        String consumerGroup,
        Set<String> topics,
        Function<String, DefaultMQPushConsumer> consumerFactory,
        Integer maxReconsumeTimes) {

    public RemotingConsumerSpec {
        topics = Set.copyOf(topics);
    }
}

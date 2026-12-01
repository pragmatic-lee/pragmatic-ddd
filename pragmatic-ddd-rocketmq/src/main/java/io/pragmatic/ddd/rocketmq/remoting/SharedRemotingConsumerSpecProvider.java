package io.pragmatic.ddd.rocketmq.remoting;

import io.pragmatic.ddd.rocketmq.RocketMqProperties;

import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;

import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * 默认分组策略：单消费组、单 Consumer 订阅全部框架内 topic。
 *
 * @author wizard-lee
 */
public class SharedRemotingConsumerSpecProvider implements IRemotingConsumerSpecProvider {

    @Override
    public List<RemotingConsumerSpec> provide(Set<String> frameworkTopics,
                                              RocketMqProperties defaults) {
        Function<String, DefaultMQPushConsumer> factory = DefaultMQPushConsumer::new;
        RemotingConsumerSpec spec = new RemotingConsumerSpec(
                defaults.getConsumerGroup(),
                frameworkTopics,
                factory,
                defaults.getMaxReconsumeTimes());
        return List.of(spec);
    }
}

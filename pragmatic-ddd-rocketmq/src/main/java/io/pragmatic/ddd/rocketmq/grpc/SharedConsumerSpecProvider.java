package io.pragmatic.ddd.rocketmq.grpc;

import io.pragmatic.ddd.rocketmq.RocketMqProperties;

import org.apache.rocketmq.client.apis.ClientConfiguration;

import java.util.List;
import java.util.Set;

/**
 * 默认分组策略：单消费组、单 Consumer 订阅全部框架内 topic。
 *
 * @author wizard-lee
 */
public class SharedConsumerSpecProvider implements IConsumerSpecProvider {

    @Override
    public List<ConsumerSpec> provide(Set<String> frameworkTopics, RocketMqProperties defaults) {
        ClientConfiguration connection = ClientConfiguration.newBuilder()
                .setEndpoints(defaults.getProxyAddr())
                .build();
        ConsumerSpec spec = new ConsumerSpec(
                defaults.getConsumerGroup(),
                frameworkTopics,
                connection,
                defaults.getMaxReconsumeTimes());
        return List.of(spec);
    }
}

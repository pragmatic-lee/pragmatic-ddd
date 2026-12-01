package io.pragmatic.ddd.rocketmq.grpc;

import io.pragmatic.ddd.rocketmq.RocketMqProperties;

import java.util.List;
import java.util.Set;

/**
 * gRPC Consumer 分组策略：由框架内全量 topic 与默认配置产出消费规格列表。
 *
 * @author wizard-lee
 */
public interface IConsumerSpecProvider {

    /**
     * 依据框架内全量 topic 与默认配置，产出消费规格列表。
     *
     * @param frameworkTopics topicResolver 解析出的框架内全量 topic
     * @param defaults        框架统一配置
     * @return 消费规格列表，不可为空
     */
    List<ConsumerSpec> provide(Set<String> frameworkTopics, RocketMqProperties defaults);
}

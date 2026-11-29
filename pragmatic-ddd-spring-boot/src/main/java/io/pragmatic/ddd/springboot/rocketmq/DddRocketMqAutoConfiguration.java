package io.pragmatic.ddd.springboot.rocketmq;

import io.pragmatic.ddd.event.spi.IEventManager;
import io.pragmatic.ddd.event.spi.IEventSerializer;
import io.pragmatic.ddd.event.spi.ITopicResolver;
import io.pragmatic.ddd.rocketmq.RocketMqEventManager;
import io.pragmatic.ddd.rocketmq.RocketMqProperties;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

/**
 * RocketMQ Remoting 协议事件管理器自动装配（缺省协议）。
 * 与 Kafka 装配通过 {@code pragmatic-ddd.event.bus} 互斥（缺省即生效）；
 * 与 gRPC 协议装配通过 {@code pragmatic-ddd.event.rocketmq.protocol} 互斥（缺省即本实现）。
 *
 * <p>统一配置与事件序列化器由 {@link DddRocketMqCommonAutoConfiguration} 产出，本类只负责协议实现；
 * {@link ITopicResolver} 是领域知识，容器无此 Bean 时整块跳过。
 * Producer 由管理器依据配置自建并在 shutdown 时回收；启动交由生命周期组件在应用就绪后触发。</p>
 *
 * @author wizard-lee
 */
@AutoConfiguration(after = DddRocketMqCommonAutoConfiguration.class)
@ConditionalOnClass({RocketMqEventManager.class, IEventManager.class})
@ConditionalOnProperty(name = "pragmatic-ddd.event.bus", havingValue = "rocketmq", matchIfMissing = true)
@ConditionalOnBean(ITopicResolver.class)
public class DddRocketMqAutoConfiguration {

    /**
     * 装配 RocketMQ 事件管理器（仅 build，不自建 Producer 之外的外部资源）。
     * 容器关闭时经 {@code shutdown} 回收自建的 Producer/Consumer。
     *
     * @param config        RocketMQ 统一配置
     * @param topicResolver 主题路由（领域提供）
     * @param serializer    事件序列化器
     * @return 事件管理器
     */
    @Bean(destroyMethod = "shutdown")
    @ConditionalOnMissingBean(IEventManager.class)
    @ConditionalOnProperty(name = "pragmatic-ddd.event.rocketmq.protocol", havingValue = "remoting", matchIfMissing = true)
    public IEventManager eventManager(RocketMqProperties config,
                                      ITopicResolver topicResolver,
                                      IEventSerializer serializer) {
        return RocketMqEventManager.builder()
                .config(config)
                .topicResolver(topicResolver)
                .serializer(serializer)
                .build();
    }
}

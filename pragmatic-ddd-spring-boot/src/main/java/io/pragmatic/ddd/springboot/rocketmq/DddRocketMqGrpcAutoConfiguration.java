package io.pragmatic.ddd.springboot.rocketmq;

import io.pragmatic.ddd.event.spi.IEventManager;
import io.pragmatic.ddd.event.spi.IEventSerializer;
import io.pragmatic.ddd.event.spi.ITopicResolver;
import io.pragmatic.ddd.rocketmq.RocketMqProperties;
import io.pragmatic.ddd.rocketmq.grpc.IConsumerSpecProvider;
import io.pragmatic.ddd.rocketmq.grpc.RocketMqGrpcEventManager;
import io.pragmatic.ddd.rocketmq.grpc.SharedConsumerSpecProvider;
import org.apache.rocketmq.client.apis.producer.Producer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

/**
 * RocketMQ gRPC 协议事件管理器自动装配。
 * 仅在 {@code pragmatic-ddd.event.rocketmq.protocol=grpc} 且 classpath 存在 rocketmq-client-java 时生效。
 *
 * <p>必须独立于 Remoting 装配类：rocketmq-client-java 在事件总线模块中是 optional 依赖，
 * 若与 Remoting 方法同处一个配置类，依赖缺失时会在方法签名解析阶段触发类找不到，拖垮整个 RocketMQ 装配。
 * 此处以 {@code name} 形式守 SDK 内部类，用 ASM 判定，缺失时整块静默跳过。</p>
 *
 * <p>{@link ITopicResolver} 是领域知识，容器无此 Bean 时跳过；
 * 管理器仅 build 不连接，启动交由生命周期组件在应用就绪后触发。</p>
 *
 * @author wizard-lee
 */
@AutoConfiguration(after = DddRocketMqCommonAutoConfiguration.class)
@ConditionalOnClass(name = "org.apache.rocketmq.client.apis.ClientServiceProvider")
@ConditionalOnProperty(name = "pragmatic-ddd.event.bus", havingValue = "rocketmq", matchIfMissing = true)
@ConditionalOnBean(ITopicResolver.class)
public class DddRocketMqGrpcAutoConfiguration {

    /**
     * 默认消费分组策略：单消费组、单 Consumer 订阅全部框架内 topic。
     * 应用声明同类型 Bean 即覆盖。
     *
     * @return 消费分组策略
     */
    @Bean
    @ConditionalOnMissingBean(IConsumerSpecProvider.class)
    public IConsumerSpecProvider consumerSpecProvider() {
        return new SharedConsumerSpecProvider();
    }

    /**
     * 装配 gRPC 协议事件管理器（仅 build，启动由生命周期组件触发）。
     * 容器关闭时经 {@code shutdown} 回收自建的 Producer/Consumer。
     *
     * @param config           RocketMQ 统一配置（含 proxyAddr）
     * @param topicResolver    主题路由（领域提供）
     * @param serializer       事件序列化器
     * @param specProvider     消费分组策略
     * @param producerProvider 应用自定义的 gRPC Producer（可选，存在则外部注入全权管理）
     * @return 事件管理器
     */
    @Bean(destroyMethod = "shutdown")
    @ConditionalOnMissingBean(IEventManager.class)
    @ConditionalOnProperty(name = "pragmatic-ddd.event.rocketmq.protocol", havingValue = "grpc")
    public IEventManager grpcEventManager(RocketMqProperties config,
                                          ITopicResolver topicResolver,
                                          IEventSerializer serializer,
                                          IConsumerSpecProvider specProvider,
                                          ObjectProvider<Producer> producerProvider) {
        RocketMqGrpcEventManager.Builder builder = RocketMqGrpcEventManager.builder()
                .config(config)
                .topicResolver(topicResolver)
                .serializer(serializer)
                .consumerSpecProvider(specProvider);
        producerProvider.ifAvailable(builder::producer);
        return builder.build();
    }
}

package io.pragmatic.ddd.springboot.rocketmq;

import io.pragmatic.ddd.config.IConfigurationSource;
import io.pragmatic.ddd.event.spi.IEventManager;
import io.pragmatic.ddd.event.spi.IEventSerializer;
import io.pragmatic.ddd.rocketmq.Fastjson2EventSerializer;
import io.pragmatic.ddd.rocketmq.RocketMqEventManager;
import io.pragmatic.ddd.rocketmq.RocketMqProperties;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

/**
 * RocketMQ 公共自动装配：产出与协议无关的统一配置与事件序列化器。
 *
 * <p>之所以独立成类，是为了让 {@link RocketMqProperties} 与 {@link IEventSerializer} 的存在
 * 不依赖 {@code pragmatic-ddd.event.rocketmq.protocol} 的取值——协议级装配类会随协议开关整块跳过，
 * 若公共 Bean 挂在这些类上，切换协议时公共 Bean 会一并消失，导致协议实现注入失败。</p>
 *
 * <p>总线开关 {@code pragmatic-ddd.event.bus} 仍在此处生效：非 RocketMQ 总线时整块跳过，
 * 不与 Kafka 装配争抢 {@link IEventSerializer} 的默认实现。</p>
 *
 * @author wizard-lee
 */
@AutoConfiguration
@ConditionalOnClass({RocketMqEventManager.class, IEventManager.class})
@ConditionalOnProperty(name = "pragmatic-ddd.event.bus", havingValue = "rocketmq", matchIfMissing = true)
public class DddRocketMqCommonAutoConfiguration {

    /**
     * 依据 {@code pragmatic-ddd.event.rocketmq.*} 配置绑定统一配置对象。
     *
     * @param source 框架配置源
     * @return RocketMQ 统一配置
     */
    @Bean
    @ConditionalOnMissingBean(RocketMqProperties.class)
    public RocketMqProperties rocketMqProperties(IConfigurationSource source) {
        return RocketMqProperties.bind(source);
    }

    /**
     * 默认事件序列化器（fastjson2），可被使用方声明同类型 Bean 覆盖。
     *
     * @return 事件序列化器
     */
    @Bean
    @ConditionalOnMissingBean(IEventSerializer.class)
    public IEventSerializer eventSerializer() {
        return new Fastjson2EventSerializer();
    }
}

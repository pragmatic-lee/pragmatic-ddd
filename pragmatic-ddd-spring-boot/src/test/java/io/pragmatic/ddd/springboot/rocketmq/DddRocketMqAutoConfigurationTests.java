package io.pragmatic.ddd.springboot.rocketmq;

import io.pragmatic.ddd.event.spi.IEventManager;
import io.pragmatic.ddd.event.spi.IEventSerializer;
import io.pragmatic.ddd.event.spi.ITopicResolver;
import io.pragmatic.ddd.rocketmq.RocketMqEventManager;
import io.pragmatic.ddd.rocketmq.RocketMqGrpcEventManager;
import io.pragmatic.ddd.rocketmq.RocketMqProperties;
import io.pragmatic.ddd.springboot.configuration.DddConfigurationAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * RocketMQ 协议级装配测试：锁死 {@code pragmatic-ddd.event.rocketmq.protocol} 的缺省语义、
 * 两种协议的互斥关系，以及 optional 依赖缺失时的跳过行为。
 *
 * <p>核心不变式：协议开关只切换 {@link IEventManager} 的实现，不得连带影响
 * {@link RocketMqProperties} 与 {@link IEventSerializer} 这两个公共 Bean。</p>
 *
 * @author wizard-lee
 */
class DddRocketMqAutoConfigurationTests {

    private final ApplicationContextRunner baseRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    DddConfigurationAutoConfiguration.class,
                    DddRocketMqCommonAutoConfiguration.class,
                    DddRocketMqAutoConfiguration.class,
                    DddRocketMqGrpcAutoConfiguration.class))
            .withBean(ITopicResolver.class, () -> mock(ITopicResolver.class));

    /**
     * 未配置协议时缺省为 Remoting，公共 Bean 与事件管理器均就位。
     */
    @Test
    void shouldAssembleRemotingByDefault() {
        this.baseRunner.run(context -> {
            assertThat(context).hasSingleBean(IEventManager.class);
            assertThat(context.getBean(IEventManager.class)).isInstanceOf(RocketMqEventManager.class);
            assertThat(context).hasSingleBean(RocketMqProperties.class);
            assertThat(context).hasSingleBean(IEventSerializer.class);
        });
    }

    /**
     * 显式选择 remoting 时与缺省行为一致。
     */
    @Test
    void shouldAssembleRemotingWhenProtocolIsRemoting() {
        this.baseRunner
                .withPropertyValues("pragmatic-ddd.event.rocketmq.protocol=remoting")
                .run(context -> {
                    assertThat(context).hasSingleBean(IEventManager.class);
                    assertThat(context.getBean(IEventManager.class)).isInstanceOf(RocketMqEventManager.class);
                });
    }

    /**
     * 选择 grpc 时装配 gRPC 实现，且公共 Bean 不随协议开关消失。
     */
    @Test
    void shouldAssembleGrpcWhenProtocolIsGrpc() {
        this.baseRunner
                .withPropertyValues("pragmatic-ddd.event.rocketmq.protocol=grpc")
                .run(context -> {
                    assertThat(context).hasSingleBean(IEventManager.class);
                    assertThat(context.getBean(IEventManager.class)).isInstanceOf(RocketMqGrpcEventManager.class);
                    assertThat(context).hasSingleBean(RocketMqProperties.class);
                    assertThat(context).hasSingleBean(IEventSerializer.class);
                });
    }

    /**
     * classpath 缺少 gRPC SDK 时，gRPC 装配整块静默跳过，不抛类找不到类错误。
     */
    @Test
    void shouldSkipGrpcWhenSdkAbsent() {
        this.baseRunner
                .withClassLoader(new FilteredClassLoader("org.apache.rocketmq.client.apis"))
                .withPropertyValues("pragmatic-ddd.event.rocketmq.protocol=grpc")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(IEventManager.class);
                    assertThat(context).hasSingleBean(RocketMqProperties.class);
                });
    }

    /**
     * classpath 缺少 gRPC SDK 时，缺省协议仍是可用的 Remoting。
     */
    @Test
    void shouldAssembleRemotingWhenSdkAbsent() {
        this.baseRunner
                .withClassLoader(new FilteredClassLoader("org.apache.rocketmq.client.apis"))
                .run(context -> {
                    assertThat(context).hasSingleBean(IEventManager.class);
                    assertThat(context.getBean(IEventManager.class)).isInstanceOf(RocketMqEventManager.class);
                });
    }

    /**
     * 总线切到 Kafka 时整个 RocketMQ 装配（含公共 Bean）让位，不与 Kafka 争抢序列化器。
     */
    @Test
    void shouldSkipRocketMqEntirelyWhenBusIsKafka() {
        this.baseRunner
                .withPropertyValues("pragmatic-ddd.event.bus=kafka")
                .run(context -> {
                    assertThat(context).doesNotHaveBean(IEventManager.class);
                    assertThat(context).doesNotHaveBean(RocketMqProperties.class);
                    assertThat(context).doesNotHaveBean(IEventSerializer.class);
                });
    }

    /**
     * 使用方声明自己的事件管理器时，协议实现一律退让。
     */
    @Test
    void shouldBackOffWhenUserProvidesEventManager() {
        IEventManager custom = mock(IEventManager.class);
        this.baseRunner
                .withPropertyValues("pragmatic-ddd.event.rocketmq.protocol=grpc")
                .withBean(IEventManager.class, () -> custom)
                .run(context -> {
                    assertThat(context).hasSingleBean(IEventManager.class);
                    assertThat(context.getBean(IEventManager.class)).isSameAs(custom);
                });
    }
}

package io.pragmatic.ddd.event.internal.manager;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.pragmatic.ddd.event.BaseDomainEvent;
import io.pragmatic.ddd.event.IDomainEvent;
import io.pragmatic.ddd.event.internal.defaults.ConfigurableTopicResolver;
import io.pragmatic.ddd.event.internal.model.SubscribeData;
import io.pragmatic.ddd.event.spi.ITopicResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证启动期路由诊断的输出与生效边界。
 *
 * @author wizard-lee
 */
class AbstractMQEventManagerRoutingDiagnosisTest {

    private final Logger logger = (Logger) LoggerFactory.getLogger(AbstractMQEventManager.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private Level originalLevel;

    @BeforeEach
    void attachAppender() {
        this.originalLevel = this.logger.getLevel();
        this.logger.setLevel(Level.DEBUG);
        this.appender.start();
        this.logger.addAppender(this.appender);
    }

    @AfterEach
    void detachAppender() {
        this.logger.detachAppender(this.appender);
        this.appender.stop();
        this.logger.setLevel(this.originalLevel);
    }

    @Test
    void diagnoseRouting_reportsOverviewAndUnconfiguredEvents() {
        ConfigurableTopicResolver resolver = ConfigurableTopicResolver.builder()
                .eventTopic(ConfiguredEvent.class, "order_lifecycle")
                .globalDefaultTopic("data_sync_event")
                .build();
        FakeManager manager = new FakeManager(resolver);
        manager.registerSubscriber("es", ConfiguredEvent.class, event -> {
        });
        manager.registerSubscriber("es", UnconfiguredEvent.class, event -> {
        });

        manager.runInitTopics();

        assertThat(manager.initializedTopics()).containsExactlyInAnyOrder("order_lifecycle", "data_sync_event");
        assertThat(this.messages(Level.INFO))
                .singleElement()
                .asString()
                .contains("order_lifecycle", "data_sync_event", "UnconfiguredEvent");
        List<String> warns = this.messages(Level.WARN);
        assertThat(warns).hasSize(1);
        assertThat(warns.get(0)).contains("未显式配置").contains("UnconfiguredEvent").doesNotContain("ConfiguredEvent");
    }

    @Test
    void diagnoseRouting_warnsWhenNoTopicAvailable() {
        ConfigurableTopicResolver resolver = ConfigurableTopicResolver.builder()
                .eventTopics("order_lifecycle", ConfiguredEvent.class)
                .build();
        FakeManager manager = new FakeManager(resolver);
        manager.registerSubscriber("es", ConfiguredEvent.class, event -> {
        });
        manager.registerSubscriber("es", UnconfiguredEvent.class, event -> {
        });

        manager.runInitTopics();

        List<String> warns = this.messages(Level.WARN);
        assertThat(warns).hasSize(1);
        assertThat(warns.get(0)).contains("无可用 topic").contains("UnconfiguredEvent").doesNotContain("ConfiguredEvent");
    }

    @Test
    void diagnoseRouting_skipsCustomTopicResolver() {
        ITopicResolver custom = new ITopicResolver() {
            @Override
            public Set<String> getAllTopics() {
                return Set.of("custom-topic");
            }

            @Override
            public <T extends IDomainEvent> String resolveForType(Class<T> eventType) {
                return "custom-topic";
            }
        };
        FakeManager manager = new FakeManager(custom);
        manager.registerSubscriber("es", ConfiguredEvent.class, event -> {
        });

        manager.runInitTopics();

        assertThat(manager.initializedTopics()).containsExactly("custom-topic");
        assertThat(this.appender.list).isEmpty();
    }

    @Test
    void diagnoseRouting_runsOnlyOnce() {
        ConfigurableTopicResolver resolver = ConfigurableTopicResolver.builder()
                .eventTopic(ConfiguredEvent.class, "order_lifecycle")
                .build();
        FakeManager manager = new FakeManager(resolver);
        manager.registerSubscriber("es", ConfiguredEvent.class, event -> {
        });

        manager.runInitTopics();
        manager.runInitTopics();

        assertThat(this.messages(Level.INFO)).hasSize(1);
    }

    private List<String> messages(Level level) {
        return this.appender.list.stream()
                .filter(event -> level == event.getLevel())
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    /** 仅用于验证初始化与诊断行为的最小管理器实现。 */
    private static final class FakeManager extends AbstractMQEventManager {

        private final Set<String> topics = new HashSet<>();

        private FakeManager(ITopicResolver topicResolver) {
            super(null, null, topicResolver);
        }

        @Override
        protected void initializeTopics(Set<String> topics) {
            this.topics.addAll(topics);
        }

        @Override
        protected <T extends IDomainEvent> void sendMessage(SubscribeData data, T event, String topic) {
        }

        private void runInitTopics() {
            this.initTopics();
        }

        private Set<String> initializedTopics() {
            return this.topics;
        }
    }

    /** 已显式配置 topic 的测试事件。 */
    public static class ConfiguredEvent extends BaseDomainEvent {
        public ConfiguredEvent() {
            super("agg-1");
        }
    }

    /** 未配置 topic 的测试事件。 */
    public static class UnconfiguredEvent extends BaseDomainEvent {
        public UnconfiguredEvent() {
            super("agg-2");
        }
    }
}

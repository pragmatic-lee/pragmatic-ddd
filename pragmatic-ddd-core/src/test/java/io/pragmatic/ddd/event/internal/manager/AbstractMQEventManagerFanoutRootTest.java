package io.pragmatic.ddd.event.internal.manager;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.alibaba.fastjson2.JSON;
import io.pragmatic.ddd.event.BaseDomainEvent;
import io.pragmatic.ddd.event.IDomainEvent;
import io.pragmatic.ddd.event.internal.defaults.ConfigurableTopicResolver;
import io.pragmatic.ddd.event.internal.defaults.SubscriberOrderManager;
import io.pragmatic.ddd.event.internal.model.DeliveryPolicy;
import io.pragmatic.ddd.event.internal.model.SubscribeData;
import io.pragmatic.ddd.event.spi.ExecuteStatus;
import io.pragmatic.ddd.event.spi.IEventSerializer;
import io.pragmatic.ddd.event.spi.ISubscriberOrderManager;
import io.pragmatic.ddd.event.spi.ITopicResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 验证单根分发的注册期拓扑、写路径条数、消费期扇出与启动期校验。
 *
 * @author wizard-lee
 */
class AbstractMQEventManagerFanoutRootTest {

    private static final String EVENT = RootEvent.class.getSimpleName();

    private final Logger logger = (Logger) LoggerFactory.getLogger(AbstractMQEventManager.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    @BeforeEach
    void attachAppender() {
        this.appender.start();
        this.logger.addAppender(this.appender);
    }

    @AfterEach
    void detachAppender() {
        this.logger.detachAppender(this.appender);
        this.appender.stop();
    }

    @Test
    void registerFanoutRoot_collapsesRootsToDispatchNode() {
        StubManager manager = this.newManager();
        manager.registerFanoutRoot(RootEvent.class);
        manager.registerSubscriber("A", RootEvent.class, event -> {
        });
        manager.registerSubscriber("B", RootEvent.class, event -> {
        });
        manager.registerSubscriber("D", RootEvent.class, event -> {
        });

        assertThat(manager.roots(EVENT)).containsExactly(AbstractMQEventManager.DISPATCH_ALIAS);
        assertThat(manager.next(EVENT, AbstractMQEventManager.DISPATCH_ALIAS))
                .containsExactlyInAnyOrder("A", "B", "D");
    }

    @Test
    void withoutFanoutRoot_rootsStayBusinessSubscribers() {
        StubManager manager = this.newManager();
        manager.registerSubscriber("A", RootEvent.class, event -> {
        });
        manager.registerSubscriber("B", RootEvent.class, event -> {
        });
        manager.registerSubscriber("D", RootEvent.class, event -> {
        });

        assertThat(manager.roots(EVENT)).containsExactlyInAnyOrder("A", "B", "D");
    }

    @Test
    void publish_sendsSingleMessageWhenFanoutRootRegistered() {
        StubManager withRoot = this.newManager();
        withRoot.registerFanoutRoot(RootEvent.class);
        withRoot.registerSubscriber("A", RootEvent.class, event -> {
        });
        withRoot.registerSubscriber("B", RootEvent.class, event -> {
        });
        withRoot.registerSubscriber("D", RootEvent.class, event -> {
        });
        withRoot.publish(new RootEvent());

        StubManager withoutRoot = this.newManager();
        withoutRoot.registerSubscriber("A", RootEvent.class, event -> {
        });
        withoutRoot.registerSubscriber("B", RootEvent.class, event -> {
        });
        withoutRoot.registerSubscriber("D", RootEvent.class, event -> {
        });
        withoutRoot.publish(new RootEvent());

        assertThat(withRoot.sentCount()).isEqualTo(1);
        assertThat(withoutRoot.sentCount()).isEqualTo(3);
    }

    @Test
    void dispatchMessage_carriesInternalAliasAndImmediatePolicy() {
        StubManager manager = this.newManager();
        manager.registerFanoutRoot(RootEvent.class);
        manager.registerSubscriber("A", RootEvent.class, event -> {
        });
        manager.publish(new RootEvent());

        SubscribeData dispatch = manager.sent().get(0).data();
        assertThat(dispatch.getName()).isEqualTo(AbstractMQEventManager.DISPATCH_ALIAS);
        assertThat(dispatch.getRealEventName()).isEqualTo(EVENT);
        assertThat(dispatch.getOnlyThis()).isFalse();
        assertThat(dispatch.getDeliveryPolicy()).isEqualTo(DeliveryPolicy.IMMEDIATE);
    }

    @Test
    void consumeDispatchMessage_fansOutToAllRoots() {
        StubManager manager = this.newManager();
        List<String> executed = new ArrayList<>();
        manager.registerFanoutRoot(RootEvent.class);
        manager.registerSubscriber("A", RootEvent.class, event -> executed.add("A"));
        manager.registerSubscriber("B", RootEvent.class, event -> executed.add("B"));
        manager.registerSubscriber("D", RootEvent.class, event -> executed.add("D"));
        manager.publish(new RootEvent());

        manager.consumeAll();

        assertThat(executed).containsExactlyInAnyOrder("A", "B", "D");
        assertThat(manager.businessSent().stream().map(sent -> sent.data().getName()))
                .containsExactlyInAnyOrder("A", "B", "D");
        assertThat(manager.businessSent()).allSatisfy(sent -> assertThat(sent.topic()).isEqualTo("root_topic"));
    }

    @Test
    void consumeDispatchMessage_keepsDependencyChainOrder() {
        StubManager manager = this.newManager();
        List<String> executed = new ArrayList<>();
        manager.registerFanoutRoot(RootEvent.class);
        manager.registerSubscriber("r3", RootEvent.class, event -> executed.add("r3"));
        manager.registerSubscriber("r2", RootEvent.class, event -> executed.add("r2"), null, "r3");
        manager.registerSubscriber("r1", RootEvent.class, event -> executed.add("r1"), null, "r2");
        manager.publish(new RootEvent());

        manager.consumeAll();

        assertThat(executed).containsExactly("r3", "r2", "r1");
    }

    @Test
    void fanOut_skipsSubscriberWhoseConditionRejects() {
        StubManager manager = this.newManager();
        manager.registerFanoutRoot(RootEvent.class);
        manager.registerSubscriber("A", RootEvent.class, event -> {
        });
        manager.registerSubscriber("B", RootEvent.class, event -> {
        }, event -> ExecuteStatus.SKIP);
        manager.publish(new RootEvent());

        manager.consumeAll();

        assertThat(manager.businessSent().stream().map(sent -> sent.data().getName())).containsExactly("A");
    }

    @Test
    void fanOut_preservesDelayedPolicyPerSubscriber() {
        StubManager manager = this.newManager();
        manager.registerFanoutRoot(RootEvent.class);
        manager.registerSubscriber("A", RootEvent.class, event -> {
        }, DeliveryPolicy.DELAYED);
        manager.publish(new RootEvent());

        manager.consumeAll();

        assertThat(manager.businessSent()).singleElement()
                .satisfies(sent -> assertThat(sent.data().getDeliveryPolicy()).isEqualTo(DeliveryPolicy.DELAYED));
    }

    @Test
    void registerFanoutRoot_afterSubscriber_throws() {
        StubManager manager = this.newManager();
        manager.registerSubscriber("A", RootEvent.class, event -> {
        });

        assertThatThrownBy(() -> manager.registerFanoutRoot(RootEvent.class))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("必须在该事件的第一个订阅者之前");
    }

    @Test
    void registerFanoutRoot_isIdempotent() {
        StubManager manager = this.newManager();
        manager.registerFanoutRoot(RootEvent.class);
        manager.registerFanoutRoot(RootEvent.class);

        assertThat(manager.subscribers.get(EVENT)).hasSize(1)
                .containsKey(AbstractMQEventManager.DISPATCH_ALIAS);
    }

    @Test
    void registerSubscriber_withDispatchAlias_throws() {
        StubManager manager = this.newManager();

        assertThatThrownBy(() -> manager.registerSubscriber(
                AbstractMQEventManager.DISPATCH_ALIAS, RootEvent.class, event -> {
                }))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("保留别名");
    }

    @Test
    void dependsOnDispatchAliasWithoutRoot_throws() {
        StubManager manager = this.newManager();

        assertThatThrownBy(() -> manager.registerSubscriber(
                "A", RootEvent.class, event -> {
                }, null, AbstractMQEventManager.DISPATCH_ALIAS))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("registerFanoutRoot");
    }

    @Test
    void explicitRootAlias_isRewrittenToDispatchNode() {
        StubManager manager = this.newManager();
        manager.registerFanoutRoot(RootEvent.class);
        manager.registerSubscriber("A", RootEvent.class, event -> {
        }, null, ISubscriberOrderManager.ROOT_ALIAS);

        assertThat(manager.roots(EVENT)).containsExactly(AbstractMQEventManager.DISPATCH_ALIAS);
        assertThat(manager.next(EVENT, AbstractMQEventManager.DISPATCH_ALIAS)).containsExactly("A");
    }

    @Test
    void legacyInstance_fansOutDispatchMessageToItsOwnRoots() {
        StubManager legacy = this.newManager();
        legacy.registerSubscriber("A", RootEvent.class, event -> {
        });
        legacy.registerSubscriber("B", RootEvent.class, event -> {
        });
        legacy.registerSubscriber("D", RootEvent.class, event -> {
        });

        SubscribeData dispatch = new SubscribeData(AbstractMQEventManager.DISPATCH_ALIAS,
                JSON.toJSONString(new RootEvent()), EVENT, false, DeliveryPolicy.IMMEDIATE);
        legacy.consume(dispatch);

        assertThat(legacy.sent().stream().map(sent -> sent.data().getName()))
                .containsExactlyInAnyOrder("A", "B", "D");
    }

    @Test
    void unknownAlias_isDiscardedWithErrorLog() {
        StubManager manager = this.newManager();
        manager.registerSubscriber("A", RootEvent.class, event -> {
        });

        SubscribeData unknown = new SubscribeData("not-exists",
                JSON.toJSONString(new RootEvent()), EVENT, false, DeliveryPolicy.IMMEDIATE);

        assertThatCode(() -> manager.consume(unknown)).doesNotThrowAnyException();
        assertThat(manager.sent()).isEmpty();
        assertThat(this.messages(Level.ERROR))
                .singleElement()
                .asString()
                .contains("消息被丢弃", "not-exists", EVENT);
    }

    @Test
    void allEvents_hidesDispatchNode() {
        StubManager manager = this.newManager();
        manager.registerFanoutRoot(RootEvent.class);
        manager.registerSubscriber("A", RootEvent.class, event -> {
        });

        assertThat(manager.allEvents().get(EVENT)).containsExactly("A");
    }

    @Test
    void initTopics_brokenTopology_throws() {
        StubManager manager = this.newManager();
        manager.registerFanoutRoot(RootEvent.class);
        manager.registerSubscriber("A", RootEvent.class, event -> {
        });
        manager.orderManager.registerDependency(EVENT, "A", ISubscriberOrderManager.ROOT_ALIAS);

        assertThatThrownBy(manager::runInitTopics)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("单根分发拓扑被破坏");
    }

    @Test
    void initTopics_unresolvableDispatchTopic_throws() {
        StubManager manager = new StubManager(ConfigurableTopicResolver.builder().build());
        manager.registerFanoutRoot(RootEvent.class);
        manager.registerSubscriber("A", RootEvent.class, event -> {
        });

        assertThatThrownBy(manager::runInitTopics)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("分发 topic 无法解析");
    }

    @Test
    void registerSubscriber_withVirtualRootAlias_throws() {
        StubManager manager = this.newManager();

        assertThatThrownBy(() -> manager.registerSubscriber(
                ISubscriberOrderManager.ROOT_ALIAS, RootEvent.class, event -> {
                }))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("保留别名");
    }

    @Test
    void frameworkCanStillRegisterDispatchNodeAfterAliasGuards() {
        StubManager manager = this.newManager();

        assertThatCode(() -> manager.registerFanoutRoot(RootEvent.class)).doesNotThrowAnyException();
        assertThat(manager.subscribers.get(EVENT)).containsKey(AbstractMQEventManager.DISPATCH_ALIAS);
        assertThatCode(() -> manager.registerFanoutRoot(OtherEvent.class)).doesNotThrowAnyException();
    }

    private StubManager newManager() {
        return new StubManager(ConfigurableTopicResolver.builder()
                .eventTopic(RootEvent.class, "root_topic")
                .eventTopic(OtherEvent.class, "other_topic")
                .build());
    }

    private List<String> messages(Level level) {
        return this.appender.list.stream()
                .filter(event -> level == event.getLevel())
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    /** 记录发送消息并按需回放消费的最小 MQ 管理器。 */
    private static final class StubManager extends AbstractMQEventManager {

        private final List<Sent> sent = new ArrayList<>();
        private final Deque<Sent> pending = new ArrayDeque<>();

        private StubManager(ITopicResolver topicResolver) {
            super(new SubscriberOrderManager(), new JsonEventSerializer(), topicResolver);
        }

        @Override
        protected void initializeTopics(Set<String> topics) {
        }

        @Override
        protected <T extends IDomainEvent> void sendMessage(SubscribeData data, T event, String topic) {
            Sent record = new Sent(topic, data);
            this.sent.add(record);
            this.pending.add(record);
        }

        private void consumeAll() {
            while (!this.pending.isEmpty()) {
                Sent record = this.pending.poll();
                this.consume(record.data());
            }
        }

        private void consume(SubscribeData data) {
            this.handleEvent(JSON.toJSONString(data), "test-topic");
        }

        private void runInitTopics() {
            super.initTopics();
        }

        private List<String> roots(String eventName) {
            return this.orderManager.findRootSubscribers(eventName);
        }

        private List<String> next(String eventName, String alias) {
            return this.orderManager.findNextSubscribers(eventName, alias);
        }

        private List<Sent> sent() {
            return this.sent;
        }

        private List<Sent> businessSent() {
            return this.sent.stream()
                    .filter(record -> !AbstractMQEventManager.DISPATCH_ALIAS.equals(record.data().getName()))
                    .toList();
        }

        private int sentCount() {
            return this.sent.size();
        }
    }

    /** 发送记录：topic + 投递载体。 */
    private record Sent(String topic, SubscribeData data) {
    }

    /** 测试用 JSON 序列化器。 */
    private static final class JsonEventSerializer implements IEventSerializer {

        @Override
        public <T> String serialize(T event) {
            return JSON.toJSONString(event);
        }

        @Override
        public <T> T deserialize(String data, Class<T> eventType) {
            return JSON.parseObject(data, eventType);
        }
    }

    /** 测试用领域事件。 */
    public static class RootEvent extends BaseDomainEvent {
        public RootEvent() {
            super("agg-root");
        }
    }

    /** 另一个测试用领域事件。 */
    public static class OtherEvent extends BaseDomainEvent {
        public OtherEvent() {
            super("agg-other");
        }
    }
}

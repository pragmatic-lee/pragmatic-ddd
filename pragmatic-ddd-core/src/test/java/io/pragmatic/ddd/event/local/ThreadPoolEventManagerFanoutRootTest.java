package io.pragmatic.ddd.event.local;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.pragmatic.ddd.event.BaseDomainEvent;
import io.pragmatic.ddd.event.internal.manager.AbstractEventManager;
import io.pragmatic.ddd.event.spi.ISubscriberOrderManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * 验证本地事件管理器对单根分发的降级行为：no-op + WARN，拓扑不变。
 *
 * @author wizard-lee
 */
class ThreadPoolEventManagerFanoutRootTest {

    private final Logger logger = (Logger) LoggerFactory.getLogger(AbstractEventManager.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private ThreadPoolEventManager manager;

    @BeforeEach
    void setUp() {
        this.appender.start();
        this.logger.addAppender(this.appender);
        this.manager = new ThreadPoolEventManager();
    }

    @AfterEach
    void tearDown() {
        this.manager.shutdown();
        this.logger.detachAppender(this.appender);
        this.appender.stop();
    }

    @Test
    void registerFanoutRoot_isNoOpWithWarn() {
        assertThatCode(() -> this.manager.registerFanoutRoot(LocalEvent.class)).doesNotThrowAnyException();

        assertThat(this.messages(Level.WARN)).singleElement().asString().contains("不支持单根分发");
        assertThat(this.manager.allEvents()).doesNotContainKey(LocalEvent.class.getSimpleName());
    }

    @Test
    void publishAfterFanoutRoot_stillTriggersEveryRootSubscriber() throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(2);
        this.manager.registerFanoutRoot(LocalEvent.class);
        this.manager.registerSubscriber("a", LocalEvent.class, event -> latch.countDown());
        this.manager.registerSubscriber("b", LocalEvent.class, event -> latch.countDown());

        this.manager.publish(new LocalEvent());

        assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(this.manager.allEvents().get(LocalEvent.class.getSimpleName()))
                .containsExactlyInAnyOrder("a", "b");
    }

    @Test
    void dispatchAliasIsAllowedLocally_becauseDispatchSemanticsIsMqOnly() {
        assertThatCode(() -> this.manager.registerSubscriber(
                "__dispatch__", LocalEvent.class, event -> {
                })).doesNotThrowAnyException();
    }

    @Test
    void virtualRootAliasIsRejectedLocally() {
        assertThatCode(() -> this.manager.registerSubscriber(
                ISubscriberOrderManager.ROOT_ALIAS, LocalEvent.class, event -> {
                }))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("保留别名");
    }

    private List<String> messages(Level level) {
        return this.appender.list.stream()
                .filter(event -> level == event.getLevel())
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    /** 本地投递用测试事件。 */
    public static class LocalEvent extends BaseDomainEvent {
        public LocalEvent() {
            super("agg-local");
        }
    }
}

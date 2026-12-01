package io.pragmatic.ddd.rocketmq.grpc;
import io.pragmatic.ddd.rocketmq.RocketMqProperties;

import io.pragmatic.ddd.event.IDomainEvent;
import io.pragmatic.ddd.event.spi.ITopicResolver;
import org.apache.rocketmq.client.apis.ClientException;
import org.apache.rocketmq.client.apis.message.Message;
import org.apache.rocketmq.client.apis.producer.Producer;
import org.apache.rocketmq.client.apis.producer.RecallReceipt;
import org.apache.rocketmq.client.apis.producer.SendReceipt;
import org.apache.rocketmq.client.apis.producer.Transaction;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 外部注入 Producer 的边界测试：其生命周期归应用所有，框架 shutdown 不得关闭。
 *
 * @author wizard-lee
 */
class RocketMqGrpcExternalProducerTest {

    /**
     * 外部注入 Producer 后调用 shutdown，框架不得关闭该 Producer。
     */
    @Test
    void shutdown_doesNotCloseExternallyInjectedProducer() {
        TrackingProducer producer = new TrackingProducer();
        RocketMqGrpcEventManager manager = RocketMqGrpcEventManager.builder()
                .config(new RocketMqProperties().setProxyAddr("127.0.0.1:8081"))
                .topicResolver(new NoopTopicResolver())
                .producer(producer)
                .build();

        manager.shutdown();

        assertThat(producer.closed).isFalse();
    }

    /**
     * 仅用于记录是否被关闭的 Producer 桩。
     */
    private static final class TrackingProducer implements Producer {

        private boolean closed = false;

        @Override
        public SendReceipt send(Message message) throws ClientException {
            throw new UnsupportedOperationException();
        }

        @Override
        public SendReceipt send(Message message, Transaction transaction) throws ClientException {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletableFuture<SendReceipt> sendAsync(Message message) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Transaction beginTransaction() throws ClientException {
            throw new UnsupportedOperationException();
        }

        @Override
        public RecallReceipt recallMessage(String messageId, String receiptHandle) throws ClientException {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletableFuture<RecallReceipt> recallMessageAsync(String messageId, String receiptHandle) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void close() {
            this.closed = true;
        }
    }

    /**
     * 空 topic 解析器桩。
     */
    private static final class NoopTopicResolver implements ITopicResolver {

        @Override
        public Set<String> getAllTopics() {
            return Set.of();
        }

        @Override
        public <T extends IDomainEvent> String resolveForType(Class<T> eventType) {
            return "noop_topic";
        }
    }
}

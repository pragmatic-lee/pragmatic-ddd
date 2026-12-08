package io.pragmatic.ddd.application.batch;

import io.pragmatic.ddd.application.ICommandExecutor;
import io.pragmatic.ddd.application.fixture.CountingEventManager;
import io.pragmatic.ddd.application.fixture.CountingRepository;
import io.pragmatic.ddd.application.fixture.DryRunAggregate;
import io.pragmatic.ddd.application.fixture.NoOpTransactionOperations;
import io.pragmatic.ddd.application.fixture.StubApplicationService;
import io.pragmatic.ddd.application.CommandExecutor;
import io.pragmatic.ddd.application.UnitOfWork;
import io.pragmatic.ddd.base.AggregateRoot;
import io.pragmatic.ddd.base.IRule;
import io.pragmatic.ddd.repository.IRepository;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 覆盖 Batch 编排核心：串行/并行保序、去重、异常隔离、回调、状态机与执行器委托。
 *
 * @author wizard-lee
 */
class BatchTest {

    private static ICommandExecutor countingExecutor(AtomicInteger counter) {
        return new ICommandExecutor() {
            @Override
            public <ID, T extends AggregateRoot<ID>> T execute(
                    T aggregateRoot, IRule<?> rule,
                    IRepository<ID, T> repository, Consumer<T> domainLogic) {
                counter.incrementAndGet();
                domainLogic.accept(aggregateRoot);
                return aggregateRoot;
            }
        };
    }

    @Test
    void serial_commit_preservesRegistrationOrder() {
        IBatch<Long, String> batch = new Batch<>(countingExecutor(new AtomicInteger()), BatchOptions.sequential());
        batch.register(1L, ctx -> BatchItemOutcome.success(1L, "a"));
        batch.register(2L, ctx -> BatchItemOutcome.success(2L, "b"));
        batch.register(3L, ctx -> BatchItemOutcome.success(3L, "c"));

        BatchResult<Long, String> result = batch.commit();

        assertThat(result.succeeded()).extracting(BatchItemOutcome.Success::value)
                .containsExactly("a", "b", "c");
        assertThat(result.total()).isEqualTo(3);
        assertThat(result.allSucceeded()).isTrue();
    }

    @Test
    void duplicateKeys_areSkippedInRegistrationOrder() {
        IBatch<Long, String> batch = new Batch<>(countingExecutor(new AtomicInteger()), BatchOptions.sequential());
        batch.register(1L, ctx -> BatchItemOutcome.success(1L, "a"));
        batch.register(2L, ctx -> BatchItemOutcome.success(2L, "b"));
        batch.register(1L, ctx -> BatchItemOutcome.success(1L, "dup"));

        BatchResult<Long, String> result = batch.commit();

        assertThat(result.succeeded()).extracting(BatchItemOutcome.Success::key).containsExactly(1L, 2L);
        assertThat(result.skipped()).extracting(BatchItemOutcome.Skipped::reason).containsExactly("DUPLICATE");
        assertThat(result.total()).isEqualTo(3);
    }

    @Test
    void itemException_isIsolatedAsFailed() {
        IBatch<Long, String> batch = new Batch<>(countingExecutor(new AtomicInteger()), BatchOptions.sequential());
        batch.register(1L, ctx -> BatchItemOutcome.success(1L, "a"));
        batch.register(2L, ctx -> {
            throw new IllegalStateException("boom");
        });
        batch.register(3L, ctx -> BatchItemOutcome.success(3L, "c"));

        BatchResult<Long, String> result = batch.commit();

        assertThat(result.succeeded()).extracting(BatchItemOutcome.Success::key).containsExactly(1L, 3L);
        assertThat(result.failed()).hasSize(1);
        assertThat(result.failed().get(0).key()).isEqualTo(2L);
        assertThat(result.failed().get(0).cause()).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void callbackException_doesNotAffectResult() {
        IBatch<Long, String> batch = new Batch<>(countingExecutor(new AtomicInteger()), BatchOptions.sequential());
        batch.onItemComplete(outcome -> {
            throw new IllegalStateException("callback boom");
        });
        batch.register(1L, ctx -> BatchItemOutcome.success(1L, "a"));

        BatchResult<Long, String> result = batch.commit();

        assertThat(result.allSucceeded()).isTrue();
    }

    @Test
    void callbackReceivesEveryOutcome() {
        List<Long> keys = new ArrayList<>();
        IBatch<Long, String> batch = new Batch<>(countingExecutor(new AtomicInteger()), BatchOptions.sequential());
        batch.onItemComplete(outcome -> keys.add(outcome.key()));
        batch.register(1L, ctx -> BatchItemOutcome.success(1L, "a"));
        batch.register(2L, ctx -> BatchItemOutcome.skipped(2L, "NO_CHANGE"));
        batch.register(3L, ctx -> BatchItemOutcome.success(3L, "c"));

        batch.commit();

        assertThat(keys).containsExactly(1L, 2L, 3L);
    }

    @Test
    void commitTwice_throwsBatchStateException() {
        IBatch<Long, String> batch = new Batch<>(countingExecutor(new AtomicInteger()), BatchOptions.sequential());
        batch.register(1L, ctx -> BatchItemOutcome.success(1L, "a"));
        batch.commit();

        assertThatThrownBy(batch::commit).isInstanceOf(BatchStateException.class);
    }

    @Test
    void registerAfterCommit_throwsBatchStateException() {
        IBatch<Long, String> batch = new Batch<>(countingExecutor(new AtomicInteger()), BatchOptions.sequential());
        batch.commit();

        assertThatThrownBy(() -> batch.register(1L, ctx -> BatchItemOutcome.success(1L, "a")))
                .isInstanceOf(BatchStateException.class);
    }

    @Test
    void standardRegister_delegatesToCommandExecutor() {
        AtomicInteger counter = new AtomicInteger();
        IBatch<Long, DryRunAggregate> batch = new Batch<>(countingExecutor(counter), BatchOptions.sequential());
        batch.register(1L, new DryRunAggregate(1L), null, null, DryRunAggregate::raiseEvent);

        BatchResult<Long, DryRunAggregate> result = batch.commit();

        assertThat(counter.get()).isOne();
        assertThat(result.succeeded()).hasSize(1);
    }

    @Test
    void parallel_commit_preservesRegistrationOrderDespiteOutOfOrderCompletion() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch firstStarted = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        try {
            IBatch<Long, String> batch = new Batch<>(countingExecutor(new AtomicInteger()),
                    BatchOptions.parallel(pool, 4));
            batch.register(1L, ctx -> {
                firstStarted.countDown();
                try {
                    releaseFirst.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
                return BatchItemOutcome.success(1L, "slow");
            });
            batch.register(2L, ctx -> BatchItemOutcome.success(2L, "fast"));

            CompletableFuture<BatchResult<Long, String>> future = batch.commitAsync();
            assertThat(firstStarted.await(5, TimeUnit.SECONDS)).isTrue();
            releaseFirst.countDown();

            BatchResult<Long, String> result = future.get(10, TimeUnit.SECONDS);
            assertThat(result.succeeded()).extracting(BatchItemOutcome.Success::value)
                    .containsExactly("slow", "fast");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void parallel_respectsMaxConcurrency() throws InterruptedException {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        AtomicInteger running = new AtomicInteger();
        AtomicInteger maxObserved = new AtomicInteger();
        CountDownLatch allDone = new CountDownLatch(6);
        try {
            IBatch<Long, String> batch = new Batch<>(countingExecutor(new AtomicInteger()),
                    BatchOptions.parallel(pool, 2));
            for (long i = 0; i < 6; i++) {
                long key = i;
                batch.register(key, ctx -> {
                    int current = running.incrementAndGet();
                    maxObserved.accumulateAndGet(current, Math::max);
                    try {
                        try {
                            Thread.sleep(20);
                        } catch (InterruptedException exception) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(exception);
                        }
                        return BatchItemOutcome.success(key, "v" + key);
                    } finally {
                        running.decrementAndGet();
                        allDone.countDown();
                    }
                });
            }
            BatchResult<Long, String> result = batch.commit();
            assertThat(result.succeeded()).hasSize(6);
            assertThat(allDone.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(maxObserved.get()).isLessThanOrEqualTo(2);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void beginBatch_usesServiceCommandExecutor() {
        CountingEventManager eventManager = new CountingEventManager();
        CountingRepository repository = new CountingRepository();
        AtomicInteger counter = new AtomicInteger();
        StubApplicationService service = new StubApplicationService(
                eventManager,
                countingExecutor(counter),
                () -> new UnitOfWork(eventManager, new NoOpTransactionOperations()));

        IBatch<Long, DryRunAggregate> batch = service.runBeginBatch(BatchOptions.sequential());
        batch.register(1L, new DryRunAggregate(1L), null, repository, DryRunAggregate::raiseEvent);
        batch.commit();

        assertThat(counter.get()).isOne();
    }
}

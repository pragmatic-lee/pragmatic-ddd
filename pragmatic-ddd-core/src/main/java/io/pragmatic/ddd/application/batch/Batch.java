package io.pragmatic.ddd.application.batch;

import io.pragmatic.ddd.application.ICommandExecutor;
import io.pragmatic.ddd.base.AggregateRoot;
import io.pragmatic.ddd.base.IRule;
import io.pragmatic.ddd.repository.IRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * 批处理默认实现：注册阶段按 key 去重并保序，提交阶段按执行策略逐项执行、隔离失败、保序组装结果。
 * 每条批项通过 IBatchItemContext 委托 ICommandExecutor，事务边界由执行器决定。
 *
 * @param <K> 批项去重键类型
 * @param <V> 批项成功产物类型
 * @author wizard-lee
 */
public class Batch<K, V> implements IBatch<K, V> {

    private static final Logger log = LoggerFactory.getLogger(Batch.class);

    private final ICommandExecutor commandExecutor;
    private final BatchOptions options;
    private final IBatchItemContext context;
    private final Map<K, Integer> keyIndex = new LinkedHashMap<>();
    private final List<Slot<K, V>> slots = new ArrayList<>();
    private final AtomicBoolean committed = new AtomicBoolean(false);

    private Consumer<BatchItemOutcome<K, V>> itemCallback;

    /** 以命令执行器与执行策略构造。 */
    public Batch(ICommandExecutor commandExecutor, BatchOptions options) {
        this.commandExecutor = Objects.requireNonNull(commandExecutor, "commandExecutor");
        this.options = Objects.requireNonNull(options, "options");
        this.context = new BatchItemContext(this.commandExecutor);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <ID, T extends AggregateRoot<ID>> IBatch<K, V> register(
            K key,
            T aggregateRoot,
            IRule<?> rule,
            IRepository<ID, T> repository,
            Consumer<T> domainLogic) {
        Objects.requireNonNull(aggregateRoot, "aggregateRoot");
        IBatchItemTask<K, V> task = ctx -> BatchItemOutcome.success(
                key,
                (V) ctx.execute(aggregateRoot, rule, repository, domainLogic));
        return this.register(key, task);
    }

    @Override
    public IBatch<K, V> register(K key, IBatchItemTask<K, V> task) {
        this.requireRegistering();
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(task, "task");
        if (this.keyIndex.containsKey(key)) {
            this.slots.add(Slot.skipped(key, "DUPLICATE"));
            return this;
        }
        this.keyIndex.put(key, this.slots.size());
        this.slots.add(Slot.pending(key, task));
        return this;
    }

    @Override
    public IBatch<K, V> onItemComplete(Consumer<BatchItemOutcome<K, V>> callback) {
        this.requireRegistering();
        this.itemCallback = Objects.requireNonNull(callback, "callback");
        return this;
    }

    @Override
    public BatchResult<K, V> commit() {
        this.markCommitted();
        if (options.mode() == BatchMode.SEQUENTIAL) {
            return this.executeSerial();
        }
        List<CompletableFuture<BatchItemOutcome<K, V>>> futures = this.submitParallel();
        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
        return this.assemble(this.collect(futures));
    }

    @Override
    public CompletableFuture<BatchResult<K, V>> commitAsync() {
        this.markCommitted();
        if (options.mode() == BatchMode.SEQUENTIAL) {
            return CompletableFuture.supplyAsync(this::executeSerial, options.executor());
        }
        List<CompletableFuture<BatchItemOutcome<K, V>>> futures = this.submitParallel();
        return CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]))
                .thenApply(ignored -> this.assemble(this.collect(futures)));
    }

    private BatchResult<K, V> executeSerial() {
        List<BatchItemOutcome<K, V>> outcomes = new ArrayList<>(this.slots.size());
        for (Slot<K, V> slot : this.slots) {
            outcomes.add(this.executeSlot(slot, null));
        }
        return this.assemble(outcomes);
    }

    private List<CompletableFuture<BatchItemOutcome<K, V>>> submitParallel() {
        Semaphore semaphore = new Semaphore(options.maxConcurrency());
        List<CompletableFuture<BatchItemOutcome<K, V>>> futures = new ArrayList<>(this.slots.size());
        for (Slot<K, V> slot : this.slots) {
            Slot<K, V> current = slot;
            futures.add(CompletableFuture.supplyAsync(
                    () -> this.executeSlot(current, semaphore), options.executor()));
        }
        return futures;
    }

    private BatchItemOutcome<K, V> executeSlot(Slot<K, V> slot, Semaphore semaphore) {
        if (slot.outcome() != null) {
            this.notifyCallback(slot.outcome());
            return slot.outcome();
        }
        if (semaphore != null) {
            try {
                semaphore.acquire();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                BatchItemOutcome<K, V> outcome = BatchItemOutcome.failed(slot.key(), exception);
                this.notifyCallback(outcome);
                return outcome;
            }
        }
        try {
            BatchItemOutcome<K, V> outcome;
            try {
                outcome = slot.task().run(this.context);
            } catch (Throwable exception) {
                outcome = BatchItemOutcome.failed(slot.key(), exception);
            }
            this.notifyCallback(outcome);
            return outcome;
        } finally {
            if (semaphore != null) {
                semaphore.release();
            }
        }
    }

    private void notifyCallback(BatchItemOutcome<K, V> outcome) {
        if (this.itemCallback == null) {
            return;
        }
        try {
            this.itemCallback.accept(outcome);
        } catch (Throwable exception) {
            log.warn("Batch item callback failed for key {}", outcome.key(), exception);
        }
    }

    private List<BatchItemOutcome<K, V>> collect(List<CompletableFuture<BatchItemOutcome<K, V>>> futures) {
        List<BatchItemOutcome<K, V>> outcomes = new ArrayList<>(futures.size());
        for (CompletableFuture<BatchItemOutcome<K, V>> future : futures) {
            outcomes.add(future.join());
        }
        return outcomes;
    }

    @SuppressWarnings("unchecked")
    private BatchResult<K, V> assemble(List<BatchItemOutcome<K, V>> outcomes) {
        List<BatchItemOutcome.Success<K, V>> succeeded = new ArrayList<>();
        List<BatchItemOutcome.Skipped<K, V>> skipped = new ArrayList<>();
        List<BatchItemOutcome.Failed<K, V>> failed = new ArrayList<>();
        for (BatchItemOutcome<K, V> outcome : outcomes) {
            if (outcome instanceof BatchItemOutcome.Success<?, ?> success) {
                succeeded.add((BatchItemOutcome.Success<K, V>) success);
            } else if (outcome instanceof BatchItemOutcome.Skipped<?, ?> skip) {
                skipped.add((BatchItemOutcome.Skipped<K, V>) skip);
            } else if (outcome instanceof BatchItemOutcome.Failed<?, ?> fail) {
                failed.add((BatchItemOutcome.Failed<K, V>) fail);
            }
        }
        return new BatchResult<>(succeeded, skipped, failed);
    }

    private void requireRegistering() {
        if (this.committed.get()) {
            throw new BatchStateException("Batch has been committed; register and onItemComplete are not allowed");
        }
    }

    private void markCommitted() {
        if (!this.committed.compareAndSet(false, true)) {
            throw new BatchStateException("Batch has already been committed");
        }
    }

    private record Slot<K, V>(K key, IBatchItemTask<K, V> task, BatchItemOutcome<K, V> outcome) {

        private static <K, V> Slot<K, V> pending(K key, IBatchItemTask<K, V> task) {
            return new Slot<>(key, task, null);
        }

        private static <K, V> Slot<K, V> skipped(K key, String reason) {
            return new Slot<>(key, null, BatchItemOutcome.skipped(key, reason));
        }
    }
}

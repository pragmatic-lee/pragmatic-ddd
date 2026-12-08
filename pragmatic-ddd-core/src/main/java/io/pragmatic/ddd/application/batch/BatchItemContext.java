package io.pragmatic.ddd.application.batch;

import io.pragmatic.ddd.application.ICommandExecutor;
import io.pragmatic.ddd.base.AggregateRoot;
import io.pragmatic.ddd.base.IRule;
import io.pragmatic.ddd.repository.IRepository;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * 批项上下文默认实现：仅把 execute 委托给当前服务的命令执行器。
 * 本类无状态、线程安全，整个批次可共用一个实例。
 *
 * @author wizard-lee
 */
public class BatchItemContext implements IBatchItemContext {

    private final ICommandExecutor commandExecutor;

    /** 以命令执行器构造，执行器非空。 */
    public BatchItemContext(ICommandExecutor commandExecutor) {
        this.commandExecutor = Objects.requireNonNull(commandExecutor, "commandExecutor");
    }

    @Override
    public <ID, T extends AggregateRoot<ID>> T execute(
            T aggregateRoot,
            IRule<?> rule,
            IRepository<ID, T> repository,
            Consumer<T> domainLogic) {
        return commandExecutor.execute(aggregateRoot, rule, repository, domainLogic);
    }
}

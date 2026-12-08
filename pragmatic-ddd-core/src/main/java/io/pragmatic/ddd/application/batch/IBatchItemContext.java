package io.pragmatic.ddd.application.batch;

import io.pragmatic.ddd.base.AggregateRoot;
import io.pragmatic.ddd.base.IRule;
import io.pragmatic.ddd.repository.IRepository;

import java.util.function.Consumer;

/**
 * 批项上下文契约：为任务提供框架执行原语，避免任务绕过命令执行器。
 *
 * @author wizard-lee
 */
public interface IBatchItemContext {

    /**
     * 委托当前服务的命令执行器执行单聚合根命令。
     *
     * @param <ID>          聚合根标识类型
     * @param <T>           聚合根类型
     * @param aggregateRoot 目标聚合根
     * @param rule          业务规则，为 null 时视为无规则约束
     * @param repository    仓储，用于持久化与事件分发
     * @param domainLogic   领域逻辑
     * @return 执行后的聚合根
     */
    <ID, T extends AggregateRoot<ID>> T execute(
            T aggregateRoot,
            IRule<?> rule,
            IRepository<ID, T> repository,
            Consumer<T> domainLogic);
}

package io.pragmatic.ddd.event.spi;

import io.pragmatic.ddd.event.IDomainEvent;
import io.pragmatic.ddd.event.internal.model.DeliveryPolicy;

/**
 * 领域事件注册端口：登记订阅者，以及为事件声明单根分发（扇出根）。
 *
 * <p>业务订阅者别名不得使用框架保留别名 {@code _root_}（虚拟根）与 {@code __dispatch__}（分发节点）。</p>
 *
 * @author wizard-lee
 */
public interface IEventRegistry {

    /**
     * 注册某场景的订阅者（默认执行条件、无依赖、立即投递）。
     *
     * @param <T>            领域事件类型
     * @param subscriberCode 订阅者别名
     * @param cls            订阅的事件类型
     * @param handle         事件处理逻辑
     */
    <T extends IDomainEvent> void registerSubscriber(String subscriberCode, Class<T> cls, IHandle<T> handle);

    /**
     * 注册订阅者，携带执行条件。
     *
     * @param <T>            领域事件类型
     * @param subscriberCode 订阅者别名
     * @param cls            订阅的事件类型
     * @param handle         事件处理逻辑
     * @param condition      执行条件
     */
    <T extends IDomainEvent> void registerSubscriber(String subscriberCode, Class<T> cls, IHandle<T> handle, IExecuteCondition<T> condition);

    /**
     * 注册订阅者，携带投递策略。
     *
     * @param <T>            领域事件类型
     * @param subscriberCode 订阅者别名
     * @param cls            订阅的事件类型
     * @param handle         事件处理逻辑
     * @param policy         投递策略
     */
    <T extends IDomainEvent> void registerSubscriber(String subscriberCode, Class<T> cls, IHandle<T> handle, DeliveryPolicy policy);

    /**
     * 注册订阅者，携带执行条件与前置依赖订阅者。
     *
     * @param <T>               领域事件类型
     * @param subscriberCode    订阅者别名
     * @param cls               订阅的事件类型
     * @param handle            事件处理逻辑
     * @param condition         执行条件
     * @param dependSubscriber  前置依赖的订阅者别名
     */
    <T extends IDomainEvent> void registerSubscriber(String subscriberCode, Class<T> cls, IHandle<T> handle, IExecuteCondition<T> condition, String dependSubscriber);

    /**
     * 注册订阅者，携带执行条件与投递策略。
     *
     * @param <T>            领域事件类型
     * @param subscriberCode 订阅者别名
     * @param cls            订阅的事件类型
     * @param handle         事件处理逻辑
     * @param condition      执行条件
     * @param policy         投递策略
     */
    <T extends IDomainEvent> void registerSubscriber(String subscriberCode, Class<T> cls, IHandle<T> handle, IExecuteCondition<T> condition, DeliveryPolicy policy);

    /**
     * 注册订阅者，携带执行条件、前置依赖订阅者与投递策略。
     *
     * @param <T>               领域事件类型
     * @param subscriberCode    订阅者别名
     * @param cls               订阅的事件类型
     * @param handle            事件处理逻辑
     * @param condition         执行条件
     * @param dependSubscriber  前置依赖的订阅者别名
     * @param policy            投递策略
     */
    <T extends IDomainEvent> void registerSubscriber(String subscriberCode, Class<T> cls, IHandle<T> handle, IExecuteCondition<T> condition, String dependSubscriber, DeliveryPolicy policy);

    /**
     * 为指定事件注册单根分发节点（扇出根）。
     *
     * <p>调用后该事件的写库路径只发送一条分发消息，由消费侧扇出到各真实订阅者；
     * 未调用的事件行为与调用前完全一致。</p>
     *
     * <p><b>必须在该事件的第一个订阅者注册之前调用</b>，否则抛 {@link IllegalStateException}；
     * 重复调用幂等。仅 MQ 实现（{@code AbstractMQEventManager} 子类）真实生效，
     * 本地实现为 no-op 并输出 WARN。</p>
     *
     * @param <T>       领域事件类型
     * @param eventType 需要恒定写路径的事件类型
     */
    <T extends IDomainEvent> void registerFanoutRoot(Class<T> eventType);
}

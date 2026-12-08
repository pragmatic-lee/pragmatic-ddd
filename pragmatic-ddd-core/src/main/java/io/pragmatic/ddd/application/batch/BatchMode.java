package io.pragmatic.ddd.application.batch;

/**
 * 批处理执行模式。
 *
 * @author wizard-lee
 */
public enum BatchMode {
    /** 串行：按注册顺序逐项执行，无需线程池。 */
    SEQUENTIAL,
    /** 并行：并发执行，结果仍按注册顺序组装。 */
    PARALLEL
}

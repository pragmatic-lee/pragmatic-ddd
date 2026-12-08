package io.pragmatic.ddd.application.batch;

import io.pragmatic.ddd.base.PragmaticException;

/**
 * 批处理生命周期非法状态异常：提交后注册、重复提交等非法操作抛出。
 *
 * @author wizard-lee
 */
public class BatchStateException extends PragmaticException {

    /** 以消息构造。 */
    public BatchStateException(String message) {
        super(message);
    }
}

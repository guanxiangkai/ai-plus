package io.github.guanxiangkai.web.plus.resilience;

/** 调用尚未执行就被拒绝。调用方可以按原因分别统计或转换响应。 */
public final class CallRejectedException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /** 拒绝时的保护状态。 */
    public enum Reason {
        /** 本地并发额度耗尽。 */
        CONCURRENCY_LIMIT,
        /** 熔断器未允许本次调用，包括半开时探测名额已占用。 */
        CIRCUIT_OPEN
    }

    private final Reason reason;

    CallRejectedException(String name, Reason reason) {
        super(name + ": " + reason);
        this.reason = reason;
    }

    /** 返回稳定的拒绝原因，不依赖底层库的异常类型和消息。 */
    public Reason reason() {
        return reason;
    }
}

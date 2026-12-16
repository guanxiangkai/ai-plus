package io.github.guanxiangkai.redis.plus.idempotent;

import java.time.Instant;
import java.util.UUID;

/**
 * 幂等状态快照。每次进入 PROCESSING 时分配独立执行标识，完成或失败时保留该标识。
 */
@SuppressWarnings("NullAway")
public record IdempotentState(Status status, String resultJson, String resultType, Instant createdAt, UUID executionId) {

    public enum Status {
        PROCESSING, DONE, FAILED
    }

    public IdempotentState {
        if (status == null) {
            throw new IllegalArgumentException("status must not be null");
        }
        if (createdAt == null) {
            throw new IllegalArgumentException("createdAt must not be null");
        }
        if (resultJson != null && resultType == null) {
            throw new IllegalArgumentException("resultType must not be null when resultJson is set");
        }
        if (resultJson == null && resultType != null) {
            throw new IllegalArgumentException("resultJson must not be null when resultType is set");
        }
    }

    /** 创建独立的执行占位，即使创建时间相同也能区分不同请求。 */
    public static IdempotentState processing() {
        return new IdempotentState(Status.PROCESSING, null, null, Instant.now(), UUID.randomUUID());
    }

    /** 生成本次执行的成功快照。 */
    public IdempotentState done(String json, String type) {
        return new IdempotentState(Status.DONE, json, type, Instant.now(), executionId);
    }

    /** 生成本次执行的失败快照。 */
    public IdempotentState failed() {
        return new IdempotentState(Status.FAILED, null, null, Instant.now(), executionId);
    }
}

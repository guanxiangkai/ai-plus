package io.github.guanxiangkai.redis.plus.idempotent.spi;

import java.time.Duration;
import java.util.Optional;

/**
 * 幂等状态存储。值是执行器生成的完整序列化快照，包含每次占位独有的执行标识。
 * 实现必须原子地比较原始值并更新状态及有效期。过期或不匹配时不得写入、删除或续期。
 */
public interface IdempotentStateStore {

    /**
     * 键不存在时写入本次 PROCESSING 快照和独立的处理超时，成功返回空。
     * 若已占用则原样返回当前快照，不改变其有效期。
     */
    Optional<String> tryAcquire(String idempotentKey, String processingValue, Duration processingTimeout);

    /**
     * 仅在当前快照与 expectedValue 完全一致时保存新快照并设置有效期。
     * 用于失败重试、完成、失败及同值续期。返回是否成功更新。
     */
    boolean compareAndSet(String idempotentKey, String expectedValue, String newValue, Duration ttl);

    /** 查询当前快照，不修改状态或有效期。 */
    Optional<String> getStatus(String idempotentKey);

    /** 仅在当前快照未变化时删除，返回是否删除成功。 */
    boolean compareAndDelete(String idempotentKey, String expectedValue);
}

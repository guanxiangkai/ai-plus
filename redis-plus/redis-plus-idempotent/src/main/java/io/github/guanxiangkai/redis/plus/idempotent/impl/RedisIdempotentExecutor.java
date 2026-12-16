package io.github.guanxiangkai.redis.plus.idempotent.impl;

import io.github.guanxiangkai.redis.plus.core.exception.RedisPlusException;
import io.github.guanxiangkai.redis.plus.core.util.ExceptionUtils;
import io.github.guanxiangkai.redis.plus.core.key.DefaultKeyNamingStrategy;
import io.github.guanxiangkai.redis.plus.core.key.KeyNamespaceUtils;
import io.github.guanxiangkai.redis.plus.core.key.KeyNamingStrategy;
import io.github.guanxiangkai.redis.plus.core.observation.RedisPlusObservationType;
import io.github.guanxiangkai.redis.plus.core.observation.RedisPlusObserver;
import io.github.guanxiangkai.redis.plus.core.observation.ObservationTags;
import io.github.guanxiangkai.redis.plus.core.serializer.ValueSerializer;
import io.github.guanxiangkai.redis.plus.idempotent.IdempotentExecutor;
import io.github.guanxiangkai.redis.plus.idempotent.IdempotentState;
import io.github.guanxiangkai.redis.plus.idempotent.spi.IdempotentStateStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * 基于 {@link IdempotentStateStore} SPI 的幂等执行器实现
 *
 * <p>状态流转（存储格式：结构化 JSON {@link IdempotentState}）：
 * <ul>
 *   <li>{@code PROCESSING} — 正在执行，直接拒绝同键请求</li>
 *   <li>{@code DONE}       — 执行完成，后续请求直接返回历史结果</li>
 *   <li>{@code FAILED}     — 执行失败，允许重试</li>
 * </ul>
 *
 * <p>所有 Redis 操作通过 {@link IdempotentStateStore} SPI 解耦；
 * 用户可替换为数据库存储或其他方案。
 */
@SuppressWarnings("NullAway")
public class RedisIdempotentExecutor implements IdempotentExecutor {

    private static final Logger log = LoggerFactory.getLogger(RedisIdempotentExecutor.class);

    private static final Duration DEFAULT_FAILURE_TTL = Duration.ofMinutes(5);
    private static final Duration DEFAULT_PROCESSING_TIMEOUT = Duration.ofMinutes(10);

    private final IdempotentStateStore stateStore;
    private final ValueSerializer serializer;
    private final String keyNamespace;
    private final KeyNamingStrategy keyNamingStrategy;
    private final RedisPlusObserver observer;
    /**
     * PROCESSING 状态 TTL，独立于业务结果 TTL。
     * 应设置为任务最大执行时间 + 安全缓冲，防止慢任务导致 PROCESSING key 提前过期，
     * 引发并发重复执行。
     */
    private final Duration processingTimeout;

    public RedisIdempotentExecutor(IdempotentStateStore stateStore,
                                   ValueSerializer serializer) {
        this(stateStore, serializer, null, new DefaultKeyNamingStrategy());
    }

    public RedisIdempotentExecutor(IdempotentStateStore stateStore,
                                   ValueSerializer serializer,
                                   String keyPrefix) {
        this(stateStore, serializer, keyPrefix, new DefaultKeyNamingStrategy(), RedisPlusObserver.noop());
    }

    public RedisIdempotentExecutor(IdempotentStateStore stateStore,
                                   ValueSerializer serializer,
                                   String keyPrefix,
                                   KeyNamingStrategy keyNamingStrategy) {
        this(stateStore, serializer, keyPrefix, keyNamingStrategy, RedisPlusObserver.noop());
    }

    public RedisIdempotentExecutor(IdempotentStateStore stateStore,
                                   ValueSerializer serializer,
                                   String keyPrefix,
                                   KeyNamingStrategy keyNamingStrategy,
                                   RedisPlusObserver observer) {
        this(stateStore, serializer, keyPrefix, keyNamingStrategy, observer, DEFAULT_PROCESSING_TIMEOUT);
    }

    public RedisIdempotentExecutor(IdempotentStateStore stateStore,
                                   ValueSerializer serializer,
                                   String keyPrefix,
                                   KeyNamingStrategy keyNamingStrategy,
                                   RedisPlusObserver observer,
                                   Duration processingTimeout) {
        this.stateStore = Objects.requireNonNull(stateStore, "stateStore must not be null");
        this.serializer = Objects.requireNonNull(serializer, "serializer must not be null");
        this.keyNamespace = KeyNamespaceUtils.namespace(keyPrefix, "redis-plus:idempotent");
        this.keyNamingStrategy = Objects.requireNonNull(keyNamingStrategy, "keyNamingStrategy must not be null");
        this.observer = observer != null ? observer : RedisPlusObserver.noop();
        requirePositiveTtl(processingTimeout);
        this.processingTimeout = processingTimeout;
    }

    private static void requirePositiveTtl(Duration ttl) {
        if (ttl.toMillis() < 1) {
            throw new IllegalArgumentException("幂等状态有效期不能小于 1 毫秒");
        }
    }

    @Override
    public <T> T executeOnce(String idempotentKey, Duration ttl, Supplier<T> task) {
        requirePositiveTtl(ttl);
        Objects.requireNonNull(task, "task");
        if (idempotentKey == null || idempotentKey.isBlank()) {
            throw new IllegalArgumentException("幂等键不能为空");
        }
        String redisKey = keyNamingStrategy.resolve(keyNamespace, idempotentKey);
        try {
            return observer.observe(RedisPlusObservationType.IDEMPOTENT,
                    ObservationTags.none(),
                    ObservationTags.idempotentKey(idempotentKey),
                    () -> {
                        // 占位值只序列化一次，重试和结束时都比较原始快照。
                        IdempotentState processing = IdempotentState.processing();
                        String snapshot = serializer.serialize(processing);
                        Optional<String> existing = stateStore.tryAcquire(redisKey, snapshot, processingTimeout);
                        if (existing.isPresent()) {
                            String current = existing.get();
                            IdempotentState state = deserializeState(current);
                            if (state.status() == IdempotentState.Status.DONE) {
                                return restoreResult(state);
                            }
                            if (state.status() != IdempotentState.Status.FAILED
                                    || !stateStore.compareAndSet(redisKey, current, snapshot, processingTimeout)) {
                                throw new RedisPlusException("幂等操作正在处理中，请稍后重试");
                            }
                        }
                        return executeTask(redisKey, processing, snapshot, ttl, task);
                    });
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable t) {
            throw new RedisPlusException("幂等观测执行失败", t);
        }
    }

    private <T> T executeTask(String redisKey, IdempotentState processing, String snapshot,
                              Duration ttl, Supplier<T> task) {
        T result;
        try {
            result = task.get();
        } catch (Throwable error) {
            try {
                String failed = serializer.serialize(processing.failed());
                if (!stateStore.compareAndSet(redisKey, snapshot, failed, DEFAULT_FAILURE_TTL)) {
                    log.warn("[redis-plus] 幂等执行权已失效，跳过失败状态写入");
                }
            } catch (Exception markError) {
                error.addSuppressed(markError);
            }
            return ExceptionUtils.sneakyThrow(error);
        }

        // 业务已完成。序列化或存储异常不能把一次成功操作标记为可立即重试的业务失败。
        String resultJson = result != null ? serializer.serialize(result) : null;
        String resultType = result != null ? result.getClass().getName() : null;
        String done = serializer.serialize(processing.done(resultJson, resultType));
        if (!stateStore.compareAndSet(redisKey, snapshot, done, ttl)) {
            throw new RedisPlusException("幂等执行权已失效，业务结果未写入");
        }
        return result;
    }

    private IdempotentState deserializeState(String json) {
        try {
            return Objects.requireNonNull(serializer.deserialize(json, IdempotentState.class));
        } catch (Exception e) {
            throw new RedisPlusException("幂等状态反序列化失败", e);
        }
    }

    @SuppressWarnings({"unchecked", "TypeParameterUnusedInFormals"})
    private <T> T restoreResult(IdempotentState state) {
        if (state.resultJson() == null) return null;
        if (state.resultType() == null) return null;
        try {
            Class<T> type = (Class<T>) Class.forName(state.resultType());
            return serializer.deserialize(state.resultJson(), type);
        } catch (ClassNotFoundException e) {
            throw new RedisPlusException(
                    "幂等历史结果类型不可加载，type=" + state.resultType(), e);
        }
    }
}

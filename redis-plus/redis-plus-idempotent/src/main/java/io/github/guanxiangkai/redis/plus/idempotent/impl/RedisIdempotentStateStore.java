package io.github.guanxiangkai.redis.plus.idempotent.impl;

import io.github.guanxiangkai.redis.plus.core.script.DefaultRedisScriptExecutor;
import io.github.guanxiangkai.redis.plus.core.script.RedisScriptExecutor;
import io.github.guanxiangkai.redis.plus.idempotent.spi.IdempotentStateStore;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.Collections;
import java.util.Optional;

/** 使用单键 Lua 脚本原子地比较幂等状态快照并写入新状态或删除。 */
public class RedisIdempotentStateStore implements IdempotentStateStore {

    /** CAS 占位脚本：仅当 Key 不存在时设置 PROCESSING 状态 */
    private static final String TRY_ACQUIRE_SCRIPT = """
            local existing = redis.call('GET', KEYS[1])
            if existing then
                return existing
            end
            redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
            return nil
            """;

    /** 快照相同时才允许切换状态及有效期 */
    private static final String COMPARE_AND_SET_SCRIPT = """
            local current = redis.call('GET', KEYS[1])
            if current == ARGV[1] then
                redis.call('SET', KEYS[1], ARGV[2], 'PX', ARGV[3])
                return 1
            end
            return 0
            """;

    private static final String COMPARE_AND_DELETE_SCRIPT = """
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                return redis.call('DEL', KEYS[1])
            end
            return 0
            """;

    private final StringRedisTemplate redisTemplate;
    private final RedisScriptExecutor scriptExecutor;

    public RedisIdempotentStateStore(StringRedisTemplate redisTemplate) {
        this(redisTemplate, new DefaultRedisScriptExecutor(redisTemplate));
    }

    public RedisIdempotentStateStore(StringRedisTemplate redisTemplate, RedisScriptExecutor scriptExecutor) {
        this.redisTemplate = redisTemplate;
        this.scriptExecutor = scriptExecutor;
    }

    @Override
    public Optional<String> tryAcquire(String idempotentKey, String processingValue, Duration processingTimeout) {
        String existing = scriptExecutor.execute(TRY_ACQUIRE_SCRIPT, String.class,
                Collections.singletonList(idempotentKey), processingValue, String.valueOf(processingTimeout.toMillis()));
        return Optional.ofNullable(existing);
    }

    @Override
    public boolean compareAndSet(String idempotentKey, String expectedValue, String newValue, Duration ttl) {
        Long result = scriptExecutor.execute(COMPARE_AND_SET_SCRIPT, Long.class,
                Collections.singletonList(idempotentKey), expectedValue, newValue, String.valueOf(ttl.toMillis()));
        return Long.valueOf(1L).equals(result);
    }

    @Override
    public Optional<String> getStatus(String idempotentKey) {
        return Optional.ofNullable(redisTemplate.opsForValue().get(idempotentKey));
    }

    @Override
    public boolean compareAndDelete(String idempotentKey, String expectedValue) {
        Long result = scriptExecutor.execute(COMPARE_AND_DELETE_SCRIPT, Long.class,
                Collections.singletonList(idempotentKey), expectedValue);
        return Long.valueOf(1L).equals(result);
    }
}

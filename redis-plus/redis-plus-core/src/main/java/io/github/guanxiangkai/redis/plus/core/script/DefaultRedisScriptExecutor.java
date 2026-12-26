package io.github.guanxiangkai.redis.plus.core.script;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import io.github.guanxiangkai.redis.plus.core.redis.RedisBackend;
import io.github.guanxiangkai.redis.plus.core.redis.StringRedisBackend;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.util.List;
import java.util.Objects;

/**
 * 按脚本原文和返回类型复用 Spring Data Redis 脚本，默认容量为 256 个条目。
 * 脚本实例负责缓存 EVALSHA 所需的摘要，执行参数和 Redis 键不进入缓存。
 */
public class DefaultRedisScriptExecutor implements RedisScriptExecutor {

    private record ScriptKey(String source, Class<?> resultType) {
        ScriptKey {
            Objects.requireNonNull(source);
            Objects.requireNonNull(resultType);
        }
    }

    private final RedisBackend redisBackend;
    private final LoadingCache<ScriptKey, DefaultRedisScript<?>> scriptCache = Caffeine.newBuilder()
            .maximumSize(Integer.parseInt(System.getProperty("redis-plus.script.cache.maximum-size", "256")))
            .build(key -> new DefaultRedisScript<>(key.source(), key.resultType()));

    public DefaultRedisScriptExecutor(StringRedisTemplate redisTemplate) {
        this.redisBackend = new StringRedisBackend(redisTemplate);
    }

    public DefaultRedisScriptExecutor(RedisBackend redisBackend) {
        this.redisBackend = redisBackend;
    }

    int cachedScriptCount() {
        scriptCache.cleanUp();
        return Math.toIntExact(scriptCache.estimatedSize());
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T execute(String script, Class<T> resultType, List<String> keys, Object... args) {
        // 返回类型参与键的相等性比较，缓存命中时与本次调用的 T 一致。
        var redisScript = (DefaultRedisScript<T>) scriptCache.get(new ScriptKey(script, resultType));
        return redisBackend.execute(redisScript, keys, args);
    }
}

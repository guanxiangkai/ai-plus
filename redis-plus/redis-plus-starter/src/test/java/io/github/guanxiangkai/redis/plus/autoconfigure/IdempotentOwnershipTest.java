package io.github.guanxiangkai.redis.plus.autoconfigure;

import io.github.guanxiangkai.redis.plus.autoconfigure.idempotent.RedisPlusIdempotentAutoConfiguration;
import io.github.guanxiangkai.redis.plus.autoconfigure.properties.RedisPlusIdempotentProperties;
import io.github.guanxiangkai.redis.plus.cache.serializer.JacksonValueSerializer;
import io.github.guanxiangkai.redis.plus.core.exception.RedisPlusException;
import io.github.guanxiangkai.redis.plus.core.key.DefaultKeyNamingStrategy;
import io.github.guanxiangkai.redis.plus.core.observation.RedisPlusObserver;
import io.github.guanxiangkai.redis.plus.idempotent.IdempotentState;
import io.github.guanxiangkai.redis.plus.idempotent.impl.RedisIdempotentExecutor;
import io.github.guanxiangkai.redis.plus.idempotent.spi.IdempotentStateStore;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IdempotentOwnershipTest {

    private static final Duration TTL = Duration.ofHours(1);
    private static final String KEY = "redis-plus:idempotent:order";
    private final SnapshotStore store = new SnapshotStore();
    private final JacksonValueSerializer serializer = new JacksonValueSerializer(new ObjectMapper());
    private final RedisIdempotentExecutor executor = new RedisIdempotentExecutor(store, serializer);

    @Test
    void expiryAndReacquisitionRejectLateSuccess() {
        assertThatThrownBy(() -> executor.executeOnce("order", TTL, () -> {
            var owner = state().executionId();
            assertThat(owner).isNotNull();
            store.expire();
            assertThat(executor.executeOnce("order", TTL, () -> "winner")).isEqualTo("winner");
            assertThat(state().executionId()).isNotEqualTo(owner);
            return "late";
        })).isInstanceOf(RedisPlusException.class).hasMessageContaining("执行权");

        assertThat(executor.executeOnce("order", TTL, () -> "duplicate")).isEqualTo("winner");
    }

    @Test
    void failedRetryOwnsItsSnapshotAndPreservesBusinessException() {
        var failure = new IllegalStateException("业务失败");
        assertThatThrownBy(() -> executor.executeOnce("order", TTL, () -> {
            throw failure;
        })).isSameAs(failure);
        assertThat(state().status()).isEqualTo(IdempotentState.Status.FAILED);
        var firstOwner = state().executionId();

        assertThatThrownBy(() -> executor.executeOnce("order", TTL, () -> {
            assertThat(state().executionId()).isNotEqualTo(firstOwner);
            assertThatThrownBy(() -> executor.executeOnce("order", TTL, () -> "duplicate"))
                    .isInstanceOf(RedisPlusException.class).hasMessageContaining("正在处理");
            store.expire();
            assertThat(executor.executeOnce("order", TTL, () -> "winner")).isEqualTo("winner");
            throw failure;
        })).isSameAs(failure);
        assertThat(executor.executeOnce("order", TTL, () -> "duplicate")).isEqualTo("winner");
    }

    @Test
    void configuredProcessingTimeoutIsIndependentOfResultTtl() {
        var properties = new RedisPlusIdempotentProperties();
        properties.setProcessingTimeout(Duration.ofSeconds(17));
        var configured = new RedisPlusIdempotentAutoConfiguration().redisIdempotentExecutor(
                store, serializer, new DefaultKeyNamingStrategy(), RedisPlusObserver.noop(), properties);
        assertThat(configured.executeOnce("order", TTL, () -> {
            assertThat(store.ttl).isEqualTo(Duration.ofSeconds(17));
            return "ok";
        })).isEqualTo("ok");
        assertThat(store.ttl).isEqualTo(TTL);
    }

    @Test
    void invalidTtlDoesNotAcquireOrExecute() {
        assertThatThrownBy(() -> executor.executeOnce("order", Duration.ofNanos(1), () -> "invalid"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(store.getStatus(KEY)).isEmpty();
    }

    private IdempotentState state() {
        return serializer.deserialize(store.getStatus(KEY).orElseThrow(), IdempotentState.class);
    }

    /** 单线程重放超时与竞争的执行顺序，真实原子操作由 Redis 集成测试验证。 */
    private static final class SnapshotStore implements IdempotentStateStore {
        private final Map<String, String> records = new HashMap<>();
        private Duration ttl = Duration.ZERO;

        void expire() {
            records.remove(KEY);
        }

        @Override
        public Optional<String> tryAcquire(String key, String value, Duration timeout) {
            var previous = Optional.ofNullable(records.putIfAbsent(key, value));
            if (previous.isEmpty()) {
                ttl = timeout;
            }
            return previous;
        }

        @Override
        public boolean compareAndSet(String key, String expected, String value, Duration timeout) {
            if (!records.replace(key, expected, value)) {
                return false;
            }
            ttl = timeout;
            return true;
        }

        @Override
        public Optional<String> getStatus(String key) {
            return Optional.ofNullable(records.get(key));
        }

        @Override
        public boolean compareAndDelete(String key, String expected) {
            return records.remove(key, expected);
        }
    }
}

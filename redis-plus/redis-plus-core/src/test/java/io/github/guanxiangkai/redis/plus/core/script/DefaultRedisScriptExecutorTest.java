package io.github.guanxiangkai.redis.plus.core.script;

import io.github.guanxiangkai.redis.plus.core.redis.RedisBackend;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class DefaultRedisScriptExecutorTest {
    @Test
    void appliesConfiguredCapacityPerExecutor() {
        String key = "redis-plus.script.cache.maximum-size";
        String previous = System.getProperty(key);
        try {
            System.setProperty(key, "2");
            RedisBackend backend = mock(RedisBackend.class);
            var executor = new DefaultRedisScriptExecutor(backend);
            for (int i = 0; i < 20; i++) {
                executor.execute("return " + i, Long.class);
            }
            assertEquals(2, executor.cachedScriptCount());
            System.setProperty(key, "-1");
            assertThrows(IllegalArgumentException.class, () -> new DefaultRedisScriptExecutor(backend));
        } finally {
            if (previous == null) {
                System.clearProperty(key);
            } else {
                System.setProperty(key, previous);
            }
        }
    }

    @Test
    void cachesBySourceAndResultTypeOnlyAndBoundsScriptCount() {
        RedisBackend backend = mock(RedisBackend.class);
        var executor = new DefaultRedisScriptExecutor(backend);
        String first = "return 'Aa'";
        String second = "return 'BB'";
        assertEquals(first.hashCode(), second.hashCode());
        executor.execute(first, String.class, List.of("a"), "1");
        executor.execute(first, String.class, List.of("b"), "2");
        executor.execute(second, String.class);
        executor.execute(first, Long.class);
        for (int i = 0; i < 600; i++) {
            executor.execute("return " + i, Long.class);
        }
        executor.execute(first, String.class);
        var calls = List.copyOf(mockingDetails(backend).getInvocations());
        RedisScript<?> script = calls.getFirst().getArgument(0);
        assertSame(script, calls.get(1).getArgument(0));
        assertEquals(first, script.getScriptAsString());
        assertEquals(String.class, script.getResultType());
        assertEquals(List.of("b"), calls.get(1).getArguments()[1]);
        assertEquals("2", calls.get(1).getArguments()[2]);
        assertEquals(second, ((RedisScript<?>) calls.get(2).getArgument(0)).getScriptAsString());
        assertEquals(Long.class, ((RedisScript<?>) calls.get(3).getArgument(0)).getResultType());
        assertEquals(first, ((RedisScript<?>) calls.getLast().getArgument(0)).getScriptAsString());
        assertTrue(executor.cachedScriptCount() <= 256);
    }
}

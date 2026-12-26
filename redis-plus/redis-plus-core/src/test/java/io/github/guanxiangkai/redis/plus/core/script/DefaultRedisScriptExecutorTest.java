package io.github.guanxiangkai.redis.plus.core.script;

import io.github.guanxiangkai.redis.plus.core.redis.RedisBackend;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DefaultRedisScriptExecutorTest {
    @Test
    void cachesBySourceAndResultTypeOnlyAndEvictsColdScripts() {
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
        assertNotSame(script, calls.getLast().getArgument(0));
    }
}

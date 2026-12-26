package io.github.guanxiangkai.redis.plus.core.invoke;

import org.junit.jupiter.api.Test;
import org.springframework.expression.ParseException;
import org.springframework.expression.spel.support.StandardEvaluationContext;

import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class SpelExpressionCacheTest {

    @Test
    void bypassesOneOffInputsWhenFullAndAdmitsRepeatedOnes() {
        var cache = new SpelExpressionCache(8);
        var hot = cache.get("'hot'");
        for (int i = 1; i < 8; i++) {
            cache.get("'warm" + i + "'");
        }
        assertEquals(8, cache.size());
        var first = cache.get("'next'");
        assertSame(hot, cache.get("'hot'"));
        var second = cache.get("'next'");
        assertNotSame(first, second);
        assertSame(second, cache.get("'next'"));
        assertTrue(cache.size() <= 8);
    }

    @Test
    void hashCollisionDoesNotShareExpressionsOrInvocationValues() throws Exception {
        var cache = new SpelExpressionCache(4);
        for (int i = 0; i < 4; i++) {
            cache.get("'" + i + "'");
        }
        assertEquals(4, cache.size());
        String a = "#p0 + 'Aa'";
        String b = "#p0 + 'BB'";
        assertEquals(a.hashCode(), b.hashCode());
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(8)) {
            var tasks = new ArrayList<Future<?>>();
            for (int i = 0; i < 64; i++) {
                String prefix = "user-" + i;
                tasks.add(workers.submit(() -> {
                    var context = new StandardEvaluationContext();
                    context.setVariable("p0", prefix);
                    start.await();
                    for (int j = 0; j < 40; j++) {
                        assertEquals(prefix + "Aa", cache.get(a).getValue(context));
                        assertEquals(prefix + "BB", cache.get(b).getValue(context));
                    }
                    return null;
                }));
            }
            start.countDown();
            for (var task : tasks) {
                task.get(10, TimeUnit.SECONDS);
            }
        }
        assertTrue(cache.size() <= 4);
    }

    @Test
    void parseErrorsDoNotReplaceValidEntries() {
        var cache = new SpelExpressionCache(1);
        var original = cache.get("'valid'");
        assertThrows(ParseException.class, () -> cache.get("#p0 + ("));
        assertThrows(ParseException.class, () -> cache.get("#p0 + ("));
        assertSame(original, cache.get("'valid'"));
        assertEquals(1, cache.size());
    }

    @Test
    void zeroDisablesStorageAndNegativeCapacityIsInvalid() {
        var disabled = new SpelExpressionCache(0);
        assertNotSame(disabled.get("#p0"), disabled.get("#p0"));
        assertEquals(0, disabled.size());
        assertThrows(IllegalArgumentException.class, () -> new SpelExpressionCache(-1));
    }
}

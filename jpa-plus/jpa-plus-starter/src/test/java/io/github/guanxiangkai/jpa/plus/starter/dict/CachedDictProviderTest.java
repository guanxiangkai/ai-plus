package io.github.guanxiangkai.jpa.plus.starter.dict;

import io.github.guanxiangkai.jpa.plus.field.dict.model.DictTranslateItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(15)
class CachedDictProviderTest {
    private static List<DictTranslateItem> items(String code, int version) {
        return List.of(new DictTranslateItem(code, "1", "v" + version, "primary", 1));
    }

    @Test
    void expiryIsMeasuredFromWriteAndReadsDoNotExtendIt() {
        var clock = new AtomicLong();
        var calls = new AtomicInteger();
        var provider = new CachedDictProvider(code -> items(code, calls.incrementAndGet()), 2, 1024, clock::get);
        assertEquals("v1", provider.getLabel("a", 1).orElseThrow());
        clock.set(TimeUnit.SECONDS.toNanos(1));
        assertEquals("v1", provider.getLabels("a", Set.of("1")).get("1"));
        clock.set(TimeUnit.SECONDS.toNanos(3));
        assertEquals(items("a", 2), provider.getItems("a"));
        assertEquals(items("b", 3), provider.getItems("b"));
        provider.onApplicationEvent(DictCacheEvictEvent.of(this, "a"));
        assertEquals(items("b", 3), provider.getItems("b"));
        assertEquals(items("a", 4), provider.getItems("a"));
        provider.onApplicationEvent(DictCacheEvictEvent.evictAll(this));
        assertEquals(items("b", 5), provider.getItems("b"));
        assertEquals(items("a", 6), provider.getItems("a"));
    }

    @Test
    void negativeCapacityIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new CachedDictProvider(code -> List.of(), 300, -1));
    }

    @Test
    void nonPositiveTtlDoesNotCache() {
        for (long ttl : new long[]{0, -1}) {
            var calls = new AtomicInteger();
            var provider = new CachedDictProvider(code -> items(code, calls.incrementAndGet()), ttl);
            assertEquals(items("a", 1), provider.getItems("a"));
            assertEquals(items("a", 2), provider.getItems("a"));
        }
    }

    @Test
    void retriesAfterFailureAndCachesEmptyLists() {
        var calls = new AtomicInteger();
        var failure = new IllegalStateException("offline");
        var caller = Thread.currentThread();
        var provider = new CachedDictProvider(code -> {
            assertSame(caller, Thread.currentThread());
            if (calls.incrementAndGet() == 1) {
                throw failure;
            }
            return List.of();
        }, 300);
        assertSame(failure, assertThrows(IllegalStateException.class, () -> provider.getItems("a")));
        assertTrue(provider.getItems("a").isEmpty());
        assertTrue(provider.getItems("a").isEmpty());
        assertEquals(2, calls.get());
    }

    @Test
    void concurrentMissesShareOneLoad() throws Exception {
        var calls = new AtomicInteger();
        var ready = new CountDownLatch(16);
        var provider = new CachedDictProvider(code -> {
            int version = calls.incrementAndGet();
            await(ready);
            return items(code, version);
        }, 300);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var results = java.util.stream.IntStream.range(0, 16).mapToObj(i -> workers.submit(() -> {
                ready.countDown();
                return provider.getItems("a");
            })).toList();
            for (var result : results) {
                assertEquals(items("a", 1), result.get(5, TimeUnit.SECONDS));
            }
        }
        assertEquals(1, calls.get());
    }

    @Test
    void evictionWhileLoadingPreventsStaleRepopulation() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        var provider = new CachedDictProvider(code -> {
            int version = calls.incrementAndGet();
            if (version == 1) {
                started.countDown();
                await(release);
            }
            return items(code, version);
        }, 300);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var original = workers.submit(() -> provider.getItems("a"));
            try {
                await(started);
                provider.onApplicationEvent(DictCacheEvictEvent.of(this, "a"));
                assertEquals(items("a", 2), workers.submit(() -> provider.getItems("a")).get(5, TimeUnit.SECONDS));
            } finally {
                release.countDown();
            }
            assertEquals(items("a", 1), original.get(5, TimeUnit.SECONDS));
            assertEquals(items("a", 2), provider.getItems("a"));
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }
}

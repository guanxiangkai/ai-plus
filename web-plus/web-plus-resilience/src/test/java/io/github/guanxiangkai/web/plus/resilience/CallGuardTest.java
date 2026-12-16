package io.github.guanxiangkai.web.plus.resilience;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;
import reactor.util.context.Context;

import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static io.github.guanxiangkai.web.plus.resilience.CallRejectedException.Reason.*;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class CallGuardTest {
    private static CallGuard guard(int minimum) {
        return new CallGuard("outbound", 1, 4, minimum, 50, Duration.ofMinutes(1));
    }

    @Test
    void validatesExternalSettings() {
        assertThrows(IllegalArgumentException.class, () -> new CallGuard(" ", 1, 1, 1, 50, Duration.ofSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> new CallGuard("x", 0, 1, 1, 50, Duration.ofSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> new CallGuard("x", 1, 1, 2, 50, Duration.ofSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> new CallGuard("x", 1, 1, 1, Float.NaN, Duration.ofSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> new CallGuard("x", 1, 1, 1, 50, Duration.ZERO));
    }

    @Test
    void acquiresOnSubscriptionAndPreservesDemandAndContext() {
        var guard = guard(1);
        var calls = new AtomicInteger();
        var requested = new AtomicInteger();
        Flux<String> response = guard.stream(() -> {
            calls.incrementAndGet();
            return Flux.deferContextual(ctx -> Flux.just(ctx.<String>get("id"), "done"))
                    .doOnRequest(n -> requested.addAndGet((int) n));
        });
        assertEquals(0, calls.get());
        assertEquals(7, guard.execute(() -> 7));
        StepVerifier.create(response.contextWrite(Context.of("id", "first")), 0)
                .thenRequest(1).expectNext("first")
                .then(() -> {
                    assertEquals(1, requested.get());
                    assertEquals(CONCURRENCY_LIMIT, assertThrows(CallRejectedException.class,
                            () -> guard.execute(() -> fail("不应调用"))).reason());
                })
                .thenRequest(1).expectNext("done").verifyComplete();
        StepVerifier.create(response.contextWrite(Context.of("id", "second")))
                .expectNext("second", "done").verifyComplete();
        assertEquals(2, calls.get());
    }

    @Test
    void holdsTheSlotAcrossThreadsAndRejectsBeforeBuildingTheStream() throws Exception {
        var guard = guard(1);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var result = executor.submit(() -> guard.execute(() -> {
                entered.countDown();
                try {
                    return release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(ex);
                }
            }));
            try {
                assertTrue(entered.await(3, TimeUnit.SECONDS));
                StepVerifier.create(guard.stream(() -> fail("不应创建上游")))
                        .expectErrorSatisfies(ex -> assertEquals(CONCURRENCY_LIMIT,
                                assertInstanceOf(CallRejectedException.class, ex).reason())).verify();
            } finally {
                release.countDown();
            }
            assertTrue(result.get(3, TimeUnit.SECONDS));
        }
        assertEquals(42, guard.execute(() -> 42));
    }

    @Test
    void cancelAndIsolationDoNotPolluteTheCircuitOrLeakSlots() {
        var guard = guard(1);
        for (int i = 0; i < 10; i++) {
            StepVerifier.create(guard.stream(() -> Flux.just(1).concatWith(Flux.never())))
                    .expectNext(1)
                    .then(() -> assertEquals(CONCURRENCY_LIMIT, assertThrows(CallRejectedException.class,
                            () -> guard.execute(() -> fail("不应调用"))).reason()))
                    .thenCancel().verify();
        }
        assertThrows(CancellationException.class, () -> guard.execute(() -> { throw new CancellationException(); }));
        assertEquals("ok", guard.execute(() -> "ok"));
    }

    @Test
    void partialOutputIsNotSuccessAndNoFailureIsRetried() {
        var guard = guard(2);
        var cause = new IllegalStateException("upstream");
        var calls = new AtomicInteger();
        StepVerifier.create(guard.stream(() -> {
            calls.incrementAndGet();
            return Flux.range(1, 10).concatWith(Flux.error(cause));
        })).expectNextCount(10).expectErrorMatches(ex -> ex == cause).verify();
        assertEquals(1, calls.get());
        assertEquals(1, guard.execute(() -> 1));
        var ex = assertThrows(CallRejectedException.class, () -> guard.execute(() -> fail("不应调用")));
        assertEquals(CIRCUIT_OPEN, ex.reason());
        StepVerifier.create(guard.stream(() -> fail("不应创建上游")))
                .expectErrorSatisfies(error -> assertEquals(CIRCUIT_OPEN,
                        assertInstanceOf(CallRejectedException.class, error).reason())).verify();
    }

    @Test
    void synchronousSupplierFailuresArePropagatedAndCounted() {
        var guard = guard(2);
        var failure = new IllegalArgumentException("test");
        assertSame(failure, assertThrows(IllegalArgumentException.class,
                () -> guard.execute(() -> { throw failure; })));
        StepVerifier.create(guard.stream(() -> { throw failure; }))
                .expectErrorMatches(actual -> actual == failure).verify();
        assertEquals(CIRCUIT_OPEN, assertThrows(CallRejectedException.class,
                () -> guard.execute(() -> 1)).reason());
    }

    @Test
    void releasesBeforeTerminalCallbackAndTreatsEmptyAsSuccess() {
        var guard = guard(2);
        StepVerifier.create(guard.stream(Flux::<Integer>empty)
                        .concatWith(guard.stream(() -> Flux.just(7))))
                .expectNext(7).verifyComplete();
        StepVerifier.create(guard.stream(() -> Flux.<Integer>error(new IllegalStateException()))
                        .onErrorResume(IllegalStateException.class, e -> guard.stream(() -> Flux.just(9))))
                .expectNext(9).verifyComplete();
    }

    @Test
    void cancelledHalfOpenProbeCanBeReplaced() throws Exception {
        var guard = new CallGuard("probe", 2, 1, 1, 100, Duration.ofMillis(100));
        assertThrows(IllegalStateException.class, () -> guard.execute(() -> { throw new IllegalStateException(); }));
        Thread.sleep(150);
        StepVerifier.create(guard.stream(() -> Flux.just(1).concatWith(Flux.never())))
                .expectNext(1)
                .then(() -> assertEquals(CIRCUIT_OPEN, assertThrows(CallRejectedException.class,
                        () -> guard.execute(() -> 1)).reason()))
                .thenCancel().verify();
        assertEquals(2, guard.execute(() -> 2));
        assertEquals(3, guard.execute(() -> 3));
    }
}

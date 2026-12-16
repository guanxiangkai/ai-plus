package io.github.guanxiangkai.web.plus.resilience;

import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * 同步调用与响应式订阅共享一组并发许可和计数熔断窗口。
 * 每个隔离目标应长期复用一个实例。调用方负责超时、调度和重试决策。
 */
public final class CallGuard {
    private final Bulkhead bulkhead;
    private final CircuitBreaker breaker;

    /**
     * @param name 保护目标的稳定名称
     * @param maxConcurrentCalls 并发上限，满载时立即拒绝
     * @param windowSize 统计窗口容纳的调用数
     * @param minimumCalls 判定失败率所需的最小调用数，不得超过窗口
     * @param failureRateThreshold 触发熔断的失败百分比，范围 (0, 100]
     * @param openDuration 再次允许单个半开探测前的等待时间，至少一毫秒
     */
    public CallGuard(String name, int maxConcurrentCalls, int windowSize, int minimumCalls,
                     float failureRateThreshold, Duration openDuration) {
        Objects.requireNonNull(openDuration, "openDuration");
        if (name == null || name.isBlank() || maxConcurrentCalls < 1 || minimumCalls < 1
                || minimumCalls > windowSize || !(failureRateThreshold > 0 && failureRateThreshold <= 100)
                || openDuration.compareTo(Duration.ofMillis(1)) < 0
                || openDuration.compareTo(Duration.ofMillis(Long.MAX_VALUE)) > 0) {
            throw new IllegalArgumentException("无效的调用保护参数");
        }
        bulkhead = Bulkhead.of(name, BulkheadConfig.custom()
                .maxConcurrentCalls(maxConcurrentCalls)
                .maxWaitDuration(Duration.ZERO)
                .build());
        breaker = CircuitBreaker.of(name, CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(windowSize)
                .minimumNumberOfCalls(minimumCalls)
                .failureRateThreshold(failureRateThreshold)
                .waitDurationInOpenState(openDuration)
                .permittedNumberOfCallsInHalfOpenState(1)
                // 长连接的存续时间不代表失败，窗口只使用调用结果。
                .slowCallDurationThreshold(Duration.ofNanos(Long.MAX_VALUE))
                .build());
    }

    /** 同步执行一次。拒绝时抛出 CallRejectedException，业务异常原样传播。 */
    public <T> T execute(Supplier<T> work) {
        Objects.requireNonNull(work, "work");
        try (Permit permit = acquire()) {
            T value;
            try {
                value = work.get();
            } catch (RuntimeException | Error failure) {
                permit.failed(failure);
                throw failure;
            }
            permit.succeeded();
            return value;
        }
    }

    /**
     * 每次订阅独立获取许可，再创建上游。完成或失败只记一次，取消不计入窗口。
     * 拒绝通过 onError 传递，不缓存数据，不改变请求数量或执行线程。
     */
    public <T> Flux<T> stream(Supplier<Flux<T>> work) {
        Objects.requireNonNull(work, "work");
        return Flux.using(this::acquire, permit -> Flux.defer(work)
                .doOnComplete(permit::succeeded)
                .doOnError(permit::failed), Permit::close, true);
    }

    private Permit acquire() {
        // 先隔离后熔断，满载不会占用半开探测许可或产生失败样本。
        if (!bulkhead.tryAcquirePermission()) {
            throw new CallRejectedException(bulkhead.getName(), CallRejectedException.Reason.CONCURRENCY_LIMIT);
        }
        try {
            if (!breaker.tryAcquirePermission()) {
                throw new CallRejectedException(breaker.getName(), CallRejectedException.Reason.CIRCUIT_OPEN);
            }
            return new Permit();
        } catch (RuntimeException | Error failure) {
            bulkhead.releasePermission();
            throw failure;
        }
    }

    /** 取消可以与终止信号并发。只有取得结算权的一方能记录结果并归还许可。 */
    private final class Permit implements AutoCloseable {
        private final AtomicBoolean finished = new AtomicBoolean();
        private final long start = System.nanoTime();

        private void succeeded() {
            finish(() -> breaker.onSuccess(System.nanoTime() - start, TimeUnit.NANOSECONDS));
        }

        private void failed(Throwable failure) {
            if (failure instanceof CallRejectedException || failure instanceof CancellationException) {
                close();
            } else {
                finish(() -> breaker.onError(System.nanoTime() - start, TimeUnit.NANOSECONDS, failure));
            }
        }

        @Override
        public void close() {
            finish(breaker::releasePermission);
        }

        private void finish(Runnable outcome) {
            if (finished.compareAndSet(false, true)) {
                try {
                    outcome.run();
                } finally {
                    bulkhead.onComplete();
                }
            }
        }
    }
}

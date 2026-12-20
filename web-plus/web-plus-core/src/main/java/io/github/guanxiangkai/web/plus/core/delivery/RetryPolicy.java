package io.github.guanxiangkai.web.plus.core.delivery;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * 只计算下一次投递的等待时长，不调度、不阻塞，也不重试调用本身。
 *
 * @param maxAttempts 总尝试次数，包含第一次投递
 * @param initialDelay 第一次失败后的等待时长，零表示可立即重试
 * @param maxDelay 等待上限，不得小于初始值
 */
public record RetryPolicy(int maxAttempts, Duration initialDelay, Duration maxDelay) {
    public RetryPolicy {
        Objects.requireNonNull(initialDelay, "initialDelay");
        Objects.requireNonNull(maxDelay, "maxDelay");
        if (maxAttempts < 1 || initialDelay.isNegative() || maxDelay.compareTo(initialDelay) < 0) {
            throw new IllegalArgumentException("总尝试次数必须为正，且 0 <= initialDelay <= maxDelay");
        }
    }

    /** 已失败次数从 1 开始。每次加倍并封顶，达到总次数时不再重试。 */
    public Optional<Duration> nextDelay(int failedAttempts) {
        if (failedAttempts < 1) {
            throw new IllegalArgumentException("failedAttempts 必须从 1 开始");
        }
        if (failedAttempts >= maxAttempts) {
            return Optional.empty();
        }
        Duration delay = initialDelay;
        if (!delay.isZero()) {
            for (int i = 1; i < failedAttempts; i++) {
                // 先比较剩余空间再相加，避免转换为毫秒丢失精度或产生溢出。
                if (delay.compareTo(maxDelay.minus(delay)) >= 0) {
                    return Optional.of(maxDelay);
                }
                delay = delay.plus(delay);
            }
        }
        return Optional.of(delay);
    }
}

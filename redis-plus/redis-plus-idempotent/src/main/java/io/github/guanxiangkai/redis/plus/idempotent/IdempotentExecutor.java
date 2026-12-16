package io.github.guanxiangkai.redis.plus.idempotent;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * 幂等执行器统一抽象
 *
 * <p>处理有效期内拒绝同键并发请求，结果有效期内直接返回历史结果。
 * 状态机为 {@code PROCESSING → DONE / FAILED}。处理超时后可再次执行，
 * 原任务不能覆盖新状态。业务外部副作用仍需通过业务唯一键等机制保护。
 *
 * <p>使用示例：
 * <pre>
 * // 编程式
 * OrderResult result = idempotentExecutor.executeOnce(
 *     "order:pay:" + orderId, Duration.ofHours(24),
 *     () -> paymentService.pay(orderId));
 *
 * // 注解式（由 AOP 切面驱动）
 * {@literal @}Idempotent(key = "'order:pay:' + #orderId", ttl = 24, unit = HOURS)
 * public OrderResult payOrder(Long orderId) { ... }
 * </pre>
 */
public interface IdempotentExecutor {

    /**
     * 幂等执行业务逻辑。
     *
     * @param idempotentKey 幂等键（唯一标识本次业务操作）
     * @param ttl           结果保留时长（至少 1 毫秒，过期后允许再次执行）
     * @param task          业务逻辑
     * @param <T>           返回值类型
     * @return 本次执行结果，或缓存的历史结果
     * @throws io.github.guanxiangkai.redis.plus.core.exception.RedisPlusException 请求正在处理，或执行权失效导致结果无法保存
     */
    <T> T executeOnce(String idempotentKey, Duration ttl, Supplier<T> task);
}


package io.github.guanxiangkai.redis.plus.idempotent.annotation;

import java.lang.annotation.*;
import java.util.concurrent.TimeUnit;

/**
 * 幂等注解
 *
 * <p>执行占位有效时拒绝同键请求；执行成功后，在结果有效期内返回历史结果。
 * 占位超时后允许重新执行，业务副作用应另行保证幂等。
 *
 * <p>示例：
 * <pre>
 * // 基于请求参数的幂等
 * {@literal @}Idempotent(key = "'order:create:' + #request.clientOrderId", ttl = 24)
 * public OrderResult createOrder(OrderRequest request) { ... }
 *
 * // 更短的幂等窗口（防止接口重试）
 * {@literal @}Idempotent(key = "'sms:send:' + #phone", ttl = 60, unit = TimeUnit.SECONDS)
 * public void sendSms(String phone) { ... }
 * </pre>
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Idempotent {

    /**
     * 幂等键，支持 SpEL 表达式。
     * 建议包含业务场景标识，如 {@code "'order:pay:' + #orderId"}
     */
    String key();

    /**
     * 结果保留时长（默认 24，换算后至少 1 毫秒）。
     * 过期后允许再次执行。
     */
    long ttl() default 24;

    /**
     * 时间单位（默认小时）。
     */
    TimeUnit unit() default TimeUnit.HOURS;
}


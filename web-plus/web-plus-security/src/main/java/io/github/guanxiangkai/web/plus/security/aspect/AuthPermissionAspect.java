package io.github.guanxiangkai.web.plus.security.aspect;

import io.github.guanxiangkai.web.plus.security.annotation.RequiresAnyRole;
import io.github.guanxiangkai.web.plus.security.annotation.RequiresLogin;
import io.github.guanxiangkai.web.plus.security.annotation.RequiresPermission;
import io.github.guanxiangkai.web.plus.security.annotation.RequiresRole;
import io.github.guanxiangkai.web.plus.security.spi.PermissionResolver;
import io.github.guanxiangkai.web.plus.core.context.CurrentUser;
import io.github.guanxiangkai.web.plus.core.spi.CurrentUserProvider;
import io.github.guanxiangkai.web.plus.core.util.SafeSpelTemplateEvaluator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.annotation.AnnotationUtils;
import reactor.core.Exceptions;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.lang.reflect.Method;

/**
 * 权限校验 AOP 切面（同步 + 响应式双模式）
 * <p>
 * 拦截标注了以下注解的方法，在执行前校验当前用户是否满足权限要求：
 * <ul>
 *   <li>{@link RequiresLogin} —— 需要已登录</li>
 *   <li>{@link RequiresPermission} —— 需要特定权限，权限值支持 SpEL 模板（{@code #{expr}}）</li>
 *   <li>{@link RequiresRole} —— 需要特定角色（全部满足）</li>
 *   <li>{@link RequiresAnyRole} —— 需要任一角色（满足一个即可）</li>
 * </ul>
 * 注解可标注在方法上，也可标注在类上（类上的注解对所有方法生效）。
 * 方法注解优先于类注解。
 * </p>
 *
 * <h3>响应式支持</h3>
 * <p>
 * 当方法返回 {@link Mono} 或 {@link Flux} 时，切面通过
 * {@link CurrentUserProvider#getCurrentUserMono()} 从 Reactor Context 读取当前用户，
 * 将权限检查延迟到订阅时执行，彻底避免对 ThreadLocal 的隐式依赖。
 * 同步方法通过相同的身份提供者获取当前用户。
 * </p>
 *
 * <h3>SpEL 动态权限示例</h3>
 * <pre>
 * &#64;RequiresPermission("#{getPermissionPrefix() + ':list'}")
 * public Mono&lt;ApiResponse&lt;PageResponse&lt;LV&gt;&gt;&gt; list(Q query) { ... }
 * </pre>
 *
 * @author guanxiangkai
 * @since 1.0.0
 */
@Slf4j
@Aspect
@RequiredArgsConstructor
public class AuthPermissionAspect {

    private final PermissionResolver permissionResolver;
    private final CurrentUserProvider currentUserProvider;

    @Around("@within(io.github.guanxiangkai.web.plus.security.annotation.RequiresLogin)" +
            " || @annotation(io.github.guanxiangkai.web.plus.security.annotation.RequiresLogin)" +
            " || @within(io.github.guanxiangkai.web.plus.security.annotation.RequiresPermission)" +
            " || @annotation(io.github.guanxiangkai.web.plus.security.annotation.RequiresPermission)" +
            " || @within(io.github.guanxiangkai.web.plus.security.annotation.RequiresRole)" +
            " || @annotation(io.github.guanxiangkai.web.plus.security.annotation.RequiresRole)" +
            " || @within(io.github.guanxiangkai.web.plus.security.annotation.RequiresAnyRole)" +
            " || @annotation(io.github.guanxiangkai.web.plus.security.annotation.RequiresAnyRole)")
    public Object checkPermission(ProceedingJoinPoint joinPoint) throws Throwable {
        Method signature = ((MethodSignature) joinPoint.getSignature()).getMethod();
        Class<?> targetType = joinPoint.getTarget().getClass();
        Method method = AopUtils.getMostSpecificMethod(signature, targetType);
        Class<?> returnType = method.getReturnType();

        // 订阅时重新获取身份。鉴权成功前不得进入方法体，包括创建 Publisher 时的副作用。
        if (Mono.class.isAssignableFrom(returnType)) {
            return Mono.defer(currentUserProvider::getCurrentUserMono)
                    .defaultIfEmpty(java.util.Optional.empty())
                    .flatMap(user -> (Mono<?>) invokeAuthorized(method, joinPoint, user.orElse(null)));
        }
        if (Flux.class.isAssignableFrom(returnType)) {
            return Mono.defer(currentUserProvider::getCurrentUserMono)
                    .defaultIfEmpty(java.util.Optional.empty())
                    .flatMapMany(user -> (Flux<?>) invokeAuthorized(method, joinPoint, user.orElse(null)));
        }
        enforce(method, targetType, currentUserProvider.getCurrentUser().orElse(null), joinPoint);
        return joinPoint.proceed();
    }

    private Object invokeAuthorized(Method method, ProceedingJoinPoint joinPoint, CurrentUser user) {
        enforce(method, joinPoint.getTarget().getClass(), user, joinPoint);
        try {
            return joinPoint.proceed();
        } catch (Throwable failure) {
            throw Exceptions.propagate(failure);
        }
    }

    private void enforce(Method method, Class<?> clazz, CurrentUser user,
                         ProceedingJoinPoint joinPoint) {
        // ── @RequiresLogin ──
        RequiresLogin requiresLogin = findAnnotation(method, clazz, RequiresLogin.class);
        if (requiresLogin != null) {
            requireLogin(user);
        }
        if (isSuperAdmin(user)) {
            return;
        }

        // ── @RequiresRole ──
        RequiresRole requiresRole = findAnnotation(method, clazz, RequiresRole.class);
        if (requiresRole != null) {
            requireLogin(user);
            boolean ok = requiresRole.any()
                    ? permissionResolver.hasAnyRole(user, requiresRole.value())
                    : permissionResolver.hasAllRoles(user, requiresRole.value());
            if (!ok) throw permissionDenied("角色权限不足");
        }

        // ── @RequiresAnyRole ──
        RequiresAnyRole requiresAnyRole = findAnnotation(method, clazz, RequiresAnyRole.class);
        if (requiresAnyRole != null) {
            requireLogin(user);
            if (!permissionResolver.hasAnyRole(user, requiresAnyRole.value())) {
                throw permissionDenied(requiresAnyRole.message());
            }
        }

        // ── @RequiresPermission（支持 SpEL 模板） ──
        RequiresPermission requiresPermission = findAnnotation(method, clazz, RequiresPermission.class);
        if (requiresPermission != null) {
            requireLogin(user);
            boolean ok;
            if (requiresPermission.any()) {
                ok = false;
                for (String p : requiresPermission.value()) {
                    String resolved = resolvePermission(p, joinPoint);
                    if (permissionResolver.hasPermission(user, resolved)) {
                        ok = true;
                        break;
                    }
                }
            } else {
                ok = true;
                for (String p : requiresPermission.value()) {
                    String resolved = resolvePermission(p, joinPoint);
                    if (!permissionResolver.hasPermission(user, resolved)) {
                        ok = false;
                        break;
                    }
                }
            }
            if (!ok) throw permissionDenied("功能权限不足");
        }
    }

    // ── 私有工具 ────────────────────────────────────────────────

    /**
     * 解析权限值中的 SpEL 模板表达式（以 Controller 实例为 root object）。
     * <p>
     * 若值不包含 {@code #{} 则原样返回，否则按 SpEL 模板求值：
     * <pre>
     *   "#{getPermissionPrefix() + ':list'}"  →  "sys:user:list"
     * </pre>
     * </p>
     */
    private String resolvePermission(String expr, ProceedingJoinPoint jp) {
        if (expr == null || !expr.contains("#{")) {
            return expr;
        }
        try {
            return SafeSpelTemplateEvaluator.evaluate(expr, jp.getTarget());
        } catch (Exception e) {
            throw new IllegalStateException(
                    "[web-plus] 权限 SpEL 解析失败，请检查注解配置: expr=" + expr, e);
        }
    }

    private <A extends java.lang.annotation.Annotation> A findAnnotation(
            Method method, Class<?> clazz, Class<A> annotationType) {
        A ann = AnnotationUtils.findAnnotation(method, annotationType);
        if (ann == null) {
            ann = AnnotationUtils.findAnnotation(clazz, annotationType);
        }
        return ann;
    }

    private void requireLogin(CurrentUser user) {
        if (user == null) {
            throw new io.github.guanxiangkai.web.plus.error.exception.AuthException(
                    io.github.guanxiangkai.web.plus.error.enums.WebErrorCode.UNAUTHORIZED);
        }
    }

    private boolean isSuperAdmin(CurrentUser user) {
        return user != null && Boolean.TRUE.equals(user.superAdmin());
    }

    private io.github.guanxiangkai.web.plus.error.exception.PermissionDeniedException permissionDenied(String msg) {
        return new io.github.guanxiangkai.web.plus.error.exception.PermissionDeniedException(msg);
    }
}

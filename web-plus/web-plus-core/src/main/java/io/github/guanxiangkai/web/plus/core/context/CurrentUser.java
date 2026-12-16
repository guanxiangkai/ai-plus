package io.github.guanxiangkai.web.plus.core.context;

import java.util.Collections;
import java.util.Map;
import java.util.Set;

/**
 * 当前登录用户上下文（不可变值对象）
 * <p>
 * 由认证过滤器解析 Token 后构建，存储在 {@link CurrentUserHolder} 的 ThreadLocal 中，
 * 通过 {@code SecurityUtils} 在任意业务层获取。
 * </p>
 *
 * @author guanxiangkai
 * @since 1.0.0
 */
public record CurrentUser(
        String userId,
        String nickname,
        String tenantId,
        String deptId,
        Set<String> deptIds,
        Set<String> roles,
        Set<String> permissions,
        Boolean superAdmin,
        String deviceType,
        long loginTime,
        Map<String, Object> extraClaims
) {

    public CurrentUser {
        deptIds = deptIds != null ? Collections.unmodifiableSet(new java.util.LinkedHashSet<>(deptIds)) : Set.of();
        roles = roles != null ? Collections.unmodifiableSet(new java.util.LinkedHashSet<>(roles)) : Set.of();
        permissions = permissions != null ? Collections.unmodifiableSet(new java.util.LinkedHashSet<>(permissions)) : Set.of();
        superAdmin = Boolean.TRUE.equals(superAdmin);
        extraClaims = extraClaims != null ? Collections.unmodifiableMap(new java.util.LinkedHashMap<>(extraClaims)) : Map.of();
    }

    /**
     * 快速构建（仅 userId）
     */
    public static CurrentUser ofUserId(String userId) {
        return new CurrentUser(userId, null, null, null,
                Set.of(), Set.of(), Set.of(), false, null, System.currentTimeMillis(), Map.of());
    }

}

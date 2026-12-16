package io.github.guanxiangkai.web.plus.security.aspect;

import io.github.guanxiangkai.web.plus.core.context.CurrentUser;
import io.github.guanxiangkai.web.plus.error.exception.AuthException;
import io.github.guanxiangkai.web.plus.error.exception.PermissionDeniedException;
import io.github.guanxiangkai.web.plus.security.annotation.RequiresPermission;
import io.github.guanxiangkai.web.plus.security.spi.PermissionResolver;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReactivePermissionTest {

    static class Handler {
        int calls;

        @RequiresPermission("record:view")
        public Mono<Integer> one() {
            return Mono.just(++calls);
        }

        @RequiresPermission("record:view")
        public Flux<Integer> many() {
            return Flux.just(++calls);
        }
    }

    @Test
    void permissionSnapshotCannotBeChangedByMutatingTheSourceCollections() {
        var permissions = new java.util.HashSet<String>();
        var roles = new java.util.HashSet<String>();
        var claims = new java.util.HashMap<String, Object>();
        var user = new CurrentUser("one", null, null, null, null, roles, permissions, false, null, 0L, claims);
        permissions.add("record:write");
        roles.add("admin");
        claims.put("scope", "all");
        assertThat(user.permissions()).isEmpty();
        assertThat(user.roles()).isEmpty();
        assertThat(user.extraClaims()).isEmpty();
    }

    @Test
    void onlyInvokeTargetAfterPermissionCheckForEachSubscription() {
        var current = new AtomicReference<CurrentUser>();
        var target = new Handler();
        var factory = new AspectJProxyFactory(target);
        PermissionResolver resolver = new PermissionResolver() {
            @Override
            public boolean hasPermission(CurrentUser user, String permission) {
                return "granted".equals(user.userId()) && "record:view".equals(permission);
            }

            @Override
            public boolean hasRole(CurrentUser user, String role) {
                return false;
            }
        };
        factory.addAspect(new AuthPermissionAspect(resolver, () -> Optional.ofNullable(current.get())));
        Handler proxy = factory.getProxy();
        var one = proxy.one();
        var many = proxy.many();
        assertThat(target.calls).isZero();
        assertThatThrownBy(one::block).isInstanceOf(AuthException.class);
        assertThatThrownBy(many::blockLast).isInstanceOf(AuthException.class);
        current.set(CurrentUser.ofUserId("refused"));
        assertThatThrownBy(one::block).isInstanceOf(PermissionDeniedException.class);
        assertThatThrownBy(many::blockLast).isInstanceOf(PermissionDeniedException.class);
        assertThat(target.calls).isZero();
        current.set(CurrentUser.ofUserId("granted"));
        assertThat(one.block()).isEqualTo(1);
        assertThat(many.blockLast()).isEqualTo(2);
        current.set(null);
        assertThatThrownBy(one::block).isInstanceOf(AuthException.class);
        assertThat(target.calls).isEqualTo(2);
    }
}

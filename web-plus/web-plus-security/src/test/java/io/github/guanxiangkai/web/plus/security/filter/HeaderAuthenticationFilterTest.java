package io.github.guanxiangkai.web.plus.security.filter;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.guanxiangkai.web.plus.core.util.UserClaimsCodec;
import io.github.guanxiangkai.web.plus.core.constants.AuthConstants;
import io.github.guanxiangkai.web.plus.core.context.CurrentUser;
import io.github.guanxiangkai.web.plus.core.context.CurrentUserHolder;
import io.github.guanxiangkai.web.plus.core.properties.TrustedForwardProperties;
import io.github.guanxiangkai.web.plus.security.authorization.AuthorizationScope;
import io.github.guanxiangkai.web.plus.security.context.UserContext;
import io.github.guanxiangkai.web.plus.security.context.UserContextThreadLocalAccessor;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class HeaderAuthenticationFilterTest {

    @Test
    void shouldAuthenticateInternalServiceWhenTrustedTokenExistsWithoutUserId() {
        TrustedForwardProperties properties = trustedForwardProperties();
        HeaderAuthenticationFilter filter = new HeaderAuthenticationFilter(properties);
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/internal/user/findByUsername")
                        .header(properties.getHeaderName(), properties.getToken())
                        .build()
        );

        AtomicReference<String> principalRef = new AtomicReference<>();
        AtomicReference<Boolean> authenticatedRef = new AtomicReference<>();
        AtomicReference<UserContext> userContextRef = new AtomicReference<>();

        WebFilterChain chain = webExchange -> ReactiveSecurityContextHolder.getContext()
                .doOnNext(context -> {
                    principalRef.set(context.getAuthentication().getName());
                    authenticatedRef.set(context.getAuthentication().isAuthenticated());
                })
                .then(Mono.deferContextual(ctx -> {
                    userContextRef.set(ctx.get(UserContextThreadLocalAccessor.KEY));
                    return Mono.empty();
                }));

        filter.filter(exchange, chain).block();

        assertThat(principalRef.get()).isEqualTo(AuthConstants.HeaderConstants.INTERNAL_SERVICE_USER_ID);
        assertThat(authenticatedRef.get()).isTrue();
        assertThat(userContextRef.get()).isNotNull();
        assertThat(userContextRef.get().userId()).isEqualTo(AuthConstants.HeaderConstants.INTERNAL_SERVICE_USER_ID);
    }

    @Test
    void shouldPassThroughWhenNoTrustedHeadersProvided() {
        TrustedForwardProperties properties = trustedForwardProperties();
        HeaderAuthenticationFilter filter = new HeaderAuthenticationFilter(properties);
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/public/ping").build()
        );

        AtomicBoolean chainInvoked = new AtomicBoolean(false);
        AtomicReference<String> principalRef = new AtomicReference<>();

        WebFilterChain chain = webExchange -> {
            chainInvoked.set(true);
            return ReactiveSecurityContextHolder.getContext()
                    .doOnNext(context -> principalRef.set(context.getAuthentication().getName()))
                    .then();
        };

        filter.filter(exchange, chain).block();

        assertThat(chainInvoked).isTrue();
        assertThat(principalRef.get()).isNull();
    }

    @Test
    void shouldRejectForgedUserHeaderWithoutTrustedToken() {
        TrustedForwardProperties properties = trustedForwardProperties();
        HeaderAuthenticationFilter filter = new HeaderAuthenticationFilter(properties);
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/internal/user/findByUsername")
                        .header(AuthConstants.HeaderConstants.USER_ID, "1001")
                        .build()
        );

        AtomicBoolean chainInvoked = new AtomicBoolean(false);
        WebFilterChain chain = webExchange -> {
            chainInvoked.set(true);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertThat(chainInvoked).isFalse();
        assertThat(exchange.getResponse().getStatusCode()).isNotNull();
        assertThat(exchange.getResponse().getStatusCode().value()).isEqualTo(401);
    }

    @Test
    void shouldExposePermissionsAsGrantedAuthorities() {
        TrustedForwardProperties properties = trustedForwardProperties();
        HeaderAuthenticationFilter filter = new HeaderAuthenticationFilter(properties,
                (userId, superAdmin) -> new AuthorizationScope(
                        Set.of(),
                        Set.of("system:menu:list", "system:import-template:list"),
                        Set.of()
                ));
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/system/menu/page")
                        .header(properties.getHeaderName(), properties.getToken())
                        .header(AuthConstants.HeaderConstants.USER_ID, "1001")
                        .header(AuthConstants.HeaderConstants.USER_CLAIMS,
                                """
                                        {"superAdmin":false}
                                        """)
                        .build()
        );

        AtomicReference<Set<String>> authoritiesRef = new AtomicReference<>();
        AtomicReference<UserContext> userContextRef = new AtomicReference<>();

        WebFilterChain chain = webExchange -> ReactiveSecurityContextHolder.getContext()
                .doOnNext(context -> authoritiesRef.set(
                        context.getAuthentication().getAuthorities().stream()
                                .map(Object::toString)
                                .collect(Collectors.toSet())))
                .then(Mono.deferContextual(ctx -> {
                    userContextRef.set(ctx.get(UserContextThreadLocalAccessor.KEY));
                    return Mono.empty();
                }));

        filter.filter(exchange, chain).block();

        assertThat(authoritiesRef.get()).contains(
                "system:menu:list",
                "system:import-template:list"
        );
        assertThat(userContextRef.get().permissions()).containsExactlyInAnyOrder(
                "system:menu:list",
                "system:import-template:list"
        );
    }

    @Test
    void shouldDecodeBase64UrlClaimsAndPreserveChineseNickname() {
        TrustedForwardProperties properties = trustedForwardProperties();
        HeaderAuthenticationFilter filter = new HeaderAuthenticationFilter(properties);
        String claimsJson = """
                {"nickname":"管理员","superAdmin":false}
                """;
        String encodedClaims = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(claimsJson.getBytes(StandardCharsets.UTF_8));
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/system/user/profile")
                        .header(properties.getHeaderName(), properties.getToken())
                        .header(AuthConstants.HeaderConstants.USER_ID, "1001")
                        .header(AuthConstants.HeaderConstants.USER_CLAIMS, encodedClaims)
                        .header(AuthConstants.HeaderConstants.USER_CLAIMS_ENCODING, "base64url")
                        .build()
        );

        AtomicReference<UserContext> userContextRef = new AtomicReference<>();
        AtomicReference<CurrentUser> currentUserRef = new AtomicReference<>();
        WebFilterChain chain = webExchange -> Mono.deferContextual(ctx -> {
            userContextRef.set(ctx.get(UserContextThreadLocalAccessor.KEY));
            currentUserRef.set(ctx.get(CurrentUserHolder.REACTOR_CONTEXT_KEY));
            return Mono.empty();
        });

        filter.filter(exchange, chain).block();

        assertThat(userContextRef.get()).isNotNull();
        assertThat(userContextRef.get().claims().get("nickname")).isEqualTo("管理员");
        assertThat(currentUserRef.get()).isNotNull();
        assertThat(currentUserRef.get().nickname()).isEqualTo("管理员");
    }

    @Test
    void acceptsPlainAndEncodedClaimsWithoutChangingHeaderIdentity() {
        String json = """
                {"nickname":"管理员","superAdmin":"true","userId":"other","deptId":42,"deviceType":null}
                """;
        UserContext plain = forwarded(json, null);
        assertThat(plain.userId()).isEqualTo("header-user");
        assertThat(plain.tenantId()).isEqualTo("header-tenant");
        assertThat(plain.deptId()).isEqualTo("42");
        assertThat(plain.superAdmin()).isTrue();
        assertThat(plain.claims()).containsEntry("nickname", "管理员")
                .containsEntry("tenantId", "header-tenant").doesNotContainKey("deviceType");
        assertThat(forwarded(UserClaimsCodec.encode(json), null)).isEqualTo(plain);
        assertThat(forwarded(UserClaimsCodec.encode(json), "base64url")).isEqualTo(plain);
    }

    @Test
    void nestedClaimsUseJavaCollectionsAndDoNotGrantPermissions() {
        var user = forwarded(UserClaimsCodec.encode("""
                {"permissions":["read","write"],"extra":{"tags":["a","b"]}}
                """), "base64url");
        assertThat(user.claims().get("permissions")).isEqualTo(List.of("read", "write"));
        assertThat(user.claims().get("extra")).isEqualTo(Map.of("tags", List.of("a", "b")));
        assertThat(user.permissions()).isEmpty();
    }

    @Test
    void ignoresMalformedOptionalClaimsWithoutLoggingTheirContents() {
        Logger logger = (Logger) LoggerFactory.getLogger(HeaderAuthenticationFilter.class);
        ListAppender<ILoggingEvent> events = new ListAppender<>();
        events.start();
        Level previous = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        logger.addAppender(events);
        try {
            var properties = trustedForwardProperties();
            var rejected = MockServerWebExchange.from(MockServerHttpRequest.get("/private-marker")
                    .header(properties.getHeaderName(), "private-marker")
                    .header(AuthConstants.HeaderConstants.USER_ID, "header-user")
                    .build());
            new HeaderAuthenticationFilter(properties).filter(rejected,
                    ignored -> Mono.error(new AssertionError("untrusted request"))).block();
            assertThat(rejected.getResponse().getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.UNAUTHORIZED);
            for (String json : new String[]{
                    "not-json-private-marker", "null", "[]", "42",
                    "{\"superAdmin\":true,\"nickname\":private-marker}",
                    "{\"superAdmin\":true} {}",
                    "{\"superAdmin\":false,\"superAdmin\":true}"}) {
                UserContext user = forwarded(json, null);
                assertThat(user.userId()).isEqualTo("header-user");
                assertThat(user.tenantId()).isEqualTo("header-tenant");
                assertThat(user.superAdmin()).isFalse();
                assertThat(user.claims()).containsOnlyKeys("tenantId");
            }
            assertThat(forwarded("private-marker!", "base64url").superAdmin()).isFalse();
            assertThat(events.list).isNotEmpty().allSatisfy(event -> {
                assertThat(event.getFormattedMessage()).doesNotContain(
                        "private-marker", "header-user", "header-tenant", "test-trusted-token");
                assertThat(event.getThrowableProxy()).isNull();
            });
        } finally {
            logger.setLevel(previous);
            logger.detachAppender(events);
            events.stop();
        }
    }

    private UserContext forwarded(String claims, String encoding) {
        TrustedForwardProperties properties = trustedForwardProperties();
        var request = MockServerHttpRequest.get("/profile")
                .header(properties.getHeaderName(), properties.getToken())
                .header(AuthConstants.HeaderConstants.USER_ID, "header-user")
                .header(AuthConstants.HeaderConstants.TENANT_ID, "header-tenant")
                .header(AuthConstants.HeaderConstants.USER_CLAIMS, claims);
        if (encoding != null) {
            request.header(AuthConstants.HeaderConstants.USER_CLAIMS_ENCODING, encoding);
        }
        AtomicReference<UserContext> result = new AtomicReference<>();
        new HeaderAuthenticationFilter(properties).filter(MockServerWebExchange.from(request.build()),
                exchange -> Mono.deferContextual(ctx -> {
                    result.set(ctx.get(UserContextThreadLocalAccessor.KEY));
                    return Mono.empty();
                })).block();
        return result.get();
    }

    private TrustedForwardProperties trustedForwardProperties() {
        TrustedForwardProperties properties = new TrustedForwardProperties();
        properties.setToken("test-trusted-token");
        return properties;
    }
}

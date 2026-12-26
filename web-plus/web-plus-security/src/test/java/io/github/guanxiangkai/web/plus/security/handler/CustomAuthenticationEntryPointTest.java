package io.github.guanxiangkai.web.plus.security.handler;

import io.github.guanxiangkai.web.plus.core.constants.AuthConstants;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.authentication.BadCredentialsException;

import static org.assertj.core.api.Assertions.assertThat;

class CustomAuthenticationEntryPointTest {

    private final CustomAuthenticationEntryPoint entryPoint = new CustomAuthenticationEntryPoint();

    @Test
    void shouldTreatAuthorizationHeaderAsAuthenticationMaterial() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/sse/ticket")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                        .build()
        );

        assertThat(CustomAuthenticationEntryPoint.hasAuthenticationMaterial(exchange)).isTrue();
    }

    @Test
    void shouldTreatTrustedHeadersAsAuthenticationMaterial() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/sse/ticket")
                        .header(AuthConstants.HeaderConstants.USER_ID, "user-123")
                        .header(AuthConstants.HeaderConstants.TRUSTED_FORWARD_TOKEN, "trusted-token")
                        .build()
        );

        assertThat(CustomAuthenticationEntryPoint.hasAuthenticationMaterial(exchange)).isTrue();
    }

    @Test
    void shouldKeepUnauthorizedResponseWhenAuthenticationMaterialIsMissing() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/sse/ticket").build()
        );

        entryPoint.commence(exchange, new BadCredentialsException("Not Authenticated")).block();

        assertThat(CustomAuthenticationEntryPoint.hasAuthenticationMaterial(exchange)).isFalse();
        assertThat(exchange.getResponse().getStatusCode()).isNotNull();
        assertThat(exchange.getResponse().getStatusCode().value()).isEqualTo(401);
    }

    @Test
    void preservesUnauthorizedJsonContract() {
        var exchange = request();
        entryPoint.commence(exchange, new BadCredentialsException("private-marker")).block();
        assertError(exchange, 401, "未认证，请先登录");
    }

    @Test
    void preservesForbiddenJsonContract() {
        var exchange = request();
        new CustomAccessDeniedHandler().handle(exchange, new AccessDeniedException("private-marker")).block();
        assertError(exchange, 403, "权限不足，拒绝访问");
    }

    private static MockServerWebExchange request() {
        return MockServerWebExchange.from(MockServerHttpRequest.get("/profile")
                .header(HttpHeaders.AUTHORIZATION, "Bearer private-marker")
                .header(HttpHeaders.ORIGIN, "https://example.org").build());
    }

    private static void assertError(MockServerWebExchange exchange, int status, String message) {
        var response = exchange.getResponse();
        assertThat(response.getStatusCode().value()).isEqualTo(status);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        assertThat(response.getHeaders().getAccessControlAllowOrigin()).isNull();
        String body = response.getBodyAsString().block();
        assertThat(body).doesNotContain("private-marker");
        var json = JsonMapper.shared().readTree(body);
        assertThat(json.propertyNames()).containsExactlyInAnyOrder("code", "message", "timestamp");
        assertThat(json.get("code").isIntegralNumber()).isTrue();
        assertThat(json.get("code").intValue()).isEqualTo(status);
        assertThat(json.get("message").stringValue()).isEqualTo(message);
        assertThat(json.get("timestamp").isIntegralNumber()).isTrue();
        assertThat(json.get("timestamp").longValue()).isPositive();
    }
}

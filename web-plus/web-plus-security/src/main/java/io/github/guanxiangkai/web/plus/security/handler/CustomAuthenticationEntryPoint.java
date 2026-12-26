package io.github.guanxiangkai.web.plus.security.handler;

import io.github.guanxiangkai.web.plus.core.constants.AuthConstants;
import io.github.guanxiangkai.web.plus.core.model.ApiResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * 自定义认证入口点（WebFlux 响应式版本）
 * <p>
 * 实现 {@link ServerAuthenticationEntryPoint}，处理未认证（401）的请求，
 * 统一返回 {@link ApiResponse} JSON 格式。
 * </p>
 *
 * @author guanxiangkai
 * @since 1.0.0
 */
@Slf4j
public class CustomAuthenticationEntryPoint implements ServerAuthenticationEntryPoint {

    static boolean hasAuthenticationMaterial(ServerWebExchange exchange) {
        HttpHeaders headers = exchange.getRequest().getHeaders();
        return hasText(headers, HttpHeaders.AUTHORIZATION)
                || hasText(headers, AuthConstants.HeaderConstants.USER_ID)
                || hasText(headers, AuthConstants.HeaderConstants.TRUSTED_FORWARD_TOKEN);
    }

    private static boolean hasText(HttpHeaders headers, String headerName) {
        return StringUtils.hasText(headers.getFirst(headerName));
    }

    @Override
    public Mono<Void> commence(ServerWebExchange exchange, AuthenticationException ex) {
        if (hasAuthenticationMaterial(exchange)) {
            log.warn("认证失败的请求");
        } else {
            log.debug("未携带认证信息的请求");
        }

        return SecurityErrorResponse.write(exchange, HttpStatus.UNAUTHORIZED,
                ApiResponse.fail(ApiResponse.UNAUTHORIZED_CODE, "未认证，请先登录"));
    }
}

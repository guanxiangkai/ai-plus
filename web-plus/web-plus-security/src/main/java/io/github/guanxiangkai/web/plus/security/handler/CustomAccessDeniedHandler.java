package io.github.guanxiangkai.web.plus.security.handler;

import io.github.guanxiangkai.web.plus.core.model.ApiResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.server.authorization.ServerAccessDeniedHandler;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * 自定义访问拒绝处理器（WebFlux 响应式版本）
 * <p>
 * 实现 {@link ServerAccessDeniedHandler}，处理权限不足（403）的请求，
 * 统一返回 {@link ApiResponse} JSON 格式。
 * </p>
 *
 * @author guanxiangkai
 * @since 1.0.0
 */
@Slf4j
public class CustomAccessDeniedHandler implements ServerAccessDeniedHandler {

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, AccessDeniedException denied) {
        log.warn("权限不足的请求");

        return SecurityErrorResponse.write(exchange, HttpStatus.FORBIDDEN,
                ApiResponse.fail(ApiResponse.FORBIDDEN_CODE, "权限不足，拒绝访问"));
    }
}

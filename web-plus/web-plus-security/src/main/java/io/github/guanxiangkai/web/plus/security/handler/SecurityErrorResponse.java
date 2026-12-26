package io.github.guanxiangkai.web.plus.security.handler;

import io.github.guanxiangkai.web.plus.core.model.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

/** 固定认证错误的三个响应字段，跨域响应头由网关管理。 */
final class SecurityErrorResponse {
    private static final JsonMapper MAPPER = JsonMapper.shared();

    private SecurityErrorResponse() {
    }

    static Mono<Void> write(ServerWebExchange exchange, HttpStatus status, ApiResponse<?> error) {
        var response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        var body = MAPPER.createObjectNode()
                .put("code", error.code())
                .put("message", error.message())
                .put("timestamp", error.timestamp());
        byte[] bytes = MAPPER.writeValueAsBytes(body);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(bytes)));
    }
}

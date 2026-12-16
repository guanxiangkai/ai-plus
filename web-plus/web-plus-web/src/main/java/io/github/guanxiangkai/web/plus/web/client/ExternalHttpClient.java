package io.github.guanxiangkai.web.plus.web.client;

import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;
import reactor.core.publisher.Mono;

import java.lang.reflect.Array;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/** 使用应用提供的 WebClient 进行异步文本请求。 */
public final class ExternalHttpClient {

    private final WebClient client;

    /** 复用连接池和调用方注册的过滤器。 */
    public ExternalHttpClient(WebClient.Builder builder) {
        this.client = builder.build();
    }

    /**
     * 请求已转义的目标 URL。新增参数为原始值，数组和集合按同名参数展开。
     * 订阅时发送，取消、超时和 HTTP 错误沿响应式链传递。
     */
    public Mono<String> getText(String url, Map<String, ?> queryParams, Duration timeout) {
        return Mono.defer(() -> {
            if (timeout.isZero() || timeout.isNegative()) {
                return Mono.error(new IllegalArgumentException("请求超时必须大于零"));
            }
            var builder = UriComponentsBuilder.fromUri(URI.create(url));
            if (queryParams != null) {
                queryParams.forEach((name, value) -> {
                    if (value instanceof Iterable<?> items) {
                        items.forEach(item -> append(builder, name, item));
                    } else if (value != null && value.getClass().isArray()) {
                        for (int i = 0; i < Array.getLength(value); i++) {
                            append(builder, name, Array.get(value, i));
                        }
                    } else {
                        append(builder, name, value);
                    }
                });
            }
            return client.get().uri(builder.build(true).toUri()).retrieve()
                    .bodyToMono(String.class).timeout(timeout);
        });
    }

    private static void append(UriComponentsBuilder builder, String key, Object value) {
        if (value != null) {
            builder.queryParam(UriUtils.encode(key, StandardCharsets.UTF_8),
                    UriUtils.encode(value.toString(), StandardCharsets.UTF_8));
        }
    }

    /** 发起不带额外参数的异步 GET 请求。 */
    public Mono<String> getText(String url, Duration timeout) {
        return getText(url, Map.of(), timeout);
    }
}

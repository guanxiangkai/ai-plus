package io.github.guanxiangkai.web.plus.web.client;

import org.springframework.web.reactive.function.client.WebClient;

/**
 * 为外部请求客户端配置过滤链、连接器和默认请求头。Spring 按排序值依次调用，
 * 仅修改该客户端独立的构建器，不影响应用的其他 WebClient。
 */
@FunctionalInterface
public interface ExternalHttpClientCustomizer {
    /** 根据消费应用的传输约定定制外部请求。 */
    void customize(WebClient.Builder builder);
}

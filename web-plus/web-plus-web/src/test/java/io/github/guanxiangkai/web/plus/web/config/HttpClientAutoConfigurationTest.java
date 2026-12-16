package io.github.guanxiangkai.web.plus.web.config;

import io.github.guanxiangkai.web.plus.web.client.ExternalHttpClient;
import io.github.guanxiangkai.web.plus.web.client.ExternalHttpClientCustomizer;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.reactive.function.client.WebClient;

import static org.assertj.core.api.Assertions.assertThat;

class HttpClientAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(HttpClientAutoConfiguration.class));

    @Test
    void customTransportPolicyOnlyAppliesToExternalClient() {
        var shared = WebClient.builder().exchangeFunction(request -> Mono.just(
                ClientResponse.create(HttpStatus.OK)
                        .body(request.headers().getFirst("X-Consumer") == null ? "shared" : "external")
                        .build()));
        contextRunner
                .withBean(WebClient.Builder.class, () -> shared)
                .withBean(ExternalHttpClientCustomizer.class, () -> builder ->
                        builder.defaultHeader("X-Consumer", "external"))
                .run(context -> {
                    var timeout = java.time.Duration.ofSeconds(2);
                    assertThat(context.getBean(ExternalHttpClient.class)
                            .getText("https://example.org", timeout).block(timeout)).isEqualTo("external");
                    assertThat(shared.build().get().uri("https://example.org").retrieve()
                            .bodyToMono(String.class).block(timeout)).isEqualTo("shared");
                });
    }

    @Test
    void shouldProvideFallbackWebClientBuilderAndExternalHttpClient() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(WebClient.Builder.class);
            assertThat(context).hasSingleBean(ExternalHttpClient.class);
        });
    }
}

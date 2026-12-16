package io.github.guanxiangkai.web.plus.web.client;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class ExternalHttpClientTest {
    @Test
    void lazyRequestPreservesEscapedPathAndEncodesEachValue() {
        var target = new AtomicReference<String>();
        var http = new ExternalHttpClient(WebClient.builder().exchangeFunction(request -> {
            target.set(request.url().toASCIIString());
            return Mono.just(ClientResponse.create(HttpStatus.OK).body("ok").build());
        }));
        var result = http.getText("https://example.org/a%20b?x=1",
                Map.of("id", new int[]{1, 2}, "q", List.of("a+b", "a &b")), Duration.ofSeconds(2));
        assertThat(target.get()).isNull();
        assertThat(result.block()).isEqualTo("ok");
        assertThat(target.get()).startsWith("https://example.org/a%20b?x=1&")
                .contains("id=1&id=2", "q=a%2Bb&q=a%20%26b");
    }

    @Test
    void cancellationReachesTheTransport() {
        var cancelled = new AtomicBoolean();
        var http = new ExternalHttpClient(WebClient.builder().exchangeFunction(request ->
                Mono.<ClientResponse>never().doOnCancel(() -> cancelled.set(true))));
        var subscription = http.getText("https://example.org", Duration.ofMinutes(1)).subscribe();
        subscription.dispose();
        assertThat(cancelled).isTrue();
    }
}

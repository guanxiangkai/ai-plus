package io.github.guanxiangkai.web.plus.core.delivery;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class DeliveryTest {
    @Test
    void capsExponentialBackoffAndCountsTheInitialDelivery() {
        var policy = new RetryPolicy(5, Duration.ofNanos(3), Duration.ofNanos(10));
        assertEquals(Duration.ofNanos(3), policy.nextDelay(1).orElseThrow());
        assertEquals(Duration.ofNanos(6), policy.nextDelay(2).orElseThrow());
        assertEquals(Duration.ofNanos(10), policy.nextDelay(3).orElseThrow());
        assertEquals(Duration.ofNanos(10), policy.nextDelay(4).orElseThrow());
        assertTrue(policy.nextDelay(5).isEmpty());
        assertTrue(policy.nextDelay(6).isEmpty());
        assertTrue(new RetryPolicy(1, Duration.ZERO, Duration.ZERO).nextDelay(1).isEmpty());
    }

    @Test
    void saturatesWithoutOverflowOrLoopsProportionalToTheAttemptCount() {
        Duration max = Duration.ofSeconds(Long.MAX_VALUE, 999_999_999);
        var policy = new RetryPolicy(Integer.MAX_VALUE, Duration.ofNanos(1), max);
        assertEquals(Optional.of(max), policy.nextDelay(Integer.MAX_VALUE - 1));
        assertEquals(Optional.of(Duration.ZERO),
                new RetryPolicy(Integer.MAX_VALUE, Duration.ZERO, max).nextDelay(Integer.MAX_VALUE - 1));
        assertEquals(Optional.of(max), new RetryPolicy(3, max.minusNanos(1), max).nextDelay(2));
    }

    @Test
    void rejectsInvalidPolicyAndFailureCount() {
        assertThrows(IllegalArgumentException.class, () -> new RetryPolicy(0, Duration.ZERO, Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new RetryPolicy(2, Duration.ofNanos(-1), Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new RetryPolicy(2, Duration.ofSeconds(2), Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new RetryPolicy(2, Duration.ZERO, Duration.ZERO).nextDelay(0));
    }

    private record Channel(String id, List<String> messages) implements DeliveryChannel<String> {
        @Override
        public void deliver(String eventId, String payload) {
            messages.add(eventId + "/" + payload);
        }
    }

    @Test
    void acceptsSubtypeCollectionAndDispatchesOnlyTheExactId() {
        var channel = new Channel("primary", new ArrayList<>());
        var input = new ArrayList<>(List.of(channel));
        var registry = new ChannelRegistry<String>(input);
        input.clear();
        registry.require("primary").deliver("evt", "message");
        assertEquals(List.of("evt/message"), channel.messages());
        assertThrows(IllegalArgumentException.class, () -> registry.require("PRIMARY"));
        assertThrows(IllegalArgumentException.class, () -> registry.require(null));
    }

    @Test
    void rejectsAmbiguousAndBlankRegistrations() {
        Channel channel = new Channel("same", new ArrayList<>());
        assertThrows(IllegalArgumentException.class,
                () -> new ChannelRegistry<>(List.of(channel, channel)));
        for (String id : new String[]{null, "", " ", " bad"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> new ChannelRegistry<>(List.of(new Channel(id, new ArrayList<>()))));
        }
    }
}

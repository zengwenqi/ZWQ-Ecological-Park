package com.agenthub.chat.stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StreamRegistryTest {

    private static final String KEY = "agenthub:stream:running:m1";

    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;

    private StreamRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new StreamRegistry(redisTemplate);
    }

    @Test
    void local_cancel_runs_handle_and_rejects_other_user() {
        AtomicInteger cancels = new AtomicInteger();
        registry.register("m1", "u1", cancels::incrementAndGet);

        assertThat(registry.cancel("m1", "u2")).isFalse();
        assertThat(cancels.get()).isZero();

        assertThat(registry.cancel("m1", "u1")).isTrue();
        assertThat(cancels.get()).isEqualTo(1);
    }

    @Test
    void register_writes_owner_key_and_unregister_removes_local_and_remote() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        registry.register("m1", "u1", () -> { });

        verify(valueOperations).set(eq(KEY), eq("u1"), any(Duration.class));

        registry.unregister("m1");

        verify(redisTemplate).delete(KEY);
        assertThat(registry.cancel("m1", "u1")).isFalse();
    }

    @Test
    void remote_node_broadcasts_cancel_when_owner_matches() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(KEY)).thenReturn("u1");

        boolean cancelled = registry.cancel("m1", "u1");

        assertThat(cancelled).isTrue();
        verify(redisTemplate).convertAndSend(StreamRegistry.CANCEL_CHANNEL, "m1");
    }

    @Test
    void remote_node_rejects_when_owner_mismatch_or_absent() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(KEY)).thenReturn("u2");

        assertThat(registry.cancel("m1", "u1")).isFalse();
        verify(redisTemplate, never()).convertAndSend(anyString(), anyString());

        when(valueOperations.get(KEY)).thenReturn(null);
        assertThat(registry.cancel("m1", "u1")).isFalse();
    }

    @Test
    void cancel_event_only_cancels_local_task() {
        AtomicInteger cancels = new AtomicInteger();
        registry.register("m1", "u1", cancels::incrementAndGet);

        registry.onCancelEvent("m1");
        assertThat(cancels.get()).isEqualTo(1);

        registry.onCancelEvent("unknown");
        assertThat(cancels.get()).isEqualTo(1);
    }

    @Test
    void redis_failure_keeps_local_cancel_available() {
        when(redisTemplate.opsForValue()).thenThrow(new IllegalStateException("redis down"));
        AtomicInteger cancels = new AtomicInteger();

        assertThatCode(() -> registry.register("m1", "u1", cancels::incrementAndGet))
                .doesNotThrowAnyException();
        assertThat(registry.cancel("m1", "u1")).isTrue();
        assertThat(cancels.get()).isEqualTo(1);
    }
}

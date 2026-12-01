package com.agenthub.common.lock;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DistributedLockTest {

    private static final Duration TTL = Duration.ofMinutes(5);

    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;

    private DistributedLock lock;

    @BeforeEach
    void setUp() {
        lock = new DistributedLock(redisTemplate);
    }

    @Test
    void free_lock_is_acquired_and_task_runs() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        AtomicInteger runs = new AtomicInteger();

        boolean executed = lock.tryRun("job:usage:recent", TTL, runs::incrementAndGet);

        assertThat(executed).isTrue();
        assertThat(runs.get()).isEqualTo(1);
    }

    @Test
    void other_node_leadership_skips_task() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("job:usage:recent")).thenReturn("other-node");
        AtomicInteger runs = new AtomicInteger();

        boolean executed = lock.tryRun("job:usage:recent", TTL, runs::incrementAndGet);

        assertThat(executed).isFalse();
        assertThat(runs.get()).isZero();
    }

    @Test
    void same_node_renews_lease_and_keeps_running() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        AtomicInteger runs = new AtomicInteger();

        lock.tryRun("job:usage:recent", TTL, runs::incrementAndGet);

        ArgumentCaptor<String> token = ArgumentCaptor.forClass(String.class);
        verify(valueOperations).setIfAbsent(eq("job:usage:recent"), token.capture(), any(Duration.class));
        when(valueOperations.get("job:usage:recent")).thenReturn(token.getValue());

        assertThat(lock.tryRun("job:usage:recent", TTL, runs::incrementAndGet)).isTrue();
        assertThat(runs.get()).isEqualTo(2);
        verify(redisTemplate).expire("job:usage:recent", TTL);
    }

    @Test
    void redis_failure_degrades_to_local_execution() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("job:usage:recent")).thenThrow(new IllegalStateException("redis down"));
        AtomicInteger runs = new AtomicInteger();

        boolean executed = lock.tryRun("job:usage:recent", TTL, runs::incrementAndGet);

        assertThat(executed).isTrue();
        assertThat(runs.get()).isEqualTo(1);
    }
}

package com.agenthub.common.lock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;

/**
 * 基于 Redis 的定时任务租约锁（docs/04 §3.11）。
 *
 * <p>首次执行时用 {@code SET NX PX} 抢占领导权，之后每次执行只续约、不释放，
 * 保证多实例部署时同一任务始终只由一个节点执行；持有者宕机后由 TTL 自动释放，
 * 其他节点在下一个调度周期接管。固定的 key 配合“只续约不释放”可以避免
 * {@code fixedDelay} 任务相位漂移时两个节点各执行一次。</p>
 *
 * <p>Redis 不可用时降级为本地执行，保持原来的单机行为而不是让任务停摆。</p>
 */
@Component
public class DistributedLock {

    private static final Logger log = LoggerFactory.getLogger(DistributedLock.class);

    /** 本节点标识，写入锁值用于判断领导权归属 */
    private final String nodeId = UUID.randomUUID().toString();
    private final StringRedisTemplate redisTemplate;

    public DistributedLock(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    /**
     * 抢占或续约 {@code key} 的领导权并在持锁期间执行任务。
     *
     * <p>{@code ttl} 需要大于任务的调度间隔，否则领导权会在两次执行之间过期。</p>
     *
     * @return true 表示本次执行了任务（含 Redis 降级执行），false 表示其他节点持有领导权已跳过
     */
    public boolean tryRun(String key, Duration ttl, Runnable task) {
        try {
            String owner = redisTemplate.opsForValue().get(key);
            if (owner == null) {
                if (!Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(key, nodeId, ttl))) {
                    log.debug("分布式锁已被占用，跳过本次执行 key={}", key);
                    return false;
                }
                log.debug("获得分布式锁 leadership key={} ttl={}", key, ttl);
            } else if (!nodeId.equals(owner)) {
                log.debug("其他节点持有分布式锁，跳过本次执行 key={} owner={}", key, owner);
                return false;
            } else {
                redisTemplate.expire(key, ttl);
                log.debug("续约分布式锁 key={} ttl={}", key, ttl);
            }
        } catch (RuntimeException ex) {
            log.warn("分布式锁不可用，按降级策略本地执行 key={} error={}", key, ex.getMessage());
            task.run();
            return true;
        }
        task.run();
        return true;
    }
}

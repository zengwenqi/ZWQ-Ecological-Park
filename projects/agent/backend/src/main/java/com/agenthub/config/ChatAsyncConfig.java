package com.agenthub.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * SSE 流线程池与心跳调度器。
 *
 * <p>流线程必须与容器请求线程隔离：生成可能持续数十秒，占用请求线程会耗尽 Tomcat 工作线程。
 * 线程均为守护线程，容器关闭时不会阻塞 JVM 退出。</p>
 */
@Configuration
public class ChatAsyncConfig {

    private static final int STREAM_THREADS = 8;

    @Bean(destroyMethod = "shutdown")
    public ExecutorService chatStreamExecutor() {
        AtomicInteger counter = new AtomicInteger();
        return Executors.newFixedThreadPool(STREAM_THREADS, runnable -> {
            Thread thread = new Thread(runnable, "chat-stream-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }

    @Bean(destroyMethod = "shutdown")
    public ScheduledExecutorService chatHeartbeatScheduler() {
        return Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "chat-heartbeat");
            thread.setDaemon(true);
            return thread;
        });
    }
}

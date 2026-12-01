package com.agenthub.eval.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 评测执行线程池。
 *
 * <p>与 SSE 流线程池隔离：评测为后台批处理，不能被对话请求挤占；
 * 线程为守护线程，容器关闭时随 JVM 退出。</p>
 */
@Configuration
public class EvalAsyncConfig {

    private static final int EVAL_THREADS = 4;

    @Bean(destroyMethod = "shutdown")
    public ExecutorService evalExecutor() {
        AtomicInteger counter = new AtomicInteger();
        return Executors.newFixedThreadPool(EVAL_THREADS, runnable -> {
            Thread thread = new Thread(runnable, "eval-worker-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }
}

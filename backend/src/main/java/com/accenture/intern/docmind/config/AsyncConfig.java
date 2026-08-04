package com.accenture.intern.docmind.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.aop.interceptor.AsyncUncaughtExceptionHandler;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.AsyncConfigurer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.concurrent.Executor;

/**
 * Global async configuration.
 *
 * Two responsibilities:
 *  1. Provide a named thread pool for @Async tasks with sensible sizing.
 *  2. Install an AsyncUncaughtExceptionHandler so that any exception thrown
 *     inside an @Async void method is logged with full stack trace instead of
 *     being silently swallowed by the executor.
 *
 * Without this, a NullPointerException inside KnowledgeIndexService.indexDocument()
 * would kill the background thread with zero log output, leaving the knowledge
 * tables permanently empty and no indication of why.
 */
@Slf4j
@Configuration
public class AsyncConfig implements AsyncConfigurer {

    @Override
    public Executor getAsyncExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("async-knowledge-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        executor.initialize();
        return executor;
    }

    @Override
    public AsyncUncaughtExceptionHandler getAsyncUncaughtExceptionHandler() {
        return new LoggingAsyncExceptionHandler();
    }

    /**
     * Logs every uncaught exception from an @Async void method.
     * Without this, exceptions are silently discarded by the executor.
     */
    private static class LoggingAsyncExceptionHandler implements AsyncUncaughtExceptionHandler {
        @Override
        public void handleUncaughtException(Throwable ex, Method method, Object... params) {
            log.error(
                "[ASYNC ERROR] Uncaught exception in @Async method [{}.{}] with params {}",
                method.getDeclaringClass().getSimpleName(),
                method.getName(),
                Arrays.toString(params),
                ex
            );
        }
    }
}

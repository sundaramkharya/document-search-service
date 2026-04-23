package com.docsearch.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

@Slf4j
@Configuration
public class AsyncConfig {

    @Bean(name = "esIndexingExecutor")
    public Executor esIndexingExecutor() {
        var executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(10);
        executor.setQueueCapacity(500);
        executor.setThreadNamePrefix("es-indexing-");
        executor.setRejectedExecutionHandler((r, e) ->
                log.warn("Rejected Elasticsearch indexing task because executor is saturated"));
        executor.initialize();
        return executor;
    }
}

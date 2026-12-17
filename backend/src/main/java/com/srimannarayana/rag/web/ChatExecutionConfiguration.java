package com.srimannarayana.rag.web;

import com.srimannarayana.rag.config.RagLimitsProperties;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class ChatExecutionConfiguration {

    @Bean
    ChatCapacityLimiter chatCapacityLimiter(RagLimitsProperties limits) {
        return new ChatCapacityLimiter(limits);
    }

    @Bean(destroyMethod = "close")
    ExecutorService chatStreamExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }
}

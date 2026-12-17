package com.srimannarayana.rag.web;

import com.srimannarayana.rag.config.RagLimitsProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
public class MultipartRequestSizeLimitFilterConfiguration {

    @Bean
    MultipartRequestSizeLimitFilter multipartRequestSizeLimitFilter(
            RagLimitsProperties limits,
            ObjectMapper objectMapper
    ) {
        return new MultipartRequestSizeLimitFilter(limits, objectMapper);
    }

    @Bean
    FilterRegistrationBean<MultipartRequestSizeLimitFilter>
            multipartRequestSizeLimitFilterRegistration(
                    MultipartRequestSizeLimitFilter filter
            ) {
        FilterRegistrationBean<MultipartRequestSizeLimitFilter> registration =
                new FilterRegistrationBean<>(filter);
        registration.addUrlPatterns("/api/v1/documents/upload");
        // Run immediately after Spring Security's default -100 filter order,
        // but before DispatcherServlet multipart resolution.
        registration.setOrder(-99);
        return registration;
    }
}

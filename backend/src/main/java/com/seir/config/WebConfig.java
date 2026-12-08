package com.seir.config;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@EnableAsync
@EnableConfigurationProperties(SeirProperties.class)
@RequiredArgsConstructor
public class WebConfig implements WebMvcConfigurer {

    private final SeirProperties seirProperties;

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        List<String> origins = seirProperties.getCors().getAllowedOrigins();
        registry.addMapping("/api/**")
                .allowedOrigins(origins.toArray(String[]::new))
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .exposedHeaders("X-Total-Count")
                .maxAge(3600);
    }

    @Bean(name = "seirAnalysisExecutor")
    public ThreadPoolTaskExecutor seirAnalysisExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(25);
        executor.setThreadNamePrefix("seir-analysis-");
        executor.initialize();
        return executor;
    }
}

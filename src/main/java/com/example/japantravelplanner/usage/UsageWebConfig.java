package com.example.japantravelplanner.usage;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@RequiredArgsConstructor
public class UsageWebConfig implements WebMvcConfigurer {

    private final UsageInterceptor usageInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(usageInterceptor).addPathPatterns("/api/**");
    }
}

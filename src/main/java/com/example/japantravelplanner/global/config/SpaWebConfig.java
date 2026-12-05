package com.example.japantravelplanner.global.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

import java.io.IOException;
import java.time.Duration;

/**
 * 프론트 화면 내기 (11-30 배포). 프론트 빌드 결과(dist 의 내용)를 src/main/resources/static/ 에 넣으면 서버와 같은 주소로 나간다.
 * 파일이 있으면 그 파일, 없으면 index.html (화면 주소 /trips/3 에서 새로고침해도 404 가 아니라 화면이 뜨게).
 * /api 로 시작하는 주소는 넘기지 않는다 (없는 API 는 지금처럼 404). static 에 index.html 이 없으면(개발) 아무것도 넘기지 않는다
 */
@Configuration
public class SpaWebConfig implements WebMvcConfigurer {

    static final String INDEX = "static/index.html";

    /**
     * 캐시 (12-05 배포 점검). 새 배포를 바로 받도록 index.html·화면 주소는 매번 확인(no-cache, 바뀌지 않았으면 304),
     * 빌드가 파일 이름에 해시를 붙이는 assets 바로 아래 JS·CSS 만 1년(immutable), 해시 없는 그림은 1시간.
     * 캐시 머리글은 파일을 찾았을 때만 붙는다 (없는 파일의 404 는 캐시하지 않음)
     */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/assets/*.js", "/assets/*.css")
                .addResourceLocations("classpath:/static/assets/")
                .setCacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable());
        registry.addResourceHandler("/assets/**")
                .addResourceLocations("classpath:/static/assets/")
                .setCacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePublic());
        registry.addResourceHandler("/**")
                .addResourceLocations("classpath:/static/")
                .setCacheControl(CacheControl.noCache())
                .resourceChain(true)
                .addResolver(new SpaResolver());
    }

    /** 있는 파일이면 그 파일, 아니면 index.html (API·점 있는 파일 이름은 제외) */
    static class SpaResolver extends PathResourceResolver {
        @Override
        protected Resource getResource(String resourcePath, Resource location) throws IOException {
            Resource requested = location.createRelative(resourcePath);
            if (requested.exists() && requested.isReadable()) return requested;
            return fallback(resourcePath);
        }

        static Resource fallback(String resourcePath) {
            if (resourcePath.startsWith("api/") || resourcePath.equals("api")) return null;
            String last = resourcePath.substring(resourcePath.lastIndexOf('/') + 1);
            if (last.contains(".")) return null;   // 없는 파일(assets/x.js 등)은 404 그대로
            Resource index = new ClassPathResource(INDEX);
            return index.exists() ? index : null;
        }
    }
}

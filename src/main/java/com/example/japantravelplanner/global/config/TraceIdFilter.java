package com.example.japantravelplanner.global.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.regex.Pattern;

/**
 * 요청마다 번호(traceId)를 붙인다 (11-29). 로그 줄마다 [traceId 사용자id] 가 찍히고(logback-spring.xml),
 * 응답 헤더 X-Trace-Id 와 오류 응답 본문 traceId 로도 준다 → 화면에서 오류를 받으면 그 번호로 서버 로그를 찾는다.
 * 프론트가 X-Trace-Id 를 보내면(형식이 맞을 때) 그 번호를 그대로 쓴다. 보안 필터보다 먼저 돈다
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Trace-Id";
    public static final String KEY = "traceId";
    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9-]{6,36}");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] CHARS = "abcdefghijkmnopqrstuvwxyz23456789".toCharArray();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String incoming = request.getHeader(HEADER);
        String traceId = incoming != null && VALID.matcher(incoming).matches() ? incoming : newId();
        MDC.put(KEY, traceId);
        response.setHeader(HEADER, traceId);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(KEY);
            MDC.remove("userId");
        }
    }

    /** 8글자 (헷갈리는 l·0·1 뺌) */
    static String newId() {
        char[] id = new char[8];
        for (int i = 0; i < id.length; i++) id[i] = CHARS[RANDOM.nextInt(CHARS.length)];
        return new String(id);
    }

    /** 지금 요청 번호 (없으면 null) */
    public static String current() {
        return MDC.get(KEY);
    }
}

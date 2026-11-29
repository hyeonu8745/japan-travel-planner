package com.example.japantravelplanner.usage;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

import java.util.Map;

/** 요청마다 사용량 문맥(사용자·여행·기능)을 채우고, 끝나면 지운다 */
@Component
public class UsageInterceptor implements HandlerInterceptor {

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String feature = handler instanceof HandlerMethod m
                ? m.getBeanType().getSimpleName() + "." + m.getMethod().getName() : request.getRequestURI();
        Long userId = userId();
        UsageContext.set(new UsageContext(userId, tripId(request), feature));
        if (userId != null) org.slf4j.MDC.put("userId", "u" + userId);   // 로그 줄마다 사용자 (logback-spring.xml)
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        UsageContext.clear();
        org.slf4j.MDC.remove("userId");
    }

    static Long userId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof Long id ? id : null;
    }

    @SuppressWarnings("unchecked")
    static Long tripId(HttpServletRequest request) {
        Object vars = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if (!(vars instanceof Map<?, ?> map)) return null;
        Object v = ((Map<String, String>) map).get("tripId");
        try {
            return v == null ? null : Long.valueOf(v.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}

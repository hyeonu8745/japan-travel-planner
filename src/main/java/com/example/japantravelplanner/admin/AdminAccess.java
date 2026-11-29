package com.example.japantravelplanner.admin;

import com.example.japantravelplanner.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.stereotype.Component;

import java.util.function.Supplier;

/**
 * /api/admin/** 는 관리자만 (11-29). 토큰이 아니라 요청마다 DB 의 권한을 본다: 권한을 빼면 바로 막힌다 (토큰 1시간을 기다리지 않음)
 */
@Component
@RequiredArgsConstructor
public class AdminAccess implements AuthorizationManager<RequestAuthorizationContext> {

    private final UserRepository userRepository;

    @Override
    public AuthorizationResult authorize(Supplier<? extends Authentication> authentication, RequestAuthorizationContext context) {
        return new AuthorizationDecision(isAdmin(authentication.get()));
    }

    boolean isAdmin(Authentication auth) {
        if (auth == null || !(auth.getPrincipal() instanceof Long userId)) return false;
        return userRepository.findById(userId).map(u -> u.isAdmin()).orElse(false);
    }
}

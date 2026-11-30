package com.example.japantravelplanner.global.config;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 요청한 사람의 IP (11-30 배포). Cloudflare 를 거치면 getRemoteAddr() 가 모두 Cloudflare·터널 주소라
 * 로그인 잠금(이메일 + IP)이 사람을 구분하지 못한다 → Cloudflare 가 붙이는 CF-Connecting-IP 를 쓴다.
 * 이 헤더는 누구나 꾸며 보낼 수 있으므로 서버 포트가 밖에 직접 열려 있지 않고 Cloudflare 로만 들어올 때만 켠다
 * (app.security.trust-cf-connecting-ip, .env 의 TRUST_CF_IP=true).
 */
@Component
public class ClientIp {

    static final String HEADER = "CF-Connecting-IP";

    private final boolean trustCloudflare;

    public ClientIp(@Value("${app.security.trust-cf-connecting-ip:false}") boolean trustCloudflare) {
        this.trustCloudflare = trustCloudflare;
    }

    public String of(HttpServletRequest request) {
        if (trustCloudflare) {
            String ip = request.getHeader(HEADER);
            if (ip != null && !ip.isBlank() && ip.length() <= 45) return ip.strip();
        }
        return request.getRemoteAddr();
    }
}

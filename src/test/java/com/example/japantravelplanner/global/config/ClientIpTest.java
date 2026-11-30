package com.example.japantravelplanner.global.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

/** Cloudflare 뒤의 실제 IP (11-30): 믿기로 한 때만 CF-Connecting-IP */
class ClientIpTest {

    @Test
    void 켜면_Cloudflare_헤더_끄면_연결_주소() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("172.68.1.1");
        request.addHeader("CF-Connecting-IP", "203.0.113.7");
        assertThat(new ClientIp(true).of(request)).isEqualTo("203.0.113.7");
        assertThat(new ClientIp(false).of(request)).isEqualTo("172.68.1.1");
        assertThat(new ClientIp(true).of(new MockHttpServletRequest() {{ setRemoteAddr("10.0.0.1"); }})).isEqualTo("10.0.0.1");
    }
}

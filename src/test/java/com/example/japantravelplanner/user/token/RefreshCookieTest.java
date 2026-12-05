package com.example.japantravelplanner.user.token;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 갱신 쿠키 속성 (12-05 보안 점검): 배포(HTTPS, COOKIE_SECURE=true)와 로컬(http) */
class RefreshCookieTest {

    private static RefreshCookie cookie(boolean secure) {
        RefreshTokenProperties props = new RefreshTokenProperties();
        props.setCookieSecure(secure);
        return new RefreshCookie(props);
    }

    @Test
    void 배포_설정이면_HttpOnly_Secure_SameSite_Lax_Path_api_auth_7일() {
        String c = cookie(true).issue("value").toString();
        assertThat(c).startsWith("refresh_token=value;")
                .contains("HttpOnly", "Secure", "SameSite=Lax", "Path=/api/auth", "Max-Age=604800");
    }

    @Test
    void 지우는_쿠키는_같은_이름_경로_속성에_Max_Age_0() {
        String c = cookie(true).clear().toString();
        assertThat(c).startsWith("refresh_token=;").contains("Max-Age=0", "Path=/api/auth", "HttpOnly", "Secure", "SameSite=Lax");
    }

    @Test
    void 로컬_http_설정이면_Secure_만_빠진다() {
        String c = cookie(false).issue("value").toString();
        assertThat(c).contains("HttpOnly", "SameSite=Lax", "Path=/api/auth").doesNotContain("Secure");
    }
}

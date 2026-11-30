package com.example.japantravelplanner.global.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 프론트 화면 내기 (11-30 배포): static 의 index.html(시험용) 을 로그인 없이, 화면 주소 새로고침도 index.html,
 * API 는 지금처럼 로그인 필요, 없는 파일은 404
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SpaServingTest {

    @LocalServerPort
    int port;

    private HttpResponse<String> get(String path) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void 화면은_로그인_없이_새로고침도_index_API_는_그대로() throws Exception {
        assertThat(get("/").body()).contains("SPA_TEST_INDEX");
        HttpResponse<String> deep = get("/trips/3/itinerary");
        assertThat(deep.statusCode()).isEqualTo(200);
        assertThat(deep.body()).contains("SPA_TEST_INDEX");
        assertThat(get("/assets/없는파일.js").statusCode()).isEqualTo(404);
        HttpResponse<String> api = get("/api/trips");
        assertThat(api.statusCode()).isEqualTo(401);
        assertThat(api.body()).contains("인증이 필요합니다");
    }
}

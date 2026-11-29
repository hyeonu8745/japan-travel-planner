package com.example.japantravelplanner.place;

import com.example.japantravelplanner.global.exception.BadRequestException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;

/**
 * 구글 지도 공유 링크 → 긴 주소 (11-26 사용자 결정). 짧은 링크(maps.app.goo.gl)는 리다이렉트를 따라가되
 * 허용한 곳(짧은 링크·구글 지도)으로만, 최대 5번, 한 번에 3초. 따라간 페이지의 내용은 읽지 않는다 (주소만 본다, 무료).
 */
@Slf4j
@Component
public class MapsLinkResolver {

    static final int MAX_REDIRECTS = 5;
    static final Duration TIMEOUT = Duration.ofSeconds(3);

    /** 주소 하나를 물어보고 Location 을 받는 부분 (테스트에서 바꾼다) */
    interface Fetch {
        Optional<String> location(URI uri) throws IOException, InterruptedException;
    }

    private final Fetch fetch;

    public MapsLinkResolver() {
        HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(TIMEOUT).build();
        this.fetch = uri -> {
            HttpRequest request = HttpRequest.newBuilder(uri).timeout(TIMEOUT).method("HEAD", HttpRequest.BodyPublishers.noBody())
                    .header("User-Agent", "Mozilla/5.0 (TabiMate link check)").build();
            HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
            return response.statusCode() / 100 == 3 ? response.headers().firstValue("Location") : Optional.empty();
        };
    }

    MapsLinkResolver(Fetch fetch) {
        this.fetch = fetch;
    }

    /** 사용자가 붙인 글 → 장소 정보. 구글 지도 주소가 아니거나 장소를 못 찾으면 400 */
    public MapsLink resolve(String text) {
        URI uri = firstUrl(text);
        for (int i = 0; i <= MAX_REDIRECTS; i++) {
            if (MapsLink.isMap(uri)) {
                return MapsLink.parse(uri).orElseThrow(() -> new BadRequestException(
                        "구글 지도에서 장소를 연 뒤 '공유 → 링크 복사'로 받은 링크를 붙여 주세요."));
            }
            if (!MapsLink.isShort(uri)) {
                throw new BadRequestException("구글 지도 링크만 넣을 수 있어요.");
            }
            String next;
            try {
                next = fetch.location(uri).orElseThrow(() -> new BadRequestException("링크를 열 수 없어요. 링크를 다시 복사해 주세요."));
            } catch (IOException e) {
                log.warn("[Link] 짧은 링크 따라가기 실패: {}", e.getClass().getSimpleName());
                throw new BadRequestException("링크를 열 수 없어요. 잠시 후 다시 시도해 주세요.");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new BadRequestException("링크를 열 수 없어요. 잠시 후 다시 시도해 주세요.");
            }
            uri = uri.resolve(next);
        }
        throw new BadRequestException("링크를 열 수 없어요. 링크를 다시 복사해 주세요.");
    }

    /** 글에서 첫 https 주소 (공유하면 "장소 이름 https://…" 처럼 같이 붙는다) */
    static URI firstUrl(String text) {
        if (text == null || text.isBlank()) throw new BadRequestException("구글 지도 링크를 붙여 주세요.");
        if (text.length() > 2000) throw new BadRequestException("링크가 너무 길어요.");
        var m = java.util.regex.Pattern.compile("https?://[^\\s<>\"]+").matcher(text);
        if (!m.find()) throw new BadRequestException("구글 지도 링크를 붙여 주세요.");
        try {
            return new URI(encodeNonAscii(m.group()));
        } catch (URISyntaxException e) {
            throw new BadRequestException("링크 모양이 올바르지 않아요.");
        }
    }

    /** 브라우저 주소창에서 복사하면 한자가 그대로 올 수 있어서 %XX 로 바꾼다 */
    static String encodeNonAscii(String url) {
        StringBuilder sb = new StringBuilder();
        for (char c : url.toCharArray()) {
            if (c < 128) {
                sb.append(c);
            } else {
                for (byte b : String.valueOf(c).getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
                    sb.append('%').append(String.format("%02X", b & 0xff));
                }
            }
        }
        return sb.toString();
    }
}

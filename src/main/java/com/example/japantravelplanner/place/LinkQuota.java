package com.example.japantravelplanner.place;

import com.example.japantravelplanner.global.exception.TooManyRequestsException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 구글 지도 링크로 장소 찾기 하루 상한 (사용자마다, Google 을 부를 때만 센다). 악용 막기용이라 넉넉하게,
 * 숫자는 설정값 app.places.link-daily-limit (11-26 사용자 결정: 비용 정책을 정한 뒤 다시). 서버를 다시 켜면 처음부터 센다
 */
@Component
public class LinkQuota {

    private final int limit;
    private final Clock clock;
    private final Map<String, AtomicInteger> counts = new ConcurrentHashMap<>();

    public LinkQuota(@Value("${app.places.link-daily-limit:30}") int limit, Clock clock) {
        this.limit = limit;
        this.clock = clock;
    }

    /** 한 번 쓰기 (넘으면 429) */
    public void use(Long userId) {
        String today = LocalDate.now(clock).toString();
        counts.keySet().removeIf(k -> !k.startsWith(today));   // 지난 날 기록 정리
        int used = counts.computeIfAbsent(today + ":" + userId, k -> new AtomicInteger()).incrementAndGet();
        if (used > limit) {
            throw new TooManyRequestsException("오늘 링크로 장소를 찾을 수 있는 횟수(" + limit + "번)를 다 썼어요. 내일 다시 시도해 주세요.");
        }
    }
}

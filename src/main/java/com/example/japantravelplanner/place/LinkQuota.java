package com.example.japantravelplanner.place;

import com.example.japantravelplanner.global.exception.TooManyRequestsException;
import com.example.japantravelplanner.usage.DayBoundary;
import com.example.japantravelplanner.usage.UsageKind;
import com.example.japantravelplanner.usage.UsageRecorder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 구글 지도 링크로 장소 찾기 하루 상한 (사용자마다, Google 을 부를 때만 센다). 악용 막기용이라 넉넉하게,
 * 숫자는 설정값 app.places.link-daily-limit. 하루 = 한국 시간 자정부터 (11-29 사용자 결정).
 * 사용량 기록(usage_events)으로 세서 서버를 다시 켜도 이어서 센다. 기록이 없으면(테스트) 메모리로 센다
 */
@Component
public class LinkQuota {

    private final int defaultLimit;
    private com.example.japantravelplanner.usage.PolicySettings policySettings;

    @Autowired(required = false)
    public void setPolicySettings(com.example.japantravelplanner.usage.PolicySettings policySettings) {
        this.policySettings = policySettings;
    }

    private int limit() {
        return policySettings != null ? policySettings.limit(com.example.japantravelplanner.usage.LimitKey.LINK_USER_DAILY) : defaultLimit;
    }
    private final Clock clock;
    private final Map<String, AtomicInteger> counts = new ConcurrentHashMap<>();
    private UsageRecorder recorder;

    public LinkQuota(@Value("${app.places.link-daily-limit:30}") int limit, Clock clock) {
        this.defaultLimit = limit;
        this.clock = clock;
    }

    private com.example.japantravelplanner.usage.LimitExemption exemption;

    @Autowired(required = false)
    public void setExemption(com.example.japantravelplanner.usage.LimitExemption exemption) {
        this.exemption = exemption;
    }

    @Autowired(required = false)
    public void setRecorder(UsageRecorder recorder) {
        this.recorder = recorder;
    }

    /** 한 번 쓰기 (넘으면 429) */
    public void use(Long userId) {
        if (exemption != null && exemption.isExempt(userId)) {   // 관리자는 상한 없음, 기록만
            if (recorder != null) recorder.markFor(userId, UsageKind.LINK_LOOKUP);
            return;
        }
        int used;
        int limit = limit();
        if (recorder != null) {
            if (recorder.countToday(userId, List.of(UsageKind.LINK_LOOKUP)) >= limit) throw tooMany(limit);
            recorder.markFor(userId, UsageKind.LINK_LOOKUP);
            return;
        }
        String today = DayBoundary.today(clock, DayBoundary.DEFAULT_ZONE).toString();
        counts.keySet().removeIf(k -> !k.startsWith(today));   // 지난 날 기록 정리
        used = counts.computeIfAbsent(today + ":" + userId, k -> new AtomicInteger()).incrementAndGet();
        if (used > limit) throw tooMany(limit);
    }

    private static TooManyRequestsException tooMany(int limit) {
        return new TooManyRequestsException("LINK_USER_DAILY", "오늘 링크로 장소를 찾을 수 있는 횟수(" + limit + "번)를 다 썼어요. 내일 다시 시도해 주세요.");
    }
}

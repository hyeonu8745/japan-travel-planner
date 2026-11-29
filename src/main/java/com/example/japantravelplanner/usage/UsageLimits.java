package com.example.japantravelplanner.usage;

import com.example.japantravelplanner.global.exception.TooManyRequestsException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/** 사용량 기록으로 세는 하루 상한 (서버를 다시 켜도 이어서 센다) */
@Component
@RequiredArgsConstructor
public class UsageLimits {

    private final UsageRecorder recorder;
    private final UsagePolicy policy;
    private PolicySettings settings;
    private LimitExemption exemption;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setExemption(LimitExemption exemption) {
        this.exemption = exemption;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setSettings(PolicySettings settings) {
        this.settings = settings;
    }

    /** Google 장소 상세 (관광지·식당) 를 부르기 전에 */
    public void checkGoogleDetails() {
        check(LimitKey.GOOGLE_DETAILS_USER_DAILY, UsageKind.GOOGLE_DETAILS,
                settings != null ? settings.limit(LimitKey.GOOGLE_DETAILS_USER_DAILY) : policy.getGoogleDetailsDailyLimit(),
                "오늘 장소 상세(리뷰)를 볼 수 있는 횟수를 다 썼어요. 내일 다시 시도해 주세요.");
    }

    /** Google 사진 주소를 받기 전에 */
    public void checkGooglePhoto() {
        check(LimitKey.GOOGLE_PHOTO_USER_DAILY, UsageKind.GOOGLE_PHOTO,
                settings != null ? settings.limit(LimitKey.GOOGLE_PHOTO_USER_DAILY) : policy.getGooglePhotoDailyLimit(),
                "오늘 사진을 볼 수 있는 횟수를 다 썼어요. 내일 다시 시도해 주세요.");
    }

    private void check(LimitKey key, UsageKind kind, int limit, String message) {
        Long userId = UsageContext.current().userId();
        if (limit <= 0 || userId == null) return;
        if (exemption != null && exemption.isExempt(userId)) return;   // 관리자는 상한 없음
        if (recorder.countToday(userId, List.of(kind)) >= limit) {
            throw new TooManyRequestsException(key.name(), message);
        }
    }
}

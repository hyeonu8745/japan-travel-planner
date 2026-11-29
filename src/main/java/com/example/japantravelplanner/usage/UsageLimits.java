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

    /** Google 장소 상세 (관광지·식당) 를 부르기 전에 */
    public void checkGoogleDetails() {
        check(UsageKind.GOOGLE_DETAILS, policy.getGoogleDetailsDailyLimit(),
                "오늘 장소 상세(리뷰)를 볼 수 있는 횟수를 다 썼어요. 내일 다시 시도해 주세요.");
    }

    /** Google 사진 주소를 받기 전에 */
    public void checkGooglePhoto() {
        check(UsageKind.GOOGLE_PHOTO, policy.getGooglePhotoDailyLimit(),
                "오늘 사진을 볼 수 있는 횟수를 다 썼어요. 내일 다시 시도해 주세요.");
    }

    private void check(UsageKind kind, int limit, String message) {
        Long userId = UsageContext.current().userId();
        if (limit <= 0 || userId == null) return;
        if (recorder.countToday(userId, List.of(kind)) >= limit) {
            throw new TooManyRequestsException(message);
        }
    }
}

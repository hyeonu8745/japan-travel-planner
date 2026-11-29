package com.example.japantravelplanner.usage;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * "하루 몇 번" 상한의 하루 시작 (11-29 사용자 결정: 하루 상한은 모두 한국 시간 자정, 짧은 남용 막기(채팅 시간당·로그인)는 지난 N시간).
 * 저장된 시각이 어느 시간대로 적혀 있는지에 따라 같은 순간을 그 시간대 시각으로 바꿔 준다.
 */
public final class DayBoundary {

    public static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Seoul");

    private DayBoundary() {
    }

    /**
     * @param dayZone     하루를 세는 시간대 (한국)
     * @param storageZone 비교할 시각이 적힌 시간대 (usage_events 는 Clock(UTC), 엔티티 created_at 은 서버 기본 시간대)
     */
    public static LocalDateTime startOfToday(Clock clock, ZoneId dayZone, ZoneId storageZone) {
        return LocalDate.now(clock.withZone(dayZone)).atStartOfDay(dayZone)
                .withZoneSameInstant(storageZone).toLocalDateTime();
    }

    /** 오늘(dayZone) 날짜 */
    public static LocalDate today(Clock clock, ZoneId dayZone) {
        return LocalDate.now(clock.withZone(dayZone));
    }

    /** 엔티티 created_at(LocalDateTime.now(), 서버 기본 시간대)과 비교할 오늘 시작 */
    public static LocalDateTime startOfTodayForEntities(UsagePolicy policy) {
        ZoneId zone = policy == null ? DEFAULT_ZONE : ZoneId.of(policy.getZone());
        return startOfToday(Clock.systemDefaultZone(), zone, ZoneId.systemDefault());
    }
}

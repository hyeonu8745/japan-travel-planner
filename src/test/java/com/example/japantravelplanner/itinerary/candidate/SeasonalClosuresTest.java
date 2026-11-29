package com.example.japantravelplanner.itinerary.candidate;

import com.example.japantravelplanner.attraction.entity.Attraction;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/** 날짜로 문을 닫는 관광지 (11-22) */
class SeasonalClosuresTest {

    private static Attraction named(String name, String openingHours) {
        return Attraction.builder().id(1L).name(name).openingHours(openingHours).build();
    }

    @Test
    void 와카쿠사야마는_3월_셋째_토요일부터_12월_둘째_일요일까지만_오른다() {
        Attraction wakakusa = named("若草山", null);
        // 2026: 3월 21일(셋째 토) ~ 12월 13일(둘째 일)
        assertThat(SeasonalClosures.closedOn(wakakusa, LocalDate.of(2026, 12, 10))).isFalse();
        assertThat(SeasonalClosures.closedOn(wakakusa, LocalDate.of(2026, 12, 13))).isFalse();
        assertThat(SeasonalClosures.closedOn(wakakusa, LocalDate.of(2026, 12, 14))).isTrue();
        assertThat(SeasonalClosures.closedOn(wakakusa, LocalDate.of(2027, 1, 20))).isTrue();
        assertThat(SeasonalClosures.closedOn(wakakusa, LocalDate.of(2026, 3, 20))).isTrue();
        assertThat(SeasonalClosures.closedOn(wakakusa, LocalDate.of(2026, 3, 21))).isFalse();
    }

    @Test
    void 영업시간의_연말연시_같은_날짜_휴무를_읽는다() {
        String museum = "Mo off; Tu-Su 09:30-17:00; Dec 28-Jan 01 off";
        assertThat(SeasonalClosures.closedByOpeningHours(museum, LocalDate.of(2026, 12, 30))).isTrue();
        assertThat(SeasonalClosures.closedByOpeningHours(museum, LocalDate.of(2027, 1, 1))).isTrue();
        assertThat(SeasonalClosures.closedByOpeningHours(museum, LocalDate.of(2027, 1, 2))).isFalse();
        // 요일 휴무는 보지 않는다
        assertThat(SeasonalClosures.closedByOpeningHours(museum, LocalDate.of(2026, 12, 7))).isFalse();

        assertThat(SeasonalClosures.closedByOpeningHours("Mo-Su 06:00-18:00; Dec 29-31 off", LocalDate.of(2026, 12, 31))).isTrue();
        assertThat(SeasonalClosures.closedByOpeningHours("Mo-Su 08:45-17:00; Jan 01-03 off", LocalDate.of(2027, 1, 2))).isTrue();
        assertThat(SeasonalClosures.closedByOpeningHours("Tu-Su 10:00-17:00; Aug 10-20, Dec 24-Jan 07 off", LocalDate.of(2026, 8, 15))).isTrue();
        assertThat(SeasonalClosures.closedByOpeningHours("Tu-Su 10:00-17:00; Aug 10-20, Dec 24-Jan 07 off", LocalDate.of(2027, 1, 5))).isTrue();
        assertThat(SeasonalClosures.closedByOpeningHours("Mo-Su 08:15-20:30; Dec29-Jan 03 off", LocalDate.of(2026, 12, 30))).isTrue();
    }

    @Test
    void 너무_긴_날짜_휴무는_잘못_적힌_것으로_보고_무시한다() {
        // 石川県政記念しいのき迎賓館: "Dec 29-Jun 03 off" (반년 휴무로 읽히지만 실제로는 연말연시)
        assertThat(SeasonalClosures.closedByOpeningHours("Mo-Su 09:00-22:00; Dec 29-Jun 03 off", LocalDate.of(2027, 4, 1))).isFalse();
        assertThat(SeasonalClosures.closedByOpeningHours(null, LocalDate.of(2027, 4, 1))).isFalse();
        assertThat(SeasonalClosures.closedOn(named("清水寺", "Mo-Su 06:00-18:00"), LocalDate.of(2026, 12, 10))).isFalse();
    }

    // ── 요일 휴관 (11-29, 7·8단계 B) ──

    private static Attraction official(String closedDays, String openingHours) {
        return Attraction.builder().id(2L).name("박물관").openingHours(openingHours)
                .officialInfo(com.example.japantravelplanner.attraction.entity.OfficialInfo.builder().closedDays(closedDays).build())
                .build();
    }

    @Test
    void OSM_영업시간의_요일_휴무를_읽는다() {
        assertThat(SeasonalClosures.closedDaysOsm("Mo off; Tu-Su 09:30-17:00; Dec 29-Jan01"))
                .containsExactly(java.time.DayOfWeek.MONDAY);
        assertThat(SeasonalClosures.closedDaysOsm("Mo-We off; Th-Su,PH 11:00-17:30"))
                .containsExactly(java.time.DayOfWeek.MONDAY, java.time.DayOfWeek.TUESDAY, java.time.DayOfWeek.WEDNESDAY);
        assertThat(SeasonalClosures.closedDaysOsm("Mo-Fr 09:00-16:00; Sa-Su off; PH off"))
                .containsExactly(java.time.DayOfWeek.SATURDAY, java.time.DayOfWeek.SUNDAY);
        assertThat(SeasonalClosures.closedDaysOsm("Tu-Su 10:00-16:00; Mo,PH off")).containsExactly(java.time.DayOfWeek.MONDAY);
        assertThat(SeasonalClosures.closedDaysOsm("Mo-Su 10:00-19:00; Jan 01 off")).isEmpty();   // 날짜 휴무는 따로
        assertThat(SeasonalClosures.closedDaysOsm(null)).isEmpty();
    }

    @Test
    void 공식_휴관일의_요일만_읽고_몇째_주는_보지_않는다() {
        assertThat(SeasonalClosures.closedDaysOfficial("월요일, 연말연시")).containsExactly(java.time.DayOfWeek.MONDAY);
        assertThat(SeasonalClosures.closedDaysOfficial("화요일, 수요일"))
                .containsExactly(java.time.DayOfWeek.TUESDAY, java.time.DayOfWeek.WEDNESDAY);
        assertThat(SeasonalClosures.closedDaysOfficial("월요일, 금요일 (히가시교엔 기준)"))
                .containsExactly(java.time.DayOfWeek.MONDAY, java.time.DayOfWeek.FRIDAY);
        assertThat(SeasonalClosures.closedDaysOfficial("월요일, 3번째 금요일")).containsExactly(java.time.DayOfWeek.MONDAY);
        assertThat(SeasonalClosures.closedDaysOfficial("둘째 화요일")).isEmpty();
        assertThat(SeasonalClosures.closedDaysOfficial("무휴")).isEmpty();
        assertThat(SeasonalClosures.closedDaysOfficial("겨울 폐산 (12월 둘째 일요일 다음 날 ~ 3월 셋째 토요일 전날)")).isEmpty();
    }

    @Test
    void 공식_정보가_있으면_그것으로_없으면_OSM으로_판단한다() {
        LocalDate monday = LocalDate.of(2026, 12, 7);
        LocalDate tuesday = LocalDate.of(2026, 12, 8);
        // 공식은 화요일 휴관, OSM 은 월요일 → 공식
        assertThat(SeasonalClosures.closedOn(official("화요일", "Mo off; Tu-Su 09:00-17:00"), monday)).isFalse();
        assertThat(SeasonalClosures.closedOn(official("화요일", "Mo off; Tu-Su 09:00-17:00"), tuesday)).isTrue();
        assertThat(SeasonalClosures.closedOn(named("미술관", "Mo off; Tu-Su 09:00-17:00"), monday)).isTrue();
        assertThat(SeasonalClosures.closedOn(official("무휴", "Mo off"), monday)).isFalse();
    }

    @Test
    void 공식_정보의_연말연시는_12월_29일부터_1월_3일까지() {
        Attraction museum = official("월요일, 연말연시", null);
        assertThat(SeasonalClosures.closedOn(museum, LocalDate.of(2026, 12, 29))).isTrue();
        assertThat(SeasonalClosures.closedOn(museum, LocalDate.of(2027, 1, 3))).isTrue();
        assertThat(SeasonalClosures.closedOn(museum, LocalDate.of(2027, 1, 5))).isFalse();   // 화요일
        assertThat(SeasonalClosures.closedOn(museum, LocalDate.of(2026, 12, 28))).isTrue();  // 월요일
    }
}

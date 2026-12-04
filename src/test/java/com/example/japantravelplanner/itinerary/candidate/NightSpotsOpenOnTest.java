package com.example.japantravelplanner.itinerary.candidate;

import com.example.japantravelplanner.attraction.entity.Attraction;
import com.example.japantravelplanner.attraction.entity.NightInfo;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class NightSpotsOpenOnTest {

    private static final LocalDate MON_DEC = LocalDate.of(2026, 12, 7);
    private static final LocalDate SAT_DEC = LocalDate.of(2026, 12, 12);

    private static Attraction spot(String hours, String closed) {
        Attraction a = Attraction.builder().id(1L).name("x").build();
        a.setNightInfo(NightInfo.builder().kind("야간 개장").hours(hours).closed(closed).build());
        return a;
    }

    @Test
    void 시즌별_지정일만_여는_곳은_넣지_않는다() {
        assertThat(NightSpots.openOn(spot("18:00-21:00 (시즌별 지정일 한정 개장)", "야간 개장 기간 외"), MON_DEC)).isFalse();
        assertThat(NightSpots.openOn(spot("10:00-18:00 (이벤트 기간 야간 개장)", "확인 못 함"), MON_DEC)).isFalse();
    }

    @Test
    void 주말만_여는_곳은_토일만() {
        Attraction castle = spot("일몰~21:00 (주말 및 지정일 라이트업)", "없음");
        assertThat(NightSpots.openOn(castle, MON_DEC)).isFalse();
        assertThat(NightSpots.openOn(castle, SAT_DEC)).isTrue();
    }

    @Test
    void 쉬는_요일과_동절기() {
        assertThat(NightSpots.openOn(spot("11:00-22:00", "월요일"), MON_DEC)).isFalse();
        assertThat(NightSpots.openOn(spot("11:00-22:00", "월요일"), SAT_DEC)).isTrue();
        assertThat(NightSpots.openOn(spot("상시 개방", "동절기"), MON_DEC)).isFalse();
        assertThat(NightSpots.openOn(spot("상시 개방", "동절기"), LocalDate.of(2026, 6, 1))).isTrue();
        assertThat(NightSpots.openOn(spot("10:00-22:00 (마지막 입장 21:30)", "없음"), MON_DEC)).isTrue();
        assertThat(NightSpots.openOn(Attraction.builder().id(2L).name("浅草寺").build(), MON_DEC)).isTrue();
    }
}

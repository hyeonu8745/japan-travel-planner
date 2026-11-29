package com.example.japantravelplanner.trip.dto;

import com.example.japantravelplanner.trip.entity.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 취향 요청·응답 (11-29) */
class TasteDtoTest {

    @Test
    void 기본값을_채운_응답을_그대로_보내도_빈_취향과_같다() {
        TasteDto echoed = TasteDto.from(null);
        assertThat(echoed.style()).isEqualTo(TravelStyle.BALANCED);
        assertThat(echoed.cafeBreak()).isTrue();
        assertThat(echoed.toEntity()).isEqualTo(TripTaste.none());
    }

    @Test
    void 고른_값은_저장했다가_그대로_돌려준다() {
        TasteDto request = new TasteDto(Companion.KIDS, TravelStyle.HIDDEN, DayStart.LATE, false,
                List.of(Avoid.STAIRS, Avoid.PRICEY_FEE), List.of(12L, 34L, 12L), false, FoodStyle.FAMOUS,
                false, true, true, " 라멘 ", "");

        TripTaste saved = request.toEntity();
        TasteDto back = TasteDto.from(saved);

        assertThat(saved.getAvoids()).isEqualTo("STAIRS,PRICEY_FEE");
        assertThat(saved.visitedIds()).containsExactly(12L, 34L);
        assertThat(back.companion()).isEqualTo(Companion.KIDS);
        assertThat(back.dayStart()).isEqualTo(DayStart.LATE);
        assertThat(back.nightOut()).isFalse();
        assertThat(back.cafeBreak()).isFalse();
        assertThat(back.foodLikes()).isEqualTo("라멘");
        assertThat(back.foodAvoids()).isNull();
        assertThat(back.smokeFree()).isTrue();
    }
}

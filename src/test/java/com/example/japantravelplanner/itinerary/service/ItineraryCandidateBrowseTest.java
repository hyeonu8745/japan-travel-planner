package com.example.japantravelplanner.itinerary.service;

import com.example.japantravelplanner.attraction.entity.Attraction;
import com.example.japantravelplanner.itinerary.candidate.ScoredAttraction;
import com.example.japantravelplanner.itinerary.zone.TripZone;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 관광지 후보 목록: 가까운 곳 먼저, 그 뒤에 같은 도시의 나머지 (12-02) */
class ItineraryCandidateBrowseTest {

    private static ScoredAttraction scored(long id, TripZone zone, double score) {
        return new ScoredAttraction(Attraction.builder().id(id).name("곳" + id).build(), zone, score);
    }

    private static List<Long> ids(List<ScoredAttraction> list) {
        return list.stream().map(c -> c.attraction().getId()).toList();
    }

    @Test
    void 가까운_곳은_앞에서_정해진_수만큼_나머지는_점수_순으로_전체_수까지_채운다() {
        List<ScoredAttraction> near = new ArrayList<>();
        for (long i = 1; i <= 12; i++) near.add(scored(i, TripZone.SHINJUKU, 5 - i * 0.1));
        List<ScoredAttraction> all = new ArrayList<>(near);
        for (long i = 101; i <= 115; i++) all.add(scored(i, TripZone.ASAKUSA_UENO, 4 - i * 0.001));
        all.sort((x, y) -> Double.compare(y.score(), x.score()));

        List<ScoredAttraction> result = ItineraryAttractionEditService.browse(near, all, 10, 20);

        assertThat(result).hasSize(20);
        assertThat(ids(result).subList(0, 10)).containsExactly(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L);
        // 11번째 가까운 곳(3.9)은 점수 순으로 다시 들어오고, 12번째(3.8)는 먼 곳(3.89…)보다 낮아 밀린다
        assertThat(ids(result)).doesNotHaveDuplicates();
        assertThat(ids(result).subList(10, 20)).containsExactly(11L, 101L, 102L, 103L, 104L, 105L, 106L, 107L, 108L, 109L);
    }

    @Test
    void 가까운_곳이_없으면_도시_점수_순으로만() {
        List<ScoredAttraction> all = List.of(scored(7, TripZone.ASAKUSA_UENO, 4.9), scored(8, TripZone.GINZA_TOKYO, 4.1));

        assertThat(ids(ItineraryAttractionEditService.browse(List.of(), all, 10, 20))).containsExactly(7L, 8L);
    }

    @Test
    void 가까운_곳이_전체_수보다_많아도_가까운_한도까지만_앞에_둔다() {
        List<ScoredAttraction> near = new ArrayList<>();
        for (long i = 1; i <= 30; i++) near.add(scored(i, TripZone.SHINJUKU, 5 - i * 0.01));
        List<ScoredAttraction> all = new ArrayList<>(near);
        all.add(scored(99, TripZone.ASAKUSA_UENO, 1.0));

        List<ScoredAttraction> result = ItineraryAttractionEditService.browse(near, all, 10, 20);

        assertThat(result).hasSize(20);
        assertThat(ids(result)).doesNotContain(99L);   // 점수가 낮은 먼 곳은 자리가 없다
    }
}

package com.example.japantravelplanner.itinerary.candidate;

import com.example.japantravelplanner.attraction.entity.Attraction;
import com.example.japantravelplanner.attraction.entity.AttractionKind;
import com.example.japantravelplanner.itinerary.zone.TripZone;
import com.example.japantravelplanner.itinerary.zone.ZoneAssigner;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** 온천 도시 날 당일 온천 (11-29) */
class OnsenDaysTest {

    private static final GeometryFactory GF = new GeometryFactory(new PrecisionModel(), 4326);

    private static ScoredAttraction scored(long id, String name, AttractionKind kind, boolean mustSee, double score,
                                           TripZone zone, double lat, double lng) {
        Attraction a = Attraction.builder().id(id).name(name).kind(kind).mustSee(mustSee)
                .location(GF.createPoint(new Coordinate(lng, lat))).build();
        return new ScoredAttraction(a, zone, score);
    }

    private static List<String> names(DayZone day, int n) {
        return day.candidates().stream().limit(n).map(c -> c.attraction().getName()).toList();
    }

    @Test
    void 온천_도시_날에는_꼭_가는_곳이_아닌_가장_낮은_곳을_온천으로_바꾼다() {
        TripZone yufuin = TripZone.YUFUIN_TOWN;
        DayZone day = new DayZone(2, LocalDate.of(2026, 12, 8), yufuin, List.of(
                scored(1, "金鱗湖", AttractionKind.PARK, true, 5.5, yufuin, 33.266, 131.369),
                scored(2, "湯の坪街道", AttractionKind.ATTRACTION, false, 5.0, yufuin, 33.265, 131.362),
                scored(3, "작은 신사", AttractionKind.SHRINE, false, 4.6, yufuin, 33.264, 131.360),
                scored(4, "下ん湯", AttractionKind.ONSEN, false, 4.3, yufuin, 33.2673, 131.3691),
                scored(5, "먼 온천", AttractionKind.ONSEN, false, 4.4, yufuin, 33.30, 131.40)));

        DayZone shaped = OnsenDays.shape(day, 3);

        assertThat(names(shaped, 3)).containsExactlyInAnyOrder("金鱗湖", "湯の坪街道", "下ん湯");   // 가까운 온천
        assertThat(shaped.candidates()).extracting(c -> c.attraction().getName()).doesNotContain("먼 온천");   // 하루 하나
        // 시간이 모자라 뺄 때 먼저 빠지지 않게 꼭 가는 곳이 아닌 곳보다 높은 점수
        assertThat(shaped.candidates().stream().filter(OnsenDays::isOnsen).findFirst().orElseThrow().score()).isGreaterThan(5.0);
    }

    @Test
    void 그날_지역에_온천이_없으면_같은_도시_온천을_쓰고_다른_도시_날은_그대로() {
        TripZone yufuin = TripZone.YUFUIN_TOWN;
        DayZone day = new DayZone(2, LocalDate.of(2026, 12, 8), yufuin, List.of(
                scored(1, "金鱗湖", AttractionKind.PARK, true, 5.5, yufuin, 33.266, 131.369),
                scored(2, "狭霧台", AttractionKind.VIEW, false, 5.0, yufuin, 33.27, 131.33)));
        ScoredAttraction elsewhere = scored(9, "山水館", AttractionKind.ONSEN, false, 4.2, yufuin, 33.259, 131.357);

        assertThat(names(OnsenDays.shape(day, 2, List.of(elsewhere), Set.of()), 2)).containsExactlyInAnyOrder("金鱗湖", "山水館");
        assertThat(names(OnsenDays.shape(day, 2, List.of(elsewhere), Set.of(9L)), 2)).containsExactly("金鱗湖", "狭霧台");   // 이미 쓴 온천

        TripZone osaka = new ZoneAssigner().assign(34.6687, 135.5013).orElseThrow();
        DayZone osakaDay = new DayZone(1, LocalDate.of(2026, 12, 7), osaka, List.of(
                scored(1, "道頓堀", AttractionKind.ATTRACTION, true, 5.5, osaka, 34.6687, 135.5013)));
        assertThat(OnsenDays.shape(osakaDay, 3, List.of(elsewhere), Set.of())).isSameAs(osakaDay);
    }

    @Test
    void 당일_온천은_옆_명소와_가까워도_같은_곳으로_합치지_않는다() {
        AttractionScorer scorer = new AttractionScorer(new CandidateProperties(), new ZoneAssigner());
        Attraction lake = Attraction.builder().id(1L).name("金鱗湖").kind(AttractionKind.PARK).popularity(20)
                .location(GF.createPoint(new Coordinate(131.3695, 33.2668))).build();
        Attraction bath = Attraction.builder().id(2L).name("下ん湯").kind(AttractionKind.ONSEN).popularity(0)
                .location(GF.createPoint(new Coordinate(131.3691, 33.2673))).build();   // 약 60m
        assertThat(scorer.score(List.of(lake, bath), List.of()).stream().map(s -> s.attraction().getName()))
                .containsExactlyInAnyOrder("金鱗湖", "下ん湯");
    }
}

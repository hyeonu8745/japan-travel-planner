package com.example.japantravelplanner.itinerary.service;

import com.example.japantravelplanner.attraction.entity.Attraction;
import com.example.japantravelplanner.itinerary.candidate.BrandKey;
import com.example.japantravelplanner.itinerary.candidate.DayZone;
import com.example.japantravelplanner.itinerary.candidate.ScoredAttraction;
import com.example.japantravelplanner.itinerary.zone.TripZone;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 앞 날짜에 들어간 관광지는 뒤 날짜 후보에서 뺀다 (10-11).
 * 하루 두 지역이 되면서 예비 후보가 다른 날 후보와 겹쳐, 여행 8 v12에서 忍者体験カフェ原宿가 3·5·6일차,
 * 小網神社가 2·4일차에 들어갔다.
 */
class ItineraryPlannerDedupeTest {

    private static ScoredAttraction spot(long id, String name) {
        return new ScoredAttraction(Attraction.builder().id(id).name(name).types("tourist_attraction").build(),
                TripZone.SHIBUYA_HARAJUKU, 4.5);
    }

    @Test
    void 앞_날짜에_들어간_관광지와_같은_가게의_다른_지점을_뺀다() {
        ScoredAttraction ninjaHarajuku = spot(1, "忍者体験カフェ原宿");
        ScoredAttraction ninjaAsakusa = spot(2, "忍者体験カフェ浅草");
        ScoredAttraction koami = spot(3, "小網神社");
        ScoredAttraction meiji = spot(4, "明治神宮");
        DayZone day = new DayZone(5, LocalDate.of(2026, 10, 16), TripZone.SHINJUKU,
                List.of(ninjaAsakusa, koami, meiji), TripZone.SHIBUYA_HARAJUKU);

        DayZone filtered = ItineraryPlanner.withoutUsed(day, Set.of(1L, 3L),
                Set.of(BrandKey.of(ninjaHarajuku.attraction().getName()), BrandKey.of("小網神社")));

        assertThat(filtered.candidates()).containsExactly(meiji);
        assertThat(filtered.partner()).isEqualTo(TripZone.SHIBUYA_HARAJUKU);
    }

    @Test
    void 첫날은_그대로() {
        DayZone day = new DayZone(1, LocalDate.of(2026, 10, 12), TripZone.SHINJUKU, List.of(spot(1, "明治神宮")));

        assertThat(ItineraryPlanner.withoutUsed(day, Set.of(), Set.of())).isSameAs(day);
    }

    private static ScoredAttraction scored(long id, String name, double score, boolean mustSee) {
        return new ScoredAttraction(Attraction.builder().id(id).name(name).types("tourist_attraction").mustSee(mustSee).build(),
                TripZone.SHINJUKU, score);
    }

    @Test
    void 점수_낮은_약한_곳은_채우기_후보에서_빠지고_꼭_가는_곳은_남는다() {
        // 11-29 히로시마: 점수 낮은 작은 신사들이 빈 시간을 채웠다
        ScoredAttraction weak = scored(1, "白神社", ItineraryPlanner.MIN_FILL_SCORE - 0.1, false);
        ScoredAttraction weakMust = scored(2, "本通", ItineraryPlanner.MIN_FILL_SCORE - 0.1, true);
        ScoredAttraction good = scored(3, "広島城", 5.2, false);
        DayZone day = new DayZone(2, LocalDate.of(2026, 12, 2), TripZone.SHINJUKU, List.of(weak, weakMust, good));

        assertThat(ItineraryPlanner.withoutUsed(day, Set.of(), Set.of()).candidates()).containsExactly(weakMust, good);
    }

    @Test
    void 기준을_넘는_곳이_하나도_없으면_약한_곳이라도_남겨_빈_날을_만들지_않는다() {
        // 12-05 동선 점검: 마지막 날 숙소 근처 백화점·작은 도시의 남은 곳이 모두 기준 아래라 38일이 통째로 비었다
        ScoredAttraction store = scored(1, "大丸 神戸店", ItineraryPlanner.MIN_FILL_SCORE - 0.3, false);
        ScoredAttraction plaza = scored(2, "センタープラザ", ItineraryPlanner.MIN_FILL_SCORE - 0.5, false);
        ScoredAttraction used = scored(3, "生田神社", 5.0, false);
        DayZone day = new DayZone(4, LocalDate.of(2026, 12, 10), TripZone.SHINJUKU, List.of(store, plaza, used));

        assertThat(ItineraryPlanner.withoutUsed(day, Set.of(3L), Set.of()).candidates()).containsExactly(store, plaza);
    }

    // ── 늦은 점심 뒤 시내 후보 (11-29 미야지마) ──

    private static final org.locationtech.jts.geom.GeometryFactory GF =
            new org.locationtech.jts.geom.GeometryFactory(new org.locationtech.jts.geom.PrecisionModel(), 4326);

    private static ScoredAttraction at(long id, String name, double lat, double lng, double score, boolean mustSee) {
        return new ScoredAttraction(Attraction.builder().id(id).name(name).types("tourist_attraction").mustSee(mustSee)
                .location(GF.createPoint(new org.locationtech.jts.geom.Coordinate(lng, lat))).build(),
                TripZone.SHINJUKU, score);
    }

    private static com.example.japantravelplanner.itinerary.planner.PlannedMeal lunchAt(double lat, double lng) {
        var r = com.example.japantravelplanner.restaurant.entity.Restaurant.builder().id(9L).name("역 앞 점심")
                .location(GF.createPoint(new org.locationtech.jts.geom.Coordinate(lng, lat))).build();
        return new com.example.japantravelplanner.itinerary.planner.PlannedMeal(
                com.example.japantravelplanner.itinerary.meal.Meal.LUNCH, null,
                new com.example.japantravelplanner.itinerary.meal.RestaurantCandidate(r, 100, 3.6, false), List.of(), false);
    }

    @Test
    void 늦은_점심_뒤에는_점심_근처_시내_후보를_점수순으로() {
        ScoredAttraction ekie = at(1, "ekie", 34.3975, 132.4755, 4.8, false);
        ScoredAttraction hondori = at(2, "本通", 34.3931, 132.4570, 4.9, true);      // 약 1.8km
        ScoredAttraction weak = at(3, "작은 신사", 34.3960, 132.4740, 4.2, false);   // 점수 낮음
        ScoredAttraction used = at(4, "오리즈루 타워", 34.3963, 132.4540, 5.0, true); // 앞 날짜에 들어감
        ScoredAttraction later = at(5, "縮景園", 34.4002, 132.4675, 5.2, true);      // 뒤 날짜 후보
        ScoredAttraction far = at(6, "먼 곳", 34.3500, 132.4000, 5.5, true);         // 2km 밖

        List<ScoredAttraction> spares = ItineraryPlanner.lateLunchSpares(List.of(ekie, hondori, weak, used, later, far),
                lunchAt(34.3970, 132.4750), LocalDate.of(2026, 12, 2), Set.of(4L), Set.of(), Set.of(), Set.of(5L));

        assertThat(spares).containsExactly(hondori, ekie);
    }

    @Test
    void 뒤_날짜_후보는_앞쪽_하루_관광지_수만큼만_예약한다() {
        DayZone d1 = new DayZone(1, LocalDate.of(2026, 12, 1), TripZone.SHINJUKU, List.of(spot(1, "a")));
        DayZone d2 = new DayZone(2, LocalDate.of(2026, 12, 2), TripZone.SHINJUKU, List.of(spot(2, "b")));
        DayZone d3 = new DayZone(3, LocalDate.of(2026, 12, 3), TripZone.SHINJUKU, List.of(spot(3, "c"), spot(4, "d"), spot(5, "e")));

        assertThat(ItineraryPlanner.laterPicks(List.of(d1, d2, d3), 1, 2)).containsExactlyInAnyOrder(3L, 4L);
    }

    @Test
    void 예약이_필요하거나_권장되는_관광지는_그날_안내를_붙인다() {
        // 11-29: 가나자와 닌자데라는 전화 예약만 가능한데 안내가 없었다
        var ninja = Attraction.builder().id(1L).name("妙立寺(忍者寺)").nameKo("묘류지(닌자데라)")
                .officialInfo(com.example.japantravelplanner.attraction.entity.OfficialInfo.builder()
                        .reservation("필수 (전화 예약만 가능, 1개월 전부터)").build()).build();
        var tree = Attraction.builder().id(2L).name("東京スカイツリー")
                .officialInfo(com.example.japantravelplanner.attraction.entity.OfficialInfo.builder()
                        .reservation("권장 (공식 홈페이지 웹 예매)").build()).build();
        var shrine = Attraction.builder().id(3L).name("신사")
                .officialInfo(com.example.japantravelplanner.attraction.entity.OfficialInfo.builder().reservation("불필요").build()).build();
        var leg = new com.example.japantravelplanner.itinerary.travel.TravelLeg(5, 300,
                com.example.japantravelplanner.itinerary.travel.LegMode.WALK, false);
        java.util.function.Function<Attraction, com.example.japantravelplanner.itinerary.planner.ScheduledStop> stop = a ->
                new com.example.japantravelplanner.itinerary.planner.ScheduledStop(
                        com.example.japantravelplanner.itinerary.planner.StopType.ATTRACTION,
                        new ScoredAttraction(a, TripZone.SHINJUKU, 5.0), null,
                        java.time.LocalTime.of(10, 0), java.time.LocalTime.of(11, 0), 60, 0, leg);
        var day = new com.example.japantravelplanner.itinerary.planner.ScheduledDay(1, LocalDate.of(2026, 12, 7),
                TripZone.SHINJUKU, List.of(stop.apply(ninja), stop.apply(tree), stop.apply(shrine)), List.of(), List.of());

        assertThat(ItineraryPlanner.reservationNotes(day)).containsExactly(
                "묘류지(닌자데라)은(는) 예약이 필요해요: 필수 (전화 예약만 가능, 1개월 전부터)",
                "東京スカイツリー은(는) 미리 예매하는 게 좋아요: 권장 (공식 홈페이지 웹 예매)");
    }
}

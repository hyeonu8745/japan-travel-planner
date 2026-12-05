package com.example.japantravelplanner.itinerary.candidate;

import com.example.japantravelplanner.attraction.entity.Attraction;
import com.example.japantravelplanner.attraction.entity.AttractionKind;
import com.example.japantravelplanner.itinerary.zone.ZoneAssigner;
import com.example.japantravelplanner.trip.entity.ConstraintCategory;
import com.example.japantravelplanner.trip.entity.Interest;
import com.example.japantravelplanner.trip.entity.PreferenceConstraint;
import com.example.japantravelplanner.trip.region.City;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** 12-05 화면 시험: 취향 대화에서 말한 후시미 이나리·지브리 파크 대신 니조성·레고랜드가 들어가고, 말 안 한 USJ·레고랜드가 하루씩 */
class WantedPlacesTest {

    private static final GeometryFactory GF = new GeometryFactory(new PrecisionModel(), 4326);

    private static Attraction place(long id, String name, String nameKo, AttractionKind kind, int popularity, double lat, double lng) {
        return Attraction.builder().id(id).name(name).nameKo(nameKo).kind(kind).popularity(popularity)
                .location(GF.createPoint(new Coordinate(lng, lat))).build();
    }

    private static WantedPlaces said(String... texts) {
        return WantedPlaces.from(java.util.Arrays.stream(texts)
                .map(t -> new PreferenceConstraint(ConstraintCategory.SCHEDULE, t)).toList());
    }

    @Test
    void 조건_문장에_이름이_있으면_가고_싶은_곳이고_뒤에_빼는_말이_오면_아니다() {
        WantedPlaces wanted = said("교토에서는 아사카 신사, 기요미즈데라, 후시미 이나리 신사에 가고 싶음", "레고랜드는 안 갈래요");
        assertThat(wanted.wants(place(1, "伏見稲荷大社", "후시미이나리", AttractionKind.SHRINE, 50, 34.967, 135.773))).isTrue();
        assertThat(wanted.wants(place(2, "八坂神社", "아사카 신사", AttractionKind.SHRINE, 23, 35.003, 135.778))).isTrue();
        assertThat(wanted.wants(place(3, "二条城", "니조성", AttractionKind.CASTLE, 40, 35.014, 135.748))).isFalse();
        assertThat(wanted.wants(place(4, "レゴランド・ジャパン", "레고랜드", AttractionKind.THEME, 30, 35.050, 136.843))).isFalse();
        // 음식 조건 문장은 보지 않는다
        assertThat(WantedPlaces.from(List.of(new PreferenceConstraint(ConstraintCategory.FOOD_PREFER, "니조성 근처 라멘")))
                .wants(place(3, "二条城", "니조성", AttractionKind.CASTLE, 40, 35.014, 135.748))).isFalse();
    }

    @Test
    void 말한_곳은_크게_더하고_지역_밖이면_가까운_지역에_붙이고_테마파크는_말하거나_관심사일_때만() {
        AttractionScorer scorer = new AttractionScorer(new CandidateProperties(), new ZoneAssigner());
        Attraction castle = place(1, "名古屋城", "나고야성", AttractionKind.CASTLE, 60, 35.1856, 136.8990);
        Attraction lego = place(2, "レゴランド・ジャパン", "레고랜드", AttractionKind.THEME, 30, 35.0502, 136.8436);
        Attraction ghibli = place(3, "ジブリパーク", "지브리 파크", AttractionKind.THEME, 0, 35.1716, 137.0857);   // 지역 밖, 인기도 없음

        var none = scorer.score(List.of(castle, lego, ghibli), List.of(Interest.FOOD), Set.of(), City.NAGOYA, null, WantedPlaces.NONE);
        assertThat(none).extracting(s -> s.attraction().getName()).containsExactly("名古屋城");

        var parks = scorer.score(List.of(castle, lego, ghibli), List.of(Interest.THEME_PARK), Set.of(), City.NAGOYA, null, WantedPlaces.NONE);
        assertThat(parks).extracting(s -> s.attraction().getName()).contains("名古屋城", "レゴランド・ジャパン").doesNotContain("ジブリパーク");

        var wanted = scorer.score(List.of(castle, lego, ghibli), List.of(Interest.FOOD), Set.of(), City.NAGOYA, null,
                said("나고야에서는 지브리 파크에 가고 싶음"));
        assertThat(wanted).extracting(s -> s.attraction().getName()).containsExactly("ジブリパーク", "名古屋城");
    }

    @Test
    void 이름이_같은_곳은_가장_유명한_곳만이고_다이샤도_신사로_맞춘다() {
        // 12-05 PC: 오사카의 작은 절 清水寺 도 "기요미즈데라"라 오사카 첫날에 들어가고 교토 기요미즈데라가 빠졌다,
        // PC 의 한국어 이름 "후시미 이나리 다이샤"가 "후시미 이나리 신사"와 맞지 않았다
        WantedPlaces wanted = said("교토 야사카 신사 기요미즈데라 후시미 이나리 신사 가고 싶어요");
        Attraction kyoto = place(1, "清水寺", "기요미즈데라", AttractionKind.TEMPLE, 77, 34.9949, 135.7850);
        Attraction osaka = place(887, "清水寺", "기요미즈데라", AttractionKind.TEMPLE, 2, 34.6489, 135.5108);
        Attraction inari = place(2579, "伏見稲荷大社", "후시미 이나리 다이샤", AttractionKind.SHRINE, 10, 34.967, 135.773);
        assertThat(wanted.pick(List.of(osaka, kyoto, inari))).containsExactlyInAnyOrder(1L, 2579L);
    }
}

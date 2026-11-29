package com.example.japantravelplanner.itinerary.candidate;

import com.example.japantravelplanner.attraction.entity.Attraction;
import com.example.japantravelplanner.attraction.entity.AttractionKind;
import com.example.japantravelplanner.itinerary.zone.ZoneAssigner;
import com.example.japantravelplanner.trip.entity.*;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** 취향 점수·새 관심사·다녀온 곳 빼기 (11-29) */
class TasteScoreTest {

    private static final GeometryFactory GF = new GeometryFactory(new PrecisionModel(), 4326);

    private static Attraction spot(String name, AttractionKind kind) {
        return Attraction.builder().id((long) Math.abs(name.hashCode())).name(name).kind(kind).popularity(5)
                .location(GF.createPoint(new Coordinate(139.70, 35.69))).build();
    }

    private static TripTaste taste(Companion companion, TravelStyle style, Avoid... avoids) {
        return TripTaste.builder().companion(companion).style(style)
                .avoids(TripTaste.joinAvoids(avoids.length == 0 ? Set.of() : Set.of(avoids))).build();
    }

    @Test
    void 새_관심사는_종류나_이름으로_맞춘다() {
        assertThat(InterestTypes.matches(Interest.THEME_PARK, spot("海遊館", AttractionKind.ATTRACTION))).isTrue();   // 이름에 수족관이 없는 유명 수족관
        assertThat(InterestTypes.matches(Interest.THEME_PARK, spot("天王寺動物園", AttractionKind.ATTRACTION))).isTrue();
        assertThat(InterestTypes.matches(Interest.THEME_PARK, spot("ユニバーサル・スタジオ・ジャパン", AttractionKind.THEME))).isTrue();
        assertThat(InterestTypes.matches(Interest.MUSEUM, spot("大阪市立美術館", AttractionKind.ATTRACTION))).isTrue();
        assertThat(InterestTypes.matches(Interest.NATURE, spot("兼六園", AttractionKind.PARK))).isTrue();
        assertThat(InterestTypes.matches(Interest.NATURE, spot("大阪城", AttractionKind.CASTLE))).isFalse();   // 성은 자연이 아님
        assertThat(InterestTypes.matches(Interest.ONSEN, spot("海地獄", AttractionKind.ATTRACTION))).isTrue();
        assertThat(InterestTypes.matches(Interest.SUBCULTURE, spot("三鷹の森ジブリ美術館", AttractionKind.MUSEUM))).isTrue();
        assertThat(InterestTypes.matches(Interest.SUBCULTURE, spot("浅草寺", AttractionKind.TEMPLE))).isFalse();
    }

    @Test
    void 아이_동반은_동물원을_올리고_능은_낮춘다() {
        TripTaste kids = taste(Companion.KIDS, null);
        assertThat(TasteScore.of(spot("天王寺動物園", AttractionKind.ATTRACTION), kids)).isEqualTo(0.3);
        assertThat(TasteScore.of(spot("仁徳天皇陵", AttractionKind.HISTORIC), kids)).isEqualTo(-0.2);
        assertThat(TasteScore.of(spot("浅草寺", AttractionKind.TEMPLE), kids)).isZero();
    }

    @Test
    void 계단을_피하면_산과_산_전망은_낮추고_건물_전망대는_그대로() {
        TripTaste stairs = taste(null, null, Avoid.STAIRS);
        assertThat(TasteScore.of(spot("伏見稲荷大社", AttractionKind.SHRINE), stairs)).isEqualTo(-0.4);
        assertThat(TasteScore.of(spot("弥山山頂展望台", AttractionKind.VIEW), stairs)).isEqualTo(-0.4);
        assertThat(TasteScore.of(spot("東京スカイツリー", AttractionKind.ATTRACTION), stairs)).isZero();
        // 이름에 전망 말이 없는 건물 전망대도 전망대로 (11-29)
        assertThat(TasteScore.of(spot("ハルカス300", AttractionKind.VIEW), stairs)).isZero();
        assertThat(spot("空中庭園展望台", AttractionKind.VIEW).typesOrKind()).contains("observation_deck");
    }

    @Test
    void 비싼_입장료는_가장_큰_금액으로_본다() {
        Attraction usj = Attraction.builder().name("USJ").fee("대인 8,600엔~ / 소인 5,600엔~").build();
        Attraction castle = Attraction.builder().name("大阪城").fee("600엔").build();
        assertThat(TasteScore.feeYen(usj)).isEqualTo(8600);
        assertThat(TasteScore.feeYen(castle)).isEqualTo(600);
        TripTaste pricey = taste(null, null, Avoid.PRICEY_FEE);
        assertThat(TasteScore.of(usj, pricey)).isEqualTo(-0.3);
        assertThat(TasteScore.of(castle, pricey)).isZero();
    }

    @Test
    void 취향_점수는_합쳐도_상한을_넘지_않는다() {
        TripTaste many = taste(Companion.KIDS, TravelStyle.HIDDEN, Avoid.STAIRS, Avoid.LONG_WALK, Avoid.PRICEY_FEE);
        Attraction tomb = Attraction.builder().name("天皇陵 散策路 山頂").kind(AttractionKind.HISTORIC).popularity(80)
                .fee("3000円").build();
        assertThat(TasteScore.of(tomb, many)).isEqualTo(-TasteScore.CAP);
        assertThat(TasteScore.of(tomb, TripTaste.none())).isZero();
    }

    @Test
    void 덜_알려진_곳_스타일은_꼭_가는_곳은_그대로_두고_아주_유명한_곳만_낮춘다() {
        Attraction famous = Attraction.builder().name("유명한 곳").popularity(80).build();
        Attraction mustSee = Attraction.builder().name("꼭 가는 곳").popularity(80).mustSee(true).build();
        Attraction hidden = Attraction.builder().name("작은 정원").popularity(3).rating(4.5).build();
        TripTaste style = taste(null, TravelStyle.HIDDEN);
        assertThat(TasteScore.of(famous, style)).isEqualTo(-0.3);
        assertThat(TasteScore.of(mustSee, style)).isZero();
        assertThat(TasteScore.of(hidden, style)).isEqualTo(0.2);
    }

    @Test
    void 다녀온_곳은_후보에서_뺀다() {
        AttractionScorer scorer = new AttractionScorer(new CandidateProperties(), new ZoneAssigner());
        Attraction sensoji = Attraction.builder().id(1L).name("浅草寺").rating(4.6).reviewCnt(90_000).types("tourist_attraction")
                .location(GF.createPoint(new Coordinate(139.7966, 35.7147))).build();
        Attraction skytree = Attraction.builder().id(2L).name("東京スカイツリー").rating(4.5).reviewCnt(90_000).types("tourist_attraction")
                .location(GF.createPoint(new Coordinate(139.8107, 35.7101))).build();
        TripTaste visited = TripTaste.builder().visited(TripTaste.joinIds(Set.of(1L))).build();

        List<String> names = scorer.score(List.of(sensoji, skytree), List.of(), Set.of(),
                com.example.japantravelplanner.trip.region.City.TOKYO, visited).stream().map(s -> s.attraction().getName()).toList();

        assertThat(names).containsExactly("東京スカイツリー");
    }
}

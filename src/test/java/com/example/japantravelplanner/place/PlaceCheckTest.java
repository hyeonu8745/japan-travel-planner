package com.example.japantravelplanner.place;

import com.example.japantravelplanner.trip.entity.Trip;
import com.example.japantravelplanner.trip.region.City;
import com.example.japantravelplanner.trip.region.Region;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 넣으려는 장소 검사 (11-29, 7·8단계 C) */
class PlaceCheckTest {

    private static final GeometryFactory GF = new GeometryFactory(new PrecisionModel(), 4326);
    private final Trip nagoya = Trip.builder().region(Region.CHUBU).baseCity(City.NAGOYA)
            .accommodationLocation(GF.createPoint(new Coordinate(136.8816, 35.1709))).build();
    private final Trip tokyo = Trip.builder().region(Region.KANTO).baseCity(City.TOKYO)
            .accommodationLocation(GF.createPoint(new Coordinate(139.70, 35.69))).build();

    @Test
    void 평범한_관광지는_통과() {
        PlaceCheck c = PlaceCheck.of("名古屋城", List.of("tourist_attraction", "point_of_interest"), "tourist_attraction",
                "OPERATIONAL", 35.1856, 136.8992, nagoya);
        assertThat(c.allowed()).isTrue();
        assertThat(c.warnings()).isEmpty();
        assertThat(c.kind()).isEqualTo(PlaceItem.ATTRACTION);
    }

    @Test
    void 지브리_파크는_도시_반경_밖이지만_권역_안이라_넣을_수_있고_멀다고_알린다() {
        // 11-29 사용자: 지브리 파크는 가고 싶은 사람이 링크로 넣는다 (나고야 중심 약 16km, 나고야역 숙소에서 약 20km)
        PlaceCheck c = PlaceCheck.of("ジブリパーク", List.of("amusement_park"), "amusement_park", "OPERATIONAL",
                35.1720, 137.0900, nagoya);
        assertThat(c.allowed()).isTrue();
        assertThat(PlaceCheck.inRegion(35.1720, 137.0900, nagoya)).isTrue();
    }

    @Test
    void 숙소에서_20km_넘게_먼_곳은_경고() {
        PlaceCheck c = PlaceCheck.of("犬山城", List.of("tourist_attraction"), "tourist_attraction", "OPERATIONAL",
                35.3884, 136.9392, nagoya);
        assertThat(c.allowed()).isTrue();
        assertThat(c.warnings()).singleElement().asString().contains("숙소에서 약 25km");
    }

    @Test
    void 여행_권역_밖은_막는다() {
        PlaceCheck c = PlaceCheck.of("大阪城", List.of("tourist_attraction"), "tourist_attraction", "OPERATIONAL",
                34.6873, 135.5262, tokyo);
        assertThat(c.allowed()).isFalse();
        assertThat(c.blocks()).singleElement().asString().contains("간토");
    }

    @Test
    void 민감_장소_성인_시설_폐업은_막고_임시_휴업은_경고() {
        assertThat(PlaceCheck.of("靖國神社", List.of("place_of_worship"), "shinto_shrine", "OPERATIONAL", 35.6941, 139.7436, tokyo).allowed()).isFalse();
        assertThat(PlaceCheck.of("キャバクラ ○○", List.of("bar"), "bar", "OPERATIONAL", 35.69, 139.70, tokyo).allowed()).isFalse();
        assertThat(PlaceCheck.of("○○ Club", List.of("night_club"), "night_club", "OPERATIONAL", 35.69, 139.70, tokyo).allowed()).isFalse();
        assertThat(PlaceCheck.of("閉店した店", List.of("restaurant"), "restaurant", "CLOSED_PERMANENTLY", 35.69, 139.70, tokyo)
                .blocks()).containsExactly("폐업한 곳이에요.");
        PlaceCheck paused = PlaceCheck.of("休業中の店", List.of("restaurant"), "restaurant", "CLOSED_TEMPORARILY", 35.69, 139.70, tokyo);
        assertThat(paused.allowed()).isTrue();
        assertThat(paused.warnings()).anyMatch(w -> w.contains("임시 휴업"));
    }

    @Test
    void 주소_지역_병원_학교_회사는_막는다() {
        assertThat(PlaceCheck.of("東京都新宿区西新宿2丁目8-1", List.of("street_address"), null, null, 35.69, 139.69, tokyo)
                .blocks()).anyMatch(b -> b.contains("주소나 지역"));
        assertThat(PlaceCheck.of("新宿区", List.of("locality", "political"), "locality", null, 35.69, 139.70, tokyo).allowed()).isFalse();
        assertThat(PlaceCheck.of("○○病院", List.of("hospital", "point_of_interest"), "hospital", "OPERATIONAL", 35.69, 139.70, tokyo)
                .blocks()).anyMatch(b -> b.contains("여행지가 아닌"));
        assertThat(PlaceCheck.of("○○小学校", List.of("primary_school"), "primary_school", "OPERATIONAL", 35.69, 139.70, tokyo).allowed()).isFalse();
        // 동네(기온 같은 곳)는 여행지다
        assertThat(PlaceCheck.of("祇園", List.of("neighborhood", "political"), "neighborhood", null, 35.69, 139.70, tokyo).allowed()).isTrue();
    }

    @Test
    void 구글_종류로_관광지_식당_카페를_짐작한다() {
        assertThat(PlaceCheck.kindOf(List.of("ramen_restaurant", "restaurant", "food"), "ramen_restaurant")).isEqualTo(PlaceItem.RESTAURANT);
        assertThat(PlaceCheck.kindOf(List.of("cafe", "food"), "cafe")).isEqualTo(PlaceItem.CAFE);
        assertThat(PlaceCheck.kindOf(List.of("bakery", "cafe", "food", "store"), null)).isEqualTo(PlaceItem.CAFE);
        assertThat(PlaceCheck.kindOf(List.of("museum", "tourist_attraction"), "museum")).isEqualTo(PlaceItem.ATTRACTION);
    }
}

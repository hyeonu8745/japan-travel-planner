package com.example.japantravelplanner.itinerary.dto;

import com.example.japantravelplanner.attraction.entity.Attraction;
import com.example.japantravelplanner.itinerary.entity.ItineraryDay;
import com.example.japantravelplanner.itinerary.entity.ItineraryStop;
import com.example.japantravelplanner.itinerary.planner.StopType;
import com.example.japantravelplanner.itinerary.travel.LegMode;
import com.example.japantravelplanner.itinerary.zone.TripZone;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 하루에 두 지역을 돌면 응답의 zones에 둘 다 (10-11) */
class ItineraryResponseZonesTest {

    private static final GeometryFactory GF = new GeometryFactory(new PrecisionModel(), 4326);

    private static ItineraryStop stop(int order, String name, double lat, double lng) {
        Attraction a = Attraction.builder().id((long) order).name(name).types("park")
                .location(GF.createPoint(new Coordinate(lng, lat))).build();
        return ItineraryStop.builder().stopOrder(order).type(StopType.ATTRACTION).attraction(a)
                .arrivalTime(LocalTime.of(10, 0)).departureTime(LocalTime.of(11, 0)).stayMinutes(60)
                .travelMode(LegMode.TRANSIT).travelMinutes(15).travelDistanceMeters(2000).build();
    }

    @Test
    void 관광지_위치로_그날_도는_지역을_중심_지역부터_순서대로_모은다() {
        ItineraryDay day = ItineraryDay.create(1, LocalDate.of(2026, 10, 13), TripZone.ASAKUSA_UENO,
                null, null, null, List.of(), List.of());
        day.addStop(stop(1, "秋葉原電気街", 35.6998, 139.7713));
        day.addStop(stop(2, "浅草寺", 35.7148, 139.7967));
        day.addStop(stop(3, "神田明神", 35.7020, 139.7679));

        assertThat(ItineraryResponseDto.zonesOf(day))
                .containsExactly(TripZone.ASAKUSA_UENO, TripZone.AKIHABARA_KANDA);
        assertThat(TripZone.labelOf(ItineraryResponseDto.zonesOf(day))).isEqualTo("아사쿠사·우에노 + 아키하바라·간다");
    }

    @Test
    void 중심_지역에_관광지가_없으면_실제로_간_지역만_보인다() {
        // 10-11 여행 8 v12 3일차: 중심은 롯폰기였지만 롯폰기 관광지는 2일차가 다 써서 시부야만 돌았다
        assertThat(TripZone.visited(TripZone.ROPPONGI_TOWER, List.of(TripZone.SHIBUYA_HARAJUKU, TripZone.SHIBUYA_HARAJUKU)))
                .containsExactly(TripZone.SHIBUYA_HARAJUKU);
        assertThat(TripZone.visited(TripZone.GINZA_TOKYO, List.of(TripZone.ROPPONGI_TOWER, TripZone.GINZA_TOKYO)))
                .containsExactly(TripZone.GINZA_TOKYO, TripZone.ROPPONGI_TOWER);
        assertThat(TripZone.visited(TripZone.ASAKUSA_UENO, List.of())).containsExactly(TripZone.ASAKUSA_UENO);
    }

    private static ItineraryStop google(int order, String nameKo, double lat, double lng) {
        return ItineraryStop.builder().stopOrder(order).type(StopType.ATTRACTION).placeId("ChIJ" + order)
                .placeName(nameKo).placeNameKo(nameKo).placeCategory("amusement_park").placeLat(lat).placeLng(lng)
                .arrivalTime(LocalTime.of(10, 0)).departureTime(LocalTime.of(16, 0)).stayMinutes(360)
                .travelMode(LegMode.TRANSIT).travelMinutes(40).travelDistanceMeters(15000).build();
    }

    @Test
    void 지역_밖_구글_장소만_가는_날은_제목이_그_장소_이름() {
        // 11-30: "지브리 파크만" 으로 바꾼 날 제목이 예전 지역 이름(사카에 등) 그대로였다
        assertThat(TripZone.nearest(35.1716, 137.0857)).isEmpty();
        ItineraryDay day = ItineraryDay.create(2, LocalDate.of(2026, 10, 14), TripZone.ASAKUSA_UENO,
                null, null, null, List.of(), List.of());
        day.addStop(google(1, "지브리 파크", 35.1716, 137.0857));

        assertThat(ItineraryResponseDto.outsidePlaces(day)).containsExactly("지브리 파크");

        day.addStop(stop(2, "浅草寺", 35.7148, 139.7967));
        assertThat(ItineraryResponseDto.outsidePlaces(day)).containsExactly("지브리 파크");
        assertThat(ItineraryResponseDto.zonesOf(day)).containsExactly(TripZone.ASAKUSA_UENO);
    }

    @Test
    void 지역_밖_우리_데이터_관광지도_제목에_그_장소_이름() {
        // 12-05: "6일차 지브리 파크 갈거야" 로 바꾼 날 제목이 "나고야항·레고랜드" 그대로였다 (지브리 파크가 우리 데이터 관광지)
        ItineraryDay day = ItineraryDay.create(6, LocalDate.of(2027, 1, 16), TripZone.ASAKUSA_UENO,
                null, null, null, List.of(), List.of());
        Attraction a = Attraction.builder().id(1L).name("ジブリパーク").nameKo("지브리 파크").types("amusement_park")
                .location(GF.createPoint(new Coordinate(137.0857, 35.1716))).build();
        day.addStop(ItineraryStop.builder().stopOrder(1).type(StopType.ATTRACTION).attraction(a)
                .arrivalTime(LocalTime.of(10, 0)).departureTime(LocalTime.of(16, 0)).stayMinutes(360)
                .travelMode(LegMode.TRANSIT).travelMinutes(40).travelDistanceMeters(15000).build());
        assertThat(ItineraryResponseDto.outsidePlaces(day)).containsExactly("지브리 파크");
    }

    @Test
    void 지역_안_구글_장소는_그_지역으로_센다() {
        ItineraryDay day = ItineraryDay.create(1, LocalDate.of(2026, 10, 13), TripZone.GINZA_TOKYO,
                null, null, null, List.of(), List.of());
        day.addStop(google(1, "어딘가", 35.7148, 139.7967));
        assertThat(ItineraryResponseDto.zonesOf(day)).containsExactly(TripZone.ASAKUSA_UENO);
        assertThat(ItineraryResponseDto.outsidePlaces(day)).isEmpty();
    }
}

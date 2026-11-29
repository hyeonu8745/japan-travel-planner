package com.example.japantravelplanner.trip.service;

import com.example.japantravelplanner.trip.dto.StayDto;
import com.example.japantravelplanner.trip.dto.TripRequestDto;
import com.example.japantravelplanner.trip.entity.Trip;
import com.example.japantravelplanner.trip.entity.TripStay;
import com.example.japantravelplanner.trip.region.City;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 숙소 여러 곳 검사 (11-29) */
class TripStaysTest {

    private static final LocalDate D1 = LocalDate.of(2026, 12, 7);

    private static StayDto stay(String name, String city, int from, int to, String... dayTrips) {
        return new StayDto(name, null, city, D1.plusDays(from), D1.plusDays(to), List.of(dayTrips));
    }

    private static TripRequestDto request(int days, StayDto... stays) {
        TripRequestDto r = new TripRequestDto();
        r.setStartDate(D1);
        r.setEndDate(D1.plusDays(days - 1));
        r.setAccommodationName("아무 숙소");
        r.setAccommodationAddress("아무 주소");
        r.setStays(List.of(stays));
        return r;
    }

    @Test
    void 숙소_두_곳이면_첫_숙소가_여행의_숙소가_되고_숙소마다_당일치기를_받는다() {
        TripRequestDto r = request(5, stay("난바 호텔", "OSAKA", 0, 2, "NARA"), stay("교토 호텔", "KYOTO", 2, 4));

        TripStays.Prepared prepared = TripStays.prepare(r, null);

        assertThat(prepared.stays()).extracting(TripStay::getCity).containsExactly(City.OSAKA, City.KYOTO);
        assertThat(prepared.stays().get(0).getDayTripCities()).containsExactly(City.NARA);
        assertThat(prepared.places().city()).isEqualTo(City.OSAKA);
        assertThat(r.getAccommodationName()).isEqualTo("난바 호텔");
    }

    @Test
    void 한_곳이면_예전처럼_숙소_하나() {
        TripRequestDto r = request(3, stay("난바 호텔", "OSAKA", 0, 2));
        r.setAccommodationName("호텔 난바");
        r.setAccommodationAddress("大阪府大阪市中央区難波5-1-60");
        assertThat(TripStays.prepare(r, null).stays()).isEmpty();
    }

    @Test
    void 날짜가_여행을_빈틈없이_덮어야_한다() {
        assertThatThrownBy(() -> TripStays.resolve(request(5, stay("a", "OSAKA", 1, 2), stay("b", "KYOTO", 2, 4))))
                .hasMessageContaining("첫 숙소 체크인은 여행 시작일");
        assertThatThrownBy(() -> TripStays.resolve(request(5, stay("a", "OSAKA", 0, 2), stay("b", "KYOTO", 3, 4))))
                .hasMessageContaining("앞 숙소 체크아웃 날");
        assertThatThrownBy(() -> TripStays.resolve(request(5, stay("a", "OSAKA", 0, 2), stay("b", "KYOTO", 2, 3))))
                .hasMessageContaining("마지막 숙소 체크아웃은 여행 종료일");
        assertThatThrownBy(() -> TripStays.resolve(request(5, stay("a", "OSAKA", 0, 0), stay("b", "KYOTO", 0, 4))))
                .hasMessageContaining("체크인 다음 날 이후");
    }

    @Test
    void 옮길_수_없는_도시와_권역을_두_번_넘는_이동과_짧은_여행은_막는다() {
        assertThatThrownBy(() -> TripStays.resolve(request(6, stay("a", "OSAKA", 0, 3), stay("b", "TOKYO", 3, 5))))
                .hasMessageContaining("오사카에서 도쿄(으)로 숙소를 옮기는 길은 아직 지원하지 않아요");
        assertThatThrownBy(() -> TripStays.resolve(request(7, stay("a", "NAGOYA", 0, 2), stay("b", "OSAKA", 2, 4),
                stay("c", "HIROSHIMA", 4, 6)))).hasMessageContaining("한 번만");
        assertThatThrownBy(() -> TripStays.resolve(request(3, stay("a", "OSAKA", 0, 1), stay("b", "NAGOYA", 1, 2))))
                .hasMessageContaining("4일 이상");
        assertThatThrownBy(() -> TripStays.resolve(request(5, stay("a", "HAKONE", 0, 2), stay("b", "KAWAGUCHIKO", 2, 4))))
                .hasMessageContaining("지원하지 않아요");   // 3시간 30분 넘게 걸려 넣지 않은 길
        // 같은 권역 안 여러 번·같은 도시 다른 숙소는 된다
        assertThat(TripStays.resolve(request(6, stay("a", "OSAKA", 0, 2), stay("b", "KYOTO", 2, 4), stay("c", "OSAKA", 4, 5))))
                .hasSize(3);
    }

    @Test
    void 공항은_도착은_첫_숙소_권역_출발은_마지막_숙소_권역() {
        TripRequestDto ok = request(6, stay("a", "OSAKA", 0, 3), stay("b", "HIROSHIMA", 3, 5));
        ok.setArrivalAirport("KIX");
        ok.setArrivalFlightTime(LocalTime.of(10, 0));
        ok.setDepartureAirport("HIJ");
        ok.setDepartureFlightTime(LocalTime.of(18, 0));
        assertThat(TripStays.resolve(ok)).hasSize(2);

        TripRequestDto bad = request(6, stay("a", "OSAKA", 0, 3), stay("b", "HIROSHIMA", 3, 5));
        bad.setDepartureAirport("KIX");
        assertThatThrownBy(() -> TripStays.resolve(bad)).hasMessageContaining("출발 공항은 마지막 숙소(히로시마)");
    }

    @Test
    void 숙소마다_당일치기는_그_숙소에서_갈_수_있는_곳만() {
        assertThatThrownBy(() -> TripStays.resolve(request(5, stay("a", "OSAKA", 0, 2), stay("b", "KYOTO", 2, 4, "YUFUIN"))))
                .hasMessageContaining("교토 숙소에서 당일치기로 갈 수 있는 도시는");
    }

    @Test
    void 고칠_때_숙소를_보내지_않으면_지금_숙소_그대로_같은_숙소는_좌표도_그대로() {
        var point = new org.locationtech.jts.geom.GeometryFactory().createPoint(new org.locationtech.jts.geom.Coordinate(135.75, 34.98));
        Trip trip = Trip.builder().baseCity(City.OSAKA).stays(new java.util.ArrayList<>(List.of(
                TripStay.builder().name("a").city(City.OSAKA).checkIn(D1).checkOut(D1.plusDays(2)).build(),
                TripStay.builder().name("b").city(City.KYOTO).checkIn(D1.plusDays(2)).checkOut(D1.plusDays(4)).location(point).build()))).build();
        TripRequestDto r = request(5);
        r.setStays(null);

        TripStays.Prepared prepared = TripStays.prepare(r, trip);

        assertThat(prepared.stays()).hasSize(2);
        assertThat(prepared.stays().get(1).getLocation()).isEqualTo(point);
        assertThat(TripChange.between(trip, r, prepared.places(), prepared.stays()).changed("stays")).isFalse();
    }
}

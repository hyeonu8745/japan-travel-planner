package com.example.japantravelplanner.itinerary.planner;

import com.example.japantravelplanner.trip.entity.Trip;
import com.example.japantravelplanner.trip.entity.TripStay;
import com.example.japantravelplanner.trip.region.City;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 그날 숙소 (숙소 여러 곳, 11-29) */
class StayDaysTest {

    private static final LocalDate D1 = LocalDate.of(2026, 12, 7);

    private static Trip trip() {
        return Trip.builder().baseCity(City.OSAKA).startDate(D1).endDate(D1.plusDays(4)).stays(new ArrayList<>(List.of(
                TripStay.builder().name("난바 호텔").city(City.OSAKA).checkIn(D1).checkOut(D1.plusDays(2)).build(),
                TripStay.builder().name("교토 호텔").city(City.KYOTO).checkIn(D1.plusDays(2)).checkOut(D1.plusDays(4))
                        .dayTripCities(new ArrayList<>(List.of(City.NARA))).build()))).build();
    }

    @Test
    void 그날_숙소는_그날_밤_숙소이고_마지막_날은_마지막_숙소() {
        Trip trip = trip();
        assertThat(StayDays.cityOn(trip, D1)).isEqualTo(City.OSAKA);
        assertThat(StayDays.cityOn(trip, D1.plusDays(1))).isEqualTo(City.OSAKA);
        assertThat(StayDays.cityOn(trip, D1.plusDays(2))).isEqualTo(City.KYOTO);   // 옮기는 날은 새 숙소
        assertThat(StayDays.cityOn(trip, D1.plusDays(4))).isEqualTo(City.KYOTO);
        assertThat(StayDays.dayTripCitiesOn(trip, D1.plusDays(3))).containsExactly(City.NARA);
        assertThat(StayDays.movingFrom(trip, D1.plusDays(2)).orElseThrow().getName()).isEqualTo("난바 호텔");
        assertThat(StayDays.movingFrom(trip, D1)).isEmpty();
        // 숙소 하나 여행은 여행의 도시
        assertThat(StayDays.cityOn(Trip.builder().baseCity(City.TOKYO).build(), D1)).isEqualTo(City.TOKYO);
    }

    @Test
    void 옮기는_날은_10시_체크아웃_뒤_이동_시간만큼_늦게_시작하고_단계를_보여_준다() {
        Trip trip = trip();
        TripStay osaka = trip.getStays().get(0), kyoto = trip.getStays().get(1);
        // 10:00 + 숙소→역 20 + JR 28 + 역→숙소 20 + 짐 15 = 11:23
        assertThat(StayDays.moveArrival(osaka, kyoto)).isEqualTo(11 * 60 + 23);
        assertThat(StayDays.moveNote(osaka, kyoto)).startsWith("숙소 이동: 난바 호텔 10시 체크아웃 → 오사카역 → JR 신쾌속 약 28분 → 교토역");
        assertThat(StayDays.moveSteps(trip, D1.plusDays(2))).extracting(AirportPlan.Step::kind)
                .containsExactly("STAY_CHECKOUT", "STAY_MOVE", "STAY_DROP");
        assertThat(StayDays.moveSteps(trip, D1.plusDays(1))).isEmpty();
    }

    @Test
    void 숙소마다_당일치기_경로는_그날_숙소_도시_기준() {
        Trip trip = trip();
        var nara = com.example.japantravelplanner.itinerary.zone.TripZone.NARA_PARK;
        assertThat(DayTrips.routeOf(trip, nara, D1.plusDays(3)).orElseThrow().stationOf(City.KYOTO).name()).isEqualTo("교토역");
        assertThat(DayTrips.routeOf(trip, nara, D1).orElseThrow().stationOf(City.OSAKA).name()).isEqualTo("오사카난바역");
    }

    @Test
    void 옮기기_전_날은_온종일이라_당일치기를_놓을_수_있다() {
        Trip osaka = Trip.builder().baseCity(City.OSAKA).dayTripCities(new ArrayList<>(List.of(City.NARA))).build();
        assertThat(DayTrips.assign(osaka, 2).byDay()).isEmpty();               // 2일: 첫날·마지막 날뿐
        assertThat(DayTrips.assign(osaka, 2, true).byDay()).containsEntry(2, City.NARA);
    }
}

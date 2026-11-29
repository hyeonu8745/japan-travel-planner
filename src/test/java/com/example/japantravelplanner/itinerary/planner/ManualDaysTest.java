package com.example.japantravelplanner.itinerary.planner;

import com.example.japantravelplanner.itinerary.travel.TravelPoint;
import com.example.japantravelplanner.itinerary.zone.TripZone;
import com.example.japantravelplanner.trip.entity.Trip;
import com.example.japantravelplanner.trip.region.City;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 직접 짜기 하루 틀 (11-29): 그날 넣은 장소로 지역·당일치기·안내를 정한다 */
class ManualDaysTest {

    private static final org.locationtech.jts.geom.GeometryFactory GF =
            new org.locationtech.jts.geom.GeometryFactory(new org.locationtech.jts.geom.PrecisionModel(), 4326);
    private static final LocalDate START = LocalDate.of(2026, 12, 10);
    private static final TravelPoint HOTEL = new TravelPoint("난바 호텔", 34.665, 135.501);
    private static final DayWindow BASE = DayWindow.of(false, false, null, null, false);   // 09:30 ~ 21:00

    private static Trip osaka() {
        return Trip.builder().baseCity(City.OSAKA).region(City.OSAKA.region())
                .startDate(START).endDate(START.plusDays(3))
                .dayTripCities(new ArrayList<>()).build();
    }

    private static ManualDays.Frame frame(double[]... places) {
        return ManualDays.frame(osaka(), START.plusDays(1), BASE, List.of(places), HOTEL, TripZone::nearest);
    }

    @Test
    void 장소가_없으면_숙소_근처_지역이고_숙소에서_출발한다() {
        ManualDays.Frame f = frame();
        assertThat(f.zone()).isEqualTo(TripZone.NAMBA);
        assertThat(f.start()).isSameAs(HOTEL);
        assertThat(f.window()).isEqualTo(BASE);
        assertThat(f.notes()).isEmpty();
    }

    @Test
    void 숙소_도시_밖_장소를_넣으면_당일치기를_고르지_않아도_역까지_이동을_붙인다() {
        ManualDays.Frame f = frame(new double[]{34.998, 135.779});   // 기온

        assertThat(f.zone()).isEqualTo(TripZone.GION);
        assertThat(f.start().name()).isEqualTo("교토역");
        assertThat(f.window().end()).isBefore(BASE.end());
        assertThat(f.notes()).singleElement().satisfies(n -> assertThat(ManualDays.isManualNote(n)).isTrue());
    }

    @Test
    void 하루에_도시가_섞이면_안내한다() {
        ManualDays.Frame f = frame(new double[]{34.668, 135.503}, new double[]{34.998, 135.779});

        assertThat(f.zone()).isEqualTo(TripZone.NAMBA);   // 첫 장소 기준
        assertThat(f.start()).isSameAs(HOTEL);
        assertThat(f.notes()).anyMatch(n -> n.startsWith("하루에 여러 도시"));
    }

    @Test
    void 당일치기_경로가_없는_도시면_안내만_한다() {
        ManualDays.Frame f = frame(new double[]{43.062, 141.353});   // 삿포로

        assertThat(f.zone().getCity()).isEqualTo(City.SAPPORO);
        assertThat(f.start()).isSameAs(HOTEL);
        assertThat(f.notes()).singleElement().asString().startsWith("숙소 도시(오사카)");
    }

    @Test
    void 기본_시간대는_자동_짜기와_같다() {
        Trip trip = osaka();
        DayWindow middle = ManualDays.window(trip, null, START.plusDays(1), List.of(), false);
        assertThat(middle.start()).isEqualTo(LocalTime.of(9, 30));
        assertThat(middle.end()).isEqualTo(BASE.end());
        DayWindow night = ManualDays.window(trip, null, START.plusDays(1), List.of(), true);
        assertThat(night.end()).isAfter(middle.end());
    }

    @Test
    void 숙소를_옮기는_날_앞_도시_장소는_당일치기가_아니라_체크아웃_뒤_둘러보고_옮긴다() {
        var osakaHotel = GF.createPoint(new org.locationtech.jts.geom.Coordinate(135.5021, 34.6625));
        var kyotoHotel = GF.createPoint(new org.locationtech.jts.geom.Coordinate(135.7588, 34.9858));
        List<com.example.japantravelplanner.trip.entity.TripStay> stays = List.of(
                com.example.japantravelplanner.trip.entity.TripStay.builder().name("난바 호텔").city(City.OSAKA)
                        .checkIn(START).checkOut(START.plusDays(2)).dayTripCities(new ArrayList<>()).location(osakaHotel).build(),
                com.example.japantravelplanner.trip.entity.TripStay.builder().name("교토역 호텔").city(City.KYOTO)
                        .checkIn(START.plusDays(2)).checkOut(START.plusDays(4)).dayTripCities(new ArrayList<>()).location(kyotoHotel).build());
        Trip trip = Trip.builder().baseCity(City.OSAKA).region(City.OSAKA.region()).startDate(START).endDate(START.plusDays(4))
                .dayTripCities(new ArrayList<>()).stays(new ArrayList<>(stays)).build();
        LocalDate moving = START.plusDays(2);
        DayWindow base = ManualDays.window(trip, null, moving, List.of(), false);

        ManualDays.Frame kyoto = ManualDays.frame(trip, moving, base, List.<double[]>of(new double[]{34.998, 135.779}), HOTEL, TripZone::nearest);
        assertThat(kyoto.start().name()).isEqualTo("교토역 호텔");
        assertThat(kyoto.window().start()).isAfter(LocalTime.of(11, 0));   // 체크아웃·이동 뒤

        ManualDays.Frame osakaDay = ManualDays.frame(trip, moving, base, List.<double[]>of(new double[]{34.6687, 135.5013}), HOTEL, TripZone::nearest);
        assertThat(osakaDay.zone()).isEqualTo(TripZone.NAMBA);
        assertThat(osakaDay.start().name()).isEqualTo("난바 호텔");
        assertThat(osakaDay.window().start()).isEqualTo(LocalTime.of(9, 30));
        assertThat(osakaDay.window().end()).isBefore(BASE.end());
        assertThat(osakaDay.notes()).singleElement().asString().startsWith("숙소 이동 날에 오사카 장소");
        assertThat(ManualDays.isManualNote(osakaDay.notes().get(0))).isTrue();
        // 응답의 당일치기 이동 단계도 붙지 않는다
        assertThat(DayTrips.routeOf(trip, TripZone.NAMBA, moving)).isEmpty();
        assertThat(DayTrips.routeOf(trip, TripZone.NAMBA, moving.plusDays(1))).isPresent();   // 다음 날은 교토에서 오사카 당일치기
    }
}

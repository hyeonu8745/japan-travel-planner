package com.example.japantravelplanner.itinerary.dto;

import com.example.japantravelplanner.itinerary.entity.ItineraryDay;
import com.example.japantravelplanner.itinerary.zone.TripZone;
import com.example.japantravelplanner.trip.entity.Trip;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 10-15: 응답의 days[].transfers — 첫날 공항 → 숙소, 마지막 날 체크아웃 … 숙소 → 공항 */
class ItineraryResponseTransfersTest {

    private static ItineraryDay day(int n, LocalTime start) {
        return ItineraryDay.create(n, LocalDate.of(2026, 10, 24 + n), TripZone.SHINJUKU, start, LocalTime.of(21, 0),
                null, List.of(), List.of());
    }

    private final Trip trip = Trip.builder().arrivalAirport("HND").arrivalFlightTime(LocalTime.of(10, 30))
            .departureAirport("NRT").departureFlightTime(LocalTime.of(19, 0)).build();

    @Test
    void 첫날과_마지막_날에만_붙고_가운데_날은_비어_있다() {
        assertThat(ItineraryResponseDto.transfersOf(trip, day(1, LocalTime.of(12, 35)), 3))
                .extracting(ItineraryResponseDto.TransferDto::kind)
                .containsExactly("FLIGHT_ARRIVAL", "AIRPORT_TO_HOTEL", "HOTEL_DROP");
        assertThat(ItineraryResponseDto.transfersOf(trip, day(2, LocalTime.of(9, 30)), 3)).isEmpty();
        assertThat(ItineraryResponseDto.transfersOf(trip, day(3, LocalTime.of(9, 30)), 3))
                .extracting(ItineraryResponseDto.TransferDto::kind)
                .containsExactly("CHECKOUT", "HOTEL_PICKUP", "HOTEL_TO_AIRPORT", "FLIGHT_DEPARTURE");
    }

    @Test
    void 당일치기면_둘_다_붙고_비행기_시각이_없으면_비어_있다() {
        assertThat(ItineraryResponseDto.transfersOf(trip, day(1, LocalTime.of(12, 35)), 1)).hasSize(7);
        assertThat(ItineraryResponseDto.transfersOf(Trip.builder().build(), day(1, LocalTime.of(9, 30)), 1)).isEmpty();
    }

    @Test
    void 숙소_도시가_아닌_지역의_날은_당일치기_이동이_앞뒤로_붙는다() {
        Trip osaka = Trip.builder().baseCity(com.example.japantravelplanner.trip.region.City.OSAKA)
                .region(com.example.japantravelplanner.trip.region.Region.KANSAI).build();
        ItineraryDay kyoto = ItineraryDay.create(2, LocalDate.of(2026, 12, 8), TripZone.GION, LocalTime.of(9, 30),
                LocalTime.of(20, 12), null, List.of(), List.of());

        List<ItineraryResponseDto.TransferDto> steps = ItineraryResponseDto.transfersOf(osaka, kyoto, 4);
        assertThat(steps).extracting(ItineraryResponseDto.TransferDto::kind).containsExactly("DAY_TRIP_GO", "DAY_TRIP_BACK");
        assertThat(steps.get(0).time()).isEqualTo(LocalTime.of(8, 42));
        assertThat(steps.get(1).time()).isEqualTo(LocalTime.of(20, 12));   // 항목이 없으면 그날 끝 시각
        assertThat(steps.get(1).position()).isEqualTo("AFTER");
    }

    @Test
    void 당일치기_날은_숙소에서_출발역까지와_돌아와서_숙소까지_경로가_붙는다() {
        // 11-29: 난바 숙소 → 오사카역, 오사카역 → 숙소 경로가 안내 문장으로만 나왔다
        var gf = new org.locationtech.jts.geom.GeometryFactory(new org.locationtech.jts.geom.PrecisionModel(), 4326);
        Trip osaka = Trip.builder().baseCity(com.example.japantravelplanner.trip.region.City.OSAKA)
                .region(com.example.japantravelplanner.trip.region.Region.KANSAI)
                .accommodationLocation(gf.createPoint(new org.locationtech.jts.geom.Coordinate(135.5021, 34.6625))).build();
        ItineraryDay kyoto = ItineraryDay.create(2, LocalDate.of(2026, 12, 8), TripZone.GION, LocalTime.of(9, 30),
                LocalTime.of(20, 12), null, List.of(), List.of());
        List<double[]> asked = new java.util.ArrayList<>();
        var plan = new com.example.japantravelplanner.itinerary.transit.TransitPlan("なんば", null, 200, "梅田", null, 300, List.of());
        ItineraryResponseDto.TransitLookup lookup = (fLat, fLng, tLat, tLng) -> {
            asked.add(new double[]{fLat, fLng, tLat, tLng});
            return java.util.Optional.of(plan);
        };

        List<ItineraryResponseDto.TransferDto> steps = ItineraryResponseDto.transfersOf(osaka, kyoto, 4, lookup);

        assertThat(steps).extracting(ItineraryResponseDto.TransferDto::route).containsExactly(plan, plan);
        assertThat(asked.get(0)[0]).isEqualTo(34.6625);                       // 갈 때: 숙소에서 출발
        assertThat(asked.get(1)[2]).isEqualTo(34.6625);                       // 올 때: 숙소에 도착
        assertThat(asked.get(0)[2]).isEqualTo(asked.get(1)[0]);               // 같은 출발역
        assertThat(steps.get(0).mapsUrl()).contains("origin=34.662500,135.502100").contains("travelmode=transit");
    }

    @Test
    void 공항_이동_단계에는_경로를_붙이지_않는다() {
        assertThat(ItineraryResponseDto.transfersOf(trip, day(1, LocalTime.of(12, 35)), 3,
                (a, b, c, d) -> { throw new AssertionError("찾지 않아야 한다"); }))
                .allSatisfy(t -> assertThat(t.route()).isNull());
    }
}

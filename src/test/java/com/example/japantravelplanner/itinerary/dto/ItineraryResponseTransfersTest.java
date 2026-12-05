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
        // 숙소 쪽 구간만 (12-02 부터 역 ↔ 역 열차 구간도 같은 lookup 으로 찾는다)
        List<double[]> hotel = asked.stream().filter(a -> a[0] == 34.6625 || a[2] == 34.6625).toList();
        assertThat(hotel).hasSize(2);
        assertThat(hotel.get(0)[0]).isEqualTo(34.6625);                       // 갈 때: 숙소에서 출발
        assertThat(hotel.get(1)[2]).isEqualTo(34.6625);                       // 올 때: 숙소에 도착
        assertThat(hotel.get(0)[2]).isEqualTo(hotel.get(1)[0]);               // 같은 출발역
        assertThat(steps.get(0).mapsUrl()).contains("origin=34.662500,135.502100").contains("travelmode=transit");
        // 12-02: 숙소 ↔ 역 경로 다음의 열차 구간도 따로 (화면에 "오사카역 → 교토역 JR 신쾌속"이 빠져 있었다)
        var go = steps.get(0).train();
        var back = steps.get(1).train();
        assertThat(go.from()).isEqualTo(back.to());
        assertThat(go.to()).isEqualTo(back.from()).contains("교토");
        assertThat(go.label()).isEqualTo(com.example.japantravelplanner.trip.region.DayTripRoute.OSAKA_KYOTO.label());
        assertThat(go.minutes()).isEqualTo(com.example.japantravelplanner.trip.region.DayTripRoute.OSAKA_KYOTO.minutes());
        assertThat(go.fareYen()).isEqualTo(com.example.japantravelplanner.trip.region.DayTripRoute.OSAKA_KYOTO.fareYen());
        assertThat(go.mapsUrl()).contains("travelmode=transit");
    }

    private static com.example.japantravelplanner.itinerary.transit.TransitPlan line(String name) {
        return new com.example.japantravelplanner.itinerary.transit.TransitPlan("なんば", "난바", 200, "梅田", "우메다", 300,
                List.of(new com.example.japantravelplanner.itinerary.transit.TransitPlan.Segment(
                        name, "subway", null, null, null, "なんば", "난바", "梅田", "우메다", 4)));
    }

    @Test
    void 당일치기_숙소_역_구간도_경로를_고를_수_있고_고른_경로가_보인다() {
        // 12-02: 항목 구간에만 있던 경로 고르기를 숙소 → 출발역 · 역 → 숙소에도
        var gf = new org.locationtech.jts.geom.GeometryFactory(new org.locationtech.jts.geom.PrecisionModel(), 4326);
        Trip osaka = Trip.builder().baseCity(com.example.japantravelplanner.trip.region.City.OSAKA)
                .region(com.example.japantravelplanner.trip.region.Region.KANSAI)
                .accommodationLocation(gf.createPoint(new org.locationtech.jts.geom.Coordinate(135.5021, 34.6625))).build();
        ItineraryDay kyoto = ItineraryDay.create(2, LocalDate.of(2026, 12, 8), TripZone.GION, LocalTime.of(9, 30),
                LocalTime.of(20, 12), null, List.of(), List.of());
        var midosuji = line("御堂筋線");
        var yotsubashi = line("四つ橋線");
        ItineraryResponseDto.TransitLookup lookup = new ItineraryResponseDto.TransitLookup() {
            public java.util.Optional<com.example.japantravelplanner.itinerary.transit.TransitPlan> plan(double a, double b, double c, double d) {
                return java.util.Optional.of(midosuji);
            }

            public List<com.example.japantravelplanner.itinerary.transit.TransitGuide.RouteOption> options(double a, double b, double c, double d) {
                return List.of(new com.example.japantravelplanner.itinerary.transit.TransitGuide.RouteOption("RECOMMENDED", "추천", midosuji),
                        new com.example.japantravelplanner.itinerary.transit.TransitGuide.RouteOption("LESS_WALK", "덜 걷는 길", yotsubashi));
            }
        };

        List<ItineraryResponseDto.TransferDto> before = ItineraryResponseDto.transfersOf(osaka, kyoto, 4, lookup);
        assertThat(before).allSatisfy(t -> {
            assertThat(t.routeOptions()).extracting(ItineraryResponseDto.RouteOptionDto::kind).containsExactly("RECOMMENDED", "LESS_WALK");
            assertThat(t.routeKey()).isEqualTo(midosuji.key());
        });

        kyoto.chooseTransfer(true, yotsubashi.key());   // 갈 때만 고름
        List<ItineraryResponseDto.TransferDto> after = ItineraryResponseDto.transfersOf(osaka, kyoto, 4, lookup);
        assertThat(after.get(0).route()).isEqualTo(yotsubashi);
        assertThat(after.get(0).routeKey()).isEqualTo(yotsubashi.key());
        assertThat(after.get(1).route()).isEqualTo(midosuji);
        // 열차 구간 노선 카드도 (오사카역 ↔ 교토역, 이 시험에서는 가짜 경로)
        assertThat(after.get(0).train().route()).isEqualTo(midosuji);

        kyoto.chooseTransfer(true, "없어진 노선:A>B");   // 데이터가 바뀌어 후보에 없으면 추천
        assertThat(ItineraryResponseDto.transfersOf(osaka, kyoto, 4, lookup).get(0).route()).isEqualTo(midosuji);
    }

    @Test
    void 열차_구간_노선_카드는_안내와_맞을_때만_붙인다() {
        var one = line("JR京都線");
        var two = new com.example.japantravelplanner.itinerary.transit.TransitPlan("近鉄京都", "긴테쓰교토", 100, "近鉄奈良", "긴테쓰나라", 100,
                List.of(one.segments().get(0), one.segments().get(0)));

        assertThat(ItineraryResponseDto.trainRoute("JR 신쾌속", one)).isEqualTo(one);
        assertThat(ItineraryResponseDto.trainRoute("고속버스 (예약)", one)).isNull();             // 버스로 가는 날에 철도 카드 X
        assertThat(ItineraryResponseDto.trainRoute("긴테쓰 교토선 급행", two)).isNull();          // 직통 안내인데 갈아타는 길
        assertThat(ItineraryResponseDto.trainRoute("JR 닛포본선·규다이본선 (오이타 환승)", two)).isEqualTo(two);
        assertThat(ItineraryResponseDto.trainRoute("JR 신쾌속", null)).isNull();
    }

    @Test
    void 고친_날을_복사해도_고른_당일치기_경로는_남는다() {
        ItineraryDay kyoto = ItineraryDay.create(2, LocalDate.of(2026, 12, 8), TripZone.GION, LocalTime.of(9, 30),
                LocalTime.of(20, 12), null, List.of(), List.of());
        kyoto.chooseTransfer(true, "A:x>y");
        kyoto.chooseTransfer(false, "B:y>x");

        ItineraryDay copy = com.example.japantravelplanner.itinerary.service.DayCopies.emptyCopy(kyoto, null, List.of(), List.of());

        assertThat(copy.getGoTransitChoice()).isEqualTo("A:x>y");
        assertThat(copy.getBackTransitChoice()).isEqualTo("B:y>x");
        copy.chooseTransfer(true, " ");
        assertThat(copy.getGoTransitChoice()).isNull();
    }

    @Test
    void 공항_이동_단계에는_경로를_붙이지_않는다() {
        assertThat(ItineraryResponseDto.transfersOf(trip, day(1, LocalTime.of(12, 35)), 3,
                (a, b, c, d) -> { throw new AssertionError("찾지 않아야 한다"); }))
                .allSatisfy(t -> assertThat(t.route()).isNull());
    }

    @Test
    void 공항과_숙소_사이도_경로와_길찾기가_붙는다() {
        // 12-05: 첫날·마지막 날 공항 가는 길이 글자로만 나왔다. 마지막 날 짐을 다른 곳에 맡겼으면 그곳에서 출발
        var gf = new org.locationtech.jts.geom.GeometryFactory(new org.locationtech.jts.geom.PrecisionModel(), 4326);
        Trip tokyo = Trip.builder().arrivalAirport("HND").arrivalFlightTime(LocalTime.of(10, 30))
                .departureAirport("NRT").departureFlightTime(LocalTime.of(19, 0))
                .accommodationLocation(gf.createPoint(new org.locationtech.jts.geom.Coordinate(139.70, 35.69))).build();
        List<double[]> asked = new java.util.ArrayList<>();
        var plan = new com.example.japantravelplanner.itinerary.transit.TransitPlan("羽田空港", null, 200, "新宿", null, 300, List.of());
        ItineraryResponseDto.TransitLookup lookup = (fLat, fLng, tLat, tLng) -> {
            asked.add(new double[]{fLat, fLng, tLat, tLng});
            return java.util.Optional.of(plan);
        };

        var first = ItineraryResponseDto.transfersOf(tokyo, day(1, LocalTime.of(12, 35)), 3, lookup).stream()
                .filter(t -> t.kind().equals("AIRPORT_TO_HOTEL")).findFirst().orElseThrow();
        assertThat(first.route()).isEqualTo(plan);
        assertThat(first.mapsUrl()).contains("travelmode=transit");
        assertThat(asked.get(asked.size() - 1)[2]).isEqualTo(35.69);           // 숙소에 도착

        ItineraryDay last = day(3, LocalTime.of(9, 30));
        last.keepLuggageAt("산노미야역", 34.69, 135.19, 60);
        var leave = ItineraryResponseDto.transfersOf(tokyo, last, 3, lookup).stream()
                .filter(t -> t.kind().equals("HOTEL_TO_AIRPORT")).findFirst().orElseThrow();
        assertThat(leave.route()).isEqualTo(plan);
        assertThat(asked.get(asked.size() - 1)[0]).isEqualTo(34.69);           // 짐 맡긴 곳에서 출발
    }
}

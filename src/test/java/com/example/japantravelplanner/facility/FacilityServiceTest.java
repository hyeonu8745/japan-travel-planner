package com.example.japantravelplanner.facility;

import com.example.japantravelplanner.facility.dto.FacilityDto;
import com.example.japantravelplanner.facility.dto.StaySurroundingsDto;
import com.example.japantravelplanner.facility.entity.Facility;
import com.example.japantravelplanner.facility.entity.FacilityType;
import com.example.japantravelplanner.facility.repository.FacilityRepository;
import com.example.japantravelplanner.facility.service.FacilityService;
import com.example.japantravelplanner.itinerary.service.AccommodationLocator;
import com.example.japantravelplanner.trip.entity.Trip;
import com.example.japantravelplanner.trip.entity.TripStay;
import com.example.japantravelplanner.trip.region.City;
import com.example.japantravelplanner.trip.repository.TripRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.PrecisionModel;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 편의 시설: 주변 찾기, 숙소 주변 요약, 짐 안내 (11-29) */
class FacilityServiceTest {

    private static final GeometryFactory GF = new GeometryFactory(new PrecisionModel(), 4326);
    private static final LocalDate START = LocalDate.of(2026, 12, 7);

    private final FacilityRepository repository = mock(FacilityRepository.class);
    private final TripRepository trips = mock(TripRepository.class);
    private final AccommodationLocator locator = mock(AccommodationLocator.class);
    private final FacilityService service = new FacilityService(repository, trips, locator);

    private static Point point(double lat, double lng) {
        return GF.createPoint(new Coordinate(lng, lat));
    }

    private static Facility facility(long id, FacilityType type, String name, double lat, double lng) {
        return Facility.builder().id(id).osmId("node/" + id).type(type).city(City.OSAKA).nameJa(name)
                .location(point(lat, lng)).fee("yes").build();
    }

    @BeforeEach
    void setUp() {
        when(repository.findNearest(any(FacilityType.class), anyDouble(), anyDouble(), anyDouble(), anyInt())).thenReturn(List.of());
    }

    @Test
    void 주변_찾기는_종류마다_가까운_순이고_같은_가게가_겹치면_하나만() {
        when(repository.findNearest(eq(FacilityType.CONVENIENCE), anyDouble(), anyDouble(), anyDouble(), anyInt())).thenReturn(List.of(
                facility(1, FacilityType.CONVENIENCE, "セブン-イレブン", 34.6626, 135.5021),
                facility(2, FacilityType.CONVENIENCE, "セブン-イレブン", 34.6627, 135.5021),   // 11m 옆 같은 가게
                facility(3, FacilityType.CONVENIENCE, "ファミリーマート", 34.6635, 135.5021)));
        when(repository.findNearest(eq(FacilityType.ATM), anyDouble(), anyDouble(), anyDouble(), anyInt())).thenReturn(List.of(
                facility(4, FacilityType.ATM, "Geldautomat", 34.6625, 135.5030)));

        List<FacilityDto> found = service.near(34.6625, 135.5021, EnumSet.of(FacilityType.ATM, FacilityType.CONVENIENCE), 800, 5);

        assertThat(found).extracting(FacilityDto::name).containsExactly("세븐일레븐", "패밀리마트", null);
        assertThat(found.get(0).distanceMeters()).isEqualTo(11);
        assertThat(found.get(2).typeLabel()).isEqualTo("ATM");
        assertThat(found.get(0).paid()).isTrue();
        assertThat(found.get(0).mapsUrl()).startsWith("https://www.google.com/maps/search/?api=1&query=");
    }

    @Test
    void 주변_찾기_범위_검사() {
        assertThatThrownBy(() -> service.near(34.6, 135.5, EnumSet.noneOf(FacilityType.class), 800, 5)).hasMessageContaining("종류");
        assertThatThrownBy(() -> service.near(34.6, 135.5, EnumSet.of(FacilityType.ATM), 5000, 5)).hasMessageContaining("반경");
        assertThatThrownBy(() -> service.near(34.6, 135.5, EnumSet.of(FacilityType.ATM), 800, 50)).hasMessageContaining("개수");
    }

    @Test
    void 숙소_하나_여행은_첫날과_마지막_날_짐_안내() {
        Trip trip = Trip.builder().id(5L).startDate(START).endDate(START.plusDays(2)).accommodationName("난바 호텔")
                .baseCity(City.OSAKA).region(City.OSAKA.region()).arrivalFlightTime(LocalTime.of(10, 0))
                .dayTripCities(new ArrayList<>()).build();
        when(trips.findByIdAndUserId(5L, 1L)).thenReturn(Optional.of(trip));
        when(locator.locate(trip)).thenReturn(point(34.6625, 135.5021));
        when(repository.countNear(any(FacilityType.class), anyDouble(), anyDouble(), anyDouble())).thenReturn(4L);
        when(repository.findNearest(eq(FacilityType.LOCKER), anyDouble(), anyDouble(), anyDouble(), anyInt())).thenReturn(List.of(
                facility(9, FacilityType.LOCKER, null, 34.6675, 135.5018)));

        StaySurroundingsDto result = service.aroundStays(1L, 5L);

        assertThat(result.attribution()).isEqualTo("© OpenStreetMap contributors");
        assertThat(result.stays()).singleElement().satisfies(s -> {
            assertThat(s.name()).isEqualTo("난바 호텔");
            assertThat(s.groups()).extracting(StaySurroundingsDto.GroupDto::type).containsExactly(FacilityType.CONVENIENCE,
                    FacilityType.ATM, FacilityType.LOCKER, FacilityType.EXCHANGE, FacilityType.INFO);
            assertThat(s.groups().get(2).nearest()).hasSize(1);
        });
        assertThat(result.luggage()).extracting(StaySurroundingsDto.LuggageDayDto::kind).containsExactly("ARRIVAL", "DEPARTURE");
        assertThat(result.luggage().get(0).note()).startsWith("체크인(보통 15시) 전에").doesNotContain("정보가 없어요");
        assertThat(result.luggage().get(1).dayNumber()).isEqualTo(3);
        assertThat(result.luggage().get(1).lockers()).hasSize(1);
    }

    @Test
    void 숙소를_옮기는_날은_앞_숙소와_타는_역_코인로커를_알려준다() {
        Point osaka = point(34.6625, 135.5021), kyoto = point(34.9858, 135.7588);
        List<TripStay> stays = List.of(
                TripStay.builder().name("난바 호텔").city(City.OSAKA).checkIn(START).checkOut(START.plusDays(2))
                        .dayTripCities(new ArrayList<>()).location(osaka).build(),
                TripStay.builder().name("교토역 호텔").city(City.KYOTO).checkIn(START.plusDays(2)).checkOut(START.plusDays(4))
                        .dayTripCities(new ArrayList<>()).location(kyoto).build());
        Trip trip = Trip.builder().id(5L).startDate(START).endDate(START.plusDays(4)).accommodationName("난바 호텔")
                .baseCity(City.OSAKA).region(City.OSAKA.region()).dayTripCities(new ArrayList<>())
                .stays(new ArrayList<>(stays)).build();
        when(trips.findByIdAndUserId(5L, 1L)).thenReturn(Optional.of(trip));
        when(locator.locateStays(trip)).thenReturn(List.of(osaka, kyoto));

        StaySurroundingsDto result = service.aroundStays(1L, 5L);

        assertThat(result.stays()).extracting(StaySurroundingsDto.StayDto::cityLabel).containsExactly("오사카", "교토");
        assertThat(result.luggage()).extracting(StaySurroundingsDto.LuggageDayDto::kind).containsExactly("ARRIVAL", "MOVE", "DEPARTURE");
        StaySurroundingsDto.LuggageDayDto move = result.luggage().get(1);
        assertThat(move.dayNumber()).isEqualTo(3);
        assertThat(move.station().name()).isEqualTo("오사카역");
        assertThat(move.note()).contains("난바 호텔에서 10시에 체크아웃").contains("교토역 호텔에 맡겨요").contains("정보가 없어요");
        assertThat(result.luggage().get(0).note()).startsWith("숙소에 먼저 들러");   // 비행기 시각 모름
    }
}

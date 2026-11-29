package com.example.japantravelplanner.facility.service;

import com.example.japantravelplanner.facility.dto.FacilityDto;
import com.example.japantravelplanner.facility.dto.StaySurroundingsDto;
import com.example.japantravelplanner.facility.dto.StaySurroundingsDto.GroupDto;
import com.example.japantravelplanner.facility.dto.StaySurroundingsDto.LuggageDayDto;
import com.example.japantravelplanner.facility.dto.StaySurroundingsDto.StationDto;
import com.example.japantravelplanner.facility.dto.StaySurroundingsDto.StayDto;
import com.example.japantravelplanner.facility.entity.FacilityType;
import com.example.japantravelplanner.facility.repository.FacilityRepository;
import com.example.japantravelplanner.global.exception.BadRequestException;
import com.example.japantravelplanner.global.util.GeoUtils;
import com.example.japantravelplanner.itinerary.service.AccommodationLocator;
import com.example.japantravelplanner.trip.entity.Trip;
import com.example.japantravelplanner.trip.entity.TripStay;
import com.example.japantravelplanner.trip.region.MoveRoute;
import com.example.japantravelplanner.trip.repository.TripRepository;
import com.example.japantravelplanner.trip.service.TripAccess;
import lombok.RequiredArgsConstructor;
import org.locationtech.jts.geom.Point;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 편의 시설 (11-29, 8단계 E). OpenStreetMap 데이터라 빠진 곳이 있다 (코인로커는 전국 288곳뿐) → 없으면 "큰 역에는 대부분 있어요" 안내.
 * - 위치 주변 찾기 (지도에 표시)
 * - 숙소 주변 요약 (편의점·ATM·코인로커·환전소·관광 안내소)과 첫날·마지막 날·숙소 옮기는 날 짐 안내
 */
@Service
@RequiredArgsConstructor
public class FacilityService {

    public static final String ATTRIBUTION = "© OpenStreetMap contributors";
    /** 숙소 주변 요약에 넣는 종류 (순서 그대로 보여 준다) */
    static final List<FacilityType> STAY_TYPES = List.of(FacilityType.CONVENIENCE, FacilityType.ATM, FacilityType.LOCKER,
            FacilityType.EXCHANGE, FacilityType.INFO);
    static final int COUNT_RADIUS = 500;
    static final int NEAREST_RADIUS = 1000;
    static final int STATION_RADIUS = 500;
    static final int NEAREST_LIMIT = 3;
    static final int MAX_RADIUS = 2000;
    static final int MAX_LIMIT = 20;
    static final String NO_LOCKER = " 근처 코인로커 정보가 없어요. 큰 역 안에는 대부분 있어요.";

    private final FacilityRepository facilityRepository;
    private final TripRepository tripRepository;
    private final AccommodationLocator accommodationLocator;

    /** 위치 주변 편의 시설: 종류마다 가까운 순 */
    @Transactional(readOnly = true)
    public List<FacilityDto> near(double lat, double lng, Set<FacilityType> types, int radius, int limit) {
        if (types == null || types.isEmpty()) throw new BadRequestException("편의 시설 종류를 골라 주세요.");
        if (radius < 50 || radius > MAX_RADIUS) throw new BadRequestException("반경은 50m에서 2,000m 사이로 정해 주세요.");
        if (limit < 1 || limit > MAX_LIMIT) throw new BadRequestException("개수는 1에서 20 사이로 정해 주세요.");
        List<FacilityDto> result = new ArrayList<>();
        for (FacilityType type : FacilityType.values()) {
            if (!types.contains(type)) continue;
            result.addAll(distinct(facilityRepository.findNearest(type, lat, lng, radius, limit * 3), lat, lng, limit));
        }
        return result;
    }

    /** 숙소 주변 요약 + 짐 안내 (숙소 좌표가 아직 없으면 찾아 저장한다) */
    @Transactional
    public StaySurroundingsDto aroundStays(Long userId, Long tripId) {
        Trip trip = TripAccess.owned(tripRepository, userId, tripId);
        List<Place> hotels = hotels(trip);
        List<StayDto> stays = hotels.stream().map(this::stay).toList();
        return new StaySurroundingsDto(stays, luggage(trip, hotels), ATTRIBUTION);
    }

    /** OSM 에 같은 가게가 겹쳐 들어간 경우(같은 이름, 30m 안)는 하나만 */
    static List<FacilityDto> distinct(List<com.example.japantravelplanner.facility.entity.Facility> found,
                                      double lat, double lng, int limit) {
        List<FacilityDto> result = new ArrayList<>();
        for (var f : found) {
            FacilityDto d = FacilityDto.of(f, lat, lng);
            boolean same = result.stream().anyMatch(r -> java.util.Objects.equals(r.name(), d.name())
                    && GeoUtils.distanceMeters(r.lat(), r.lng(), d.lat(), d.lng()) < SAME_PLACE_METERS);
            if (!same) result.add(d);
            if (result.size() >= limit) break;
        }
        return result;
    }

    static final int SAME_PLACE_METERS = 30;

    // ===================== 숙소 =====================

    /** 숙소와 묵는 기간 (좌표를 못 찾으면 lat·lng null) */
    record Place(String name, TripStay stay, LocalDate from, LocalDate to, Double lat, Double lng) {
        boolean located() {
            return lat != null && lng != null;
        }
    }

    private List<Place> hotels(Trip trip) {
        List<Place> places = new ArrayList<>();
        if (trip.hasManyStays()) {
            List<Point> points = accommodationLocator.locateStays(trip);
            for (int i = 0; i < trip.getStays().size(); i++) {
                TripStay s = trip.getStays().get(i);
                Point p = i < points.size() ? points.get(i) : null;
                places.add(new Place(s.getName(), s, s.getCheckIn(), s.getCheckOut(),
                        p == null ? null : GeoUtils.lat(p), p == null ? null : GeoUtils.lng(p)));
            }
        } else {
            Point p = accommodationLocator.locate(trip);
            places.add(new Place(trip.getAccommodationName(), null, trip.getStartDate(), trip.getEndDate(),
                    p == null ? null : GeoUtils.lat(p), p == null ? null : GeoUtils.lng(p)));
        }
        return places;
    }

    private StayDto stay(Place p) {
        var city = p.stay() != null ? p.stay().getCity() : null;
        List<GroupDto> groups = new ArrayList<>();
        if (p.located()) {
            for (FacilityType type : STAY_TYPES) {
                long count = facilityRepository.countNear(type, p.lat(), p.lng(), COUNT_RADIUS);
                List<FacilityDto> nearest = nearest(type, p.lat(), p.lng(), NEAREST_RADIUS);
                groups.add(new GroupDto(type, type.label(), count, nearest));
            }
        }
        return new StayDto(p.name(), city == null ? null : city.name(), city == null ? null : city.label(),
                p.from(), p.to(), p.lat(), p.lng(), groups);
    }

    private List<FacilityDto> nearest(FacilityType type, double lat, double lng, int radius) {
        return distinct(facilityRepository.findNearest(type, lat, lng, radius, NEAREST_LIMIT * 3), lat, lng, NEAREST_LIMIT);
    }

    // ===================== 짐 안내 =====================

    private List<LuggageDayDto> luggage(Trip trip, List<Place> hotels) {
        if (trip.getStartDate() == null || trip.getEndDate() == null || hotels.isEmpty()) return List.of();
        int days = (int) ChronoUnit.DAYS.between(trip.getStartDate(), trip.getEndDate()) + 1;
        List<LuggageDayDto> result = new ArrayList<>();

        Place first = hotels.get(0);
        List<FacilityDto> firstLockers = lockersNear(first);
        result.add(new LuggageDayDto(1, trip.getStartDate(), "ARRIVAL",
                arrivalNote(trip, first) + (firstLockers.isEmpty() ? NO_LOCKER : ""), firstLockers, null, List.of()));

        for (int i = 1; i < hotels.size(); i++) {
            Place from = hotels.get(i - 1), to = hotels.get(i);
            LocalDate date = to.from();
            int dayNumber = (int) ChronoUnit.DAYS.between(trip.getStartDate(), date) + 1;
            Optional<MoveRoute.Leg> leg = from.stay().getCity() == to.stay().getCity() ? Optional.empty()
                    : MoveRoute.between(from.stay().getCity(), to.stay().getCity());
            StationDto station = leg.map(l -> new StationDto(l.from().name(), l.from().lat(), l.from().lng())).orElse(null);
            List<FacilityDto> stationLockers = station == null ? List.of()
                    : nearest(FacilityType.LOCKER, station.lat(), station.lng(), STATION_RADIUS);
            List<FacilityDto> lockers = lockersNear(from);
            String note = from.name() + "에서 10시에 체크아웃하고 짐을 들고 " + (station == null ? "" : station.name() + "에서 ")
                    + "이동해 " + to.name() + "에 맡겨요. 이동 전에 둘러볼 곳이 있으면 역 코인로커에 넣어 두세요."
                    + (lockers.isEmpty() && stationLockers.isEmpty() ? NO_LOCKER : "");
            result.add(new LuggageDayDto(dayNumber, date, "MOVE", note, lockers, station, stationLockers));
        }

        if (days > 1) {
            Place last = hotels.get(hotels.size() - 1);
            List<FacilityDto> lockers = lockersNear(last);
            result.add(new LuggageDayDto(days, trip.getEndDate(), "DEPARTURE",
                    "체크아웃할 때 숙소에 짐을 맡기고, 공항 가기 전에 찾아요. 숙소로 돌아가기 어려우면 공항 가는 역 코인로커에 넣어 두세요. "
                            + "큰 짐이 들어가는 칸은 빨리 차요." + (lockers.isEmpty() ? NO_LOCKER : ""),
                    lockers, null, List.of()));
        }
        return result;
    }

    private List<FacilityDto> lockersNear(Place p) {
        return p.located() ? nearest(FacilityType.LOCKER, p.lat(), p.lng(), NEAREST_RADIUS) : List.of();
    }

    /** 첫날: 체크인(보통 15시) 전에 숙소에 닿으면 짐 먼저 맡기기 */
    static String arrivalNote(Trip trip, Place first) {
        LocalTime flight = trip.getArrivalFlightTime();
        boolean early = flight != null && flight.isBefore(LocalTime.of(13, 0));
        if (early) {
            return "체크인(보통 15시) 전에 숙소에 도착해요. " + first.name()
                    + "에 짐을 먼저 맡기고 관광을 시작하세요. 맡기기 어려우면 가까운 코인로커를 쓰세요.";
        }
        return "숙소에 먼저 들러 짐을 두고 관광을 시작하세요.";
    }
}

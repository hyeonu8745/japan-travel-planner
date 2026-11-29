package com.example.japantravelplanner.itinerary.planner;

import com.example.japantravelplanner.itinerary.travel.TravelPoint;
import com.example.japantravelplanner.itinerary.zone.TripZone;
import com.example.japantravelplanner.trip.entity.TripPreference;
import com.example.japantravelplanner.trip.entity.Interest;
import com.example.japantravelplanner.trip.entity.Trip;
import com.example.japantravelplanner.trip.entity.TripStay;
import com.example.japantravelplanner.trip.region.City;
import com.example.japantravelplanner.trip.region.DayTripRoute;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 직접 짜기 하루 틀 (11-23 사용자 요청, 11-29 구현). 자동 짜기와 같은 규칙으로 하루 시간대를 정한다:
 * 첫날 비행기 도착·마지막 날 출발, 숙소를 옮기는 날 10:00 체크아웃 뒤, 취향의 하루 시작·밤 일정.
 * 당일치기는 따로 고르지 않는다: 그날 넣은 장소가 숙소 도시 밖이고 당일치기 경로가 있으면 서버가 숙소 → 역 → 그 도시 이동을 붙인다.
 */
public final class ManualDays {

    private ManualDays() {
    }

    /** 그날 기본 시간대 (당일치기 전) */
    public static DayWindow window(Trip trip, TripPreference preference, LocalDate date, List<Interest> interests,
                                   boolean nightView) {
        int days = (int) ChronoUnit.DAYS.between(trip.getStartDate(), trip.getEndDate()) + 1;
        int dayNumber = (int) ChronoUnit.DAYS.between(trip.getStartDate(), date) + 1;
        boolean first = dayNumber == 1, last = dayNumber == days;
        int dayStart = trip.tasteOrNone().dayStartOrNormal().minutes();
        Integer flightEnd = AirportPlan.lastDayEnd(trip);
        Optional<TripStay> from = StayDays.movingFrom(trip, date);
        if (from.isPresent()) {
            TripStay to = StayDays.stayOn(trip, date).orElseThrow();
            return DayWindow.of(true, last, null, null, nightView, StayDays.moveArrival(from.get(), to),
                    last ? flightEnd : null, dayStart);
        }
        return DayWindow.of(first, last,
                preference == null ? null : preference.getArrivalTime(),
                preference == null ? null : preference.getDepartureTime(),
                nightView, AirportPlan.firstDayStart(trip), flightEnd, dayStart);
    }

    /** 그날 장소들로 정한 지역·시간대·출발점·안내 */
    public record Frame(TripZone zone, DayWindow window, TravelPoint start, List<String> notes) {
    }

    /** 직접 짜기가 붙이는 안내 (다시 계산할 때 지우고 새로 붙인다) */
    public static boolean isManualNote(String warning) {
        return warning != null && (warning.contains(" 당일치기: 숙소 → ") || warning.startsWith("하루에 여러 도시")
                || warning.startsWith("숙소 도시(") || warning.startsWith("숙소 이동: ")
                || warning.startsWith("숙소 이동 날에 "));
    }

    /**
     * 그날 장소들로 하루 틀을 정한다.
     * - 지역: 첫 장소가 있는 지역 (장소가 없으면 숙소 근처 지역)
     * - 그 지역 도시가 그날 숙소 도시와 다르고 당일치기 경로가 있으면 당일치기 (아침 출발·돌아올 시간만큼 줄인 시간대, 출발점은 그 도시 역)
     * - 경로가 없는 다른 도시면 안내만, 하루에 도시가 여럿이면 안내
     *
     * @param places 그날 장소 위치 (순서대로)
     */
    public static Frame frame(Trip trip, LocalDate date, DayWindow base, List<double[]> places, TravelPoint hotel,
                              java.util.function.BiFunction<Double, Double, Optional<TripZone>> zoneOf) {
        City stayCity = StayDays.cityOn(trip, date);
        TravelPoint stayHotel = StayDays.hotelOn(trip, date, hotel);
        List<String> notes = new ArrayList<>();
        StayDays.movingFrom(trip, date).ifPresent(from ->
                notes.add(StayDays.moveNote(from, StayDays.stayOn(trip, date).orElseThrow())));

        Set<City> cities = new LinkedHashSet<>();
        TripZone zone = null;
        for (double[] p : places) {
            Optional<TripZone> z = zoneOf.apply(p[0], p[1]);
            if (z.isPresent()) {
                if (zone == null) zone = z.get();
                cities.add(z.get().getCity());
            } else {
                City.containing(p[0], p[1]).ifPresent(cities::add);
            }
        }
        if (zone == null) zone = defaultZone(stayCity, stayHotel, zoneOf);
        if (cities.size() > 1) {
            notes.add("하루에 여러 도시가 섞여 있어요 (" + String.join("·", cities.stream().map(City::label).toList())
                    + "). 이동 시간을 확인해 주세요.");
        }

        City dayCity = zone.getCity();
        // 숙소를 옮기는 날 앞 숙소 도시의 장소: 당일치기가 아니라 체크아웃 전후로 앞 도시를 보고 옮긴다
        Optional<TripStay> from = StayDays.movingFrom(trip, date);
        if (from.isPresent() && dayCity != stayCity && dayCity == from.get().getCity()) {
            TripStay to = StayDays.stayOn(trip, date).orElseThrow();
            int move = StayDays.moveArrival(from.get(), to) - StayDays.CHECK_OUT;
            int dayStart = trip.tasteOrNone().dayStartOrNormal().minutes();
            int end = Math.max(dayStart, minutes(base.end()) - move);
            notes.clear();
            notes.add("숙소 이동 날에 " + dayCity.label() + " 장소를 넣었어요: " + from.get().getName()
                    + "에서 10시에 체크아웃하고 짐을 맡기거나 코인로커에 넣은 뒤 둘러보고, " + to.getName()
                    + "까지 가는 시간(약 " + move + "분)을 남겨 두세요.");
            TravelPoint fromHotel = from.get().getLocation() == null ? stayHotel
                    : TravelPoint.of(from.get().getName(), from.get().getLocation());
            return new Frame(zone, DayWindow.between(dayStart, end), fromHotel, notes);
        }
        if (dayCity != stayCity) {
            Optional<DayTripRoute> route = DayTripRoute.between(stayCity, dayCity);
            if (route.isPresent()) {
                DayWindow window = DayTrips.window(base, route.get());
                notes.add(DayTrips.note(stayCity, dayCity, route.get(), window.dinner()));
                return new Frame(zone, window, DayTrips.station(route.get(), dayCity), notes);
            }
            notes.add("숙소 도시(" + stayCity.label() + ")에서 당일치기 경로가 없는 " + dayCity.label()
                    + "의 장소예요. 오가는 시간을 확인해 주세요.");
        }
        return new Frame(zone, base, stayHotel, notes);
    }

    private static int minutes(java.time.LocalTime t) {
        return t.getHour() * 60 + t.getMinute();
    }

    /** 숙소 근처 지역 (없으면 그 도시 첫 지역) */
    public static TripZone defaultZone(City city, TravelPoint hotel,
                                       java.util.function.BiFunction<Double, Double, Optional<TripZone>> zoneOf) {
        if (hotel != null) {
            Optional<TripZone> z = zoneOf.apply(hotel.lat(), hotel.lng()).filter(t -> t.getCity() == city);
            if (z.isPresent()) return z.get();
        }
        return TripZone.inCity(city).get(0);
    }
}

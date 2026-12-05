package com.example.japantravelplanner.itinerary.service;

import com.example.japantravelplanner.itinerary.candidate.OnsenDays;

import com.example.japantravelplanner.attraction.repository.AttractionRepository;
import com.example.japantravelplanner.itinerary.candidate.AttractionScorer;
import com.example.japantravelplanner.global.util.GeoUtils;
import com.example.japantravelplanner.itinerary.candidate.BrandKey;
import com.example.japantravelplanner.itinerary.candidate.DayZone;
import com.example.japantravelplanner.itinerary.candidate.DayZonePlanner;
import com.example.japantravelplanner.itinerary.candidate.FullDayParks;
import com.example.japantravelplanner.itinerary.candidate.NightSpotPlanner;
import com.example.japantravelplanner.itinerary.candidate.ScoredAttraction;
import com.example.japantravelplanner.itinerary.candidate.SeasonalClosures;
import com.example.japantravelplanner.itinerary.candidate.Wish;
import com.example.japantravelplanner.itinerary.meal.FoodFilter;
import com.example.japantravelplanner.itinerary.meal.FoodFilterResolver;
import com.example.japantravelplanner.itinerary.meal.MealBudget;
import com.example.japantravelplanner.itinerary.meal.MealBudgetCalculator;
import com.example.japantravelplanner.itinerary.planner.*;
import com.example.japantravelplanner.itinerary.travel.TravelPoint;
import com.example.japantravelplanner.itinerary.travel.TravelProperties;
import com.example.japantravelplanner.trip.entity.Interest;
import com.example.japantravelplanner.trip.entity.PreferenceConstraint;
import com.example.japantravelplanner.trip.entity.TransportMode;
import com.example.japantravelplanner.trip.entity.Trip;
import com.example.japantravelplanner.trip.entity.TripPreference;
import com.example.japantravelplanner.trip.region.City;
import com.example.japantravelplanner.trip.region.DayTripRoute;
import lombok.RequiredArgsConstructor;
import org.locationtech.jts.geom.Point;
import org.springframework.stereotype.Component;

import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 일정을 계산하는 파이프라인 전체: 지역 배정 → 관광지 후보 → 야경 장소(여행 전체) → 순서(TSP) → 점심·저녁 → 시각.
 * AI 호출과 DB 저장은 하지 않는다. (일정 생성 Service와 확인용 API가 함께 쓴다)
 * 호출하는 쪽의 트랜잭션 안에서 불러야 한다 (여행·취향의 지연 로딩 컬렉션을 읽는다).
 */
@Component
@RequiredArgsConstructor
@lombok.extern.slf4j.Slf4j
public class ItineraryPlanner {

    private static final double DEFAULT_FOOD_RATIO = 0.4;

    private final AttractionRepository attractionRepository;
    private final AttractionScorer scorer;
    private final DayZonePlanner dayZonePlanner;
    private final RouteOptimizer routeOptimizer;
    private final MealPlanner mealPlanner;
    private final DayScheduler dayScheduler;
    private final CafePlanner cafePlanner;
    private final MealBudgetCalculator mealBudgetCalculator;
    private final FoodFilterResolver foodFilterResolver;
    private final TravelProperties travelProperties;

    /**
     * @param days    날짜별 시각표 (빠진 장소와 안내 포함)
     * @param windows days와 같은 순서의 하루 가능 시간대
     */
    public record Result(TravelOptions options, boolean nightView, MealBudget budget,
                         List<ScheduledDay> days, List<DayWindow> windows) {
    }

    /** 저녁 뒤 야경을 넣는지: 취향 "밤 일정"을 골랐으면 그것, 아니면 관심사 야경 (11-29) */
    public static boolean nightViewOf(Trip trip, List<Interest> interests) {
        Boolean nightOut = trip.tasteOrNone().getNightOut();
        return nightOut != null ? nightOut : interests.contains(Interest.NIGHT_VIEW);
    }

    /** 계산 기록(trace) 없이 일정 계산 */
    public Result plan(Trip trip, TripPreference preference, Point hotel) {
        return plan(trip, preference, hotel, null);
    }

    /** @param krwPerYen 이번 생성에 쓸 환율 (null이면 설정 고정값) */
    public Result plan(Trip trip, TripPreference preference, Point hotel, Double krwPerYen) {
        return plan(trip, preference, hotel, krwPerYen, null, null);
    }

    /** 숙소를 옮기지 않는 하루의 끝 제한 없음 (숙소를 옮기기 전 마지막 날은 비행기 시각이 없다) */
    static final int NO_END_LIMIT = 24 * 60;

    /**
     * 숙소 여러 곳 (11-29): 숙소마다 짧은 여행처럼 계산해서 이어 붙인다.
     * - 숙소 i 의 날 = 체크인 날(옮기는 날) ~ 체크아웃 전날 (첫 숙소는 여행 시작일부터, 마지막 숙소는 종료일까지)
     * - 옮기는 날은 10:00 체크아웃 → 이동 → 짐 맡기기 뒤에 시작 (StayDays.moveArrival), 그날 안내 한 줄
     * - 앞 숙소에서 들어간 관광지·식당은 뒤 숙소 계산에서 뺀다 (오사카 숙소 교토 당일치기 + 교토 숙소에서 같은 곳이 또 나오지 않게)
     * - 도착 공항은 첫 숙소, 출발 공항은 마지막 숙소. 당일치기 도시는 숙소마다. 예산은 날 수로 나눈다
     *
     * @param hotels 숙소마다 좌표 (trip.getStays() 와 같은 순서)
     */
    public Result planStays(Trip trip, TripPreference preference, List<Point> hotels, Double krwPerYen) {
        List<com.example.japantravelplanner.trip.entity.TripStay> stays = trip.getStays();
        int totalDays = daysOf(trip);
        Set<Long> usedAttractions = new HashSet<>();
        Set<Long> usedRestaurants = new HashSet<>();
        List<ScheduledDay> days = new ArrayList<>();
        List<DayWindow> windows = new ArrayList<>();
        Result first = null;
        int offset = 0;
        for (int i = 0; i < stays.size(); i++) {
            var stay = stays.get(i);
            boolean isFirst = i == 0, isLast = i == stays.size() - 1;
            java.time.LocalDate from = isFirst ? trip.getStartDate() : stay.getCheckIn();
            java.time.LocalDate to = isLast ? trip.getEndDate() : stay.getCheckOut().minusDays(1);
            if (to.isBefore(from)) continue;
            Trip segment = segment(trip, stay, hotels.get(i), from, to, isFirst, isLast, usedAttractions, usedRestaurants, totalDays);
            Integer start = isFirst ? null : com.example.japantravelplanner.itinerary.planner.StayDays.moveArrival(stays.get(i - 1), stay);
            Integer end = isLast ? null : NO_END_LIMIT;
            Result r = plan(segment, preference, hotels.get(i), krwPerYen, start, end);
            if (first == null) first = r;
            for (int d = 0; d < r.days().size(); d++) {
                ScheduledDay day = r.days().get(d);
                List<String> warnings = new ArrayList<>(day.warnings());
                if (!isFirst && d == 0) {
                    warnings.add(0, com.example.japantravelplanner.itinerary.planner.StayDays.moveNote(stays.get(i - 1), stay));
                }
                days.add(new ScheduledDay(day.dayNumber() + offset, day.date(), day.zone(), day.stops(), day.dropped(),
                        List.copyOf(warnings)));
                for (ScheduledStop stop : day.stops()) {
                    if (stop.attraction() != null) usedAttractions.add(stop.attraction().attraction().getId());
                    if (stop.meal() != null && stop.meal().found()) usedRestaurants.add(stop.meal().chosen().restaurant().getId());
                }
            }
            windows.addAll(r.windows());
            offset += r.days().size();
            log.info("[Itinerary] 숙소 {}/{} {} {}~{} → {}일", i + 1, stays.size(), stay.getCity(), from, to, r.days().size());
        }
        if (first == null) throw new IllegalStateException("숙소 일정이 비어 있습니다.");
        return new Result(first.options(), first.nightView(), first.budget(), days, windows);
    }

    /** 숙소 하나 구간을 숙소 하나 여행처럼 (저장하지 않는 복사본) */
    static Trip segment(Trip trip, com.example.japantravelplanner.trip.entity.TripStay stay, Point hotel,
                        java.time.LocalDate from, java.time.LocalDate to, boolean isFirst, boolean isLast,
                        Set<Long> usedAttractions, Set<Long> usedRestaurants, int totalDays) {
        int segDays = (int) java.time.temporal.ChronoUnit.DAYS.between(from, to) + 1;
        Set<Long> excluded = new HashSet<>(trip.excludedRestaurants());
        excluded.addAll(usedRestaurants);
        var taste = trip.tasteOrNone();
        Set<Long> visited = new java.util.LinkedHashSet<>(taste.visitedIds());
        visited.addAll(usedAttractions);
        Trip.TripBuilder b = trip.toBuilder()
                .startDate(from).endDate(to)
                .budget(trip.getBudget() == null ? null : (int) Math.round(trip.getBudget() * (double) segDays / totalDays))
                .accommodationName(stay.getName())
                .accommodationAddress(stay.getAddress() == null ? stay.getName() : stay.getAddress())
                .accommodationLocation(hotel)
                .baseCity(stay.getCity()).region(stay.getCity().region())
                .dayTripCities(new ArrayList<>(stay.getDayTripCities()))
                .stays(new ArrayList<>())
                .interests(trip.getInterests() == null ? new ArrayList<>() : new ArrayList<>(trip.getInterests()))
                .excludedRestaurantIds(excluded)
                // 다녀온 곳 칸은 길이 제한이 있어 앞 숙소에서 쓴 곳은 그대로 이어 붙인다 (저장하지 않는 복사본)
                .taste(taste.toBuilder().visited(visited.isEmpty() ? null : visited.stream().map(String::valueOf)
                        .collect(java.util.stream.Collectors.joining(","))).build());
        if (!isFirst) b.arrivalAirport(null).arrivalFlightTime(null);
        if (!isLast) b.departureAirport(null).departureFlightTime(null);
        return b.build();
    }

    /**
     * @param firstStart 첫날 시작 시각(분)을 정해서 줄 때 (숙소를 옮기는 날). null 이면 비행기·대화 도착 시각
     * @param lastEnd    마지막 날 끝 시각(분)을 정해서 줄 때 (다음 숙소로 옮기기 전 날). null 이면 비행기·대화 출발 시각
     */
    Result plan(Trip trip, TripPreference preference, Point hotel, Double krwPerYen, Integer firstStart, Integer lastEnd) {
        List<PreferenceConstraint> constraints = constraintsOf(preference);
        List<Interest> interests = interestsOf(trip);
        boolean nightView = nightViewOf(trip, interests);
        int days = daysOf(trip);

        TravelOptions options = TravelOptions.of(trip, constraints, travelProperties);
        TravelPoint hotelPoint = TravelPoint.of(trip.getAccommodationName(), hotel);

        double foodRatio = preference == null ? DEFAULT_FOOD_RATIO : preference.getFoodBudgetRatio();
        MealBudget budget = krwPerYen == null
                ? mealBudgetCalculator.calculate(trip.getBudget(), trip.getTravelers(), days, foodRatio)
                : mealBudgetCalculator.calculate(trip.getBudget(), trip.getTravelers(), days, foodRatio, krwPerYen);
        FoodFilter filter = foodFilterResolver.resolveFor(constraints, trip);
        MealHistory history = new MealHistory(trip.excludedRestaurants());   // 사용자가 바꾼 식당은 다시 넣지 않는다

        Zones planned = planZones(trip, constraints, hotel, options.compact(), lastEnd != null);
        List<DayZone> zones = planned.days();
        // 비행기 시각이 있으면 공항 이동까지 계산. 숙소를 옮기는 구간은 정해서 준 시각 (11-29)
        Integer flightStart = firstStart != null ? firstStart : AirportPlan.firstDayStart(trip);
        Integer flightEnd = lastEnd != null ? lastEnd : AirportPlan.lastDayEnd(trip);
        List<DayWindow> windows = new ArrayList<>();
        for (DayZone day : zones) {
            DayWindow window = DayWindow.of(day.dayNumber() == 1, day.dayNumber() == days,
                    preference == null ? null : preference.getArrivalTime(),
                    preference == null ? null : preference.getDepartureTime(),
                    nightView, flightStart, flightEnd, trip.tasteOrNone().dayStartOrNormal().minutes());
            // 당일치기 날: 아침에 숙소를 나서 이동한 만큼 늦게 시작하고, 돌아올 시간만큼 일찍 끝낸다
            DayWindow dayTripWindow = window;
            window = DayTrips.routeOf(trip, day.zone()).map(r -> DayTrips.window(dayTripWindow, r)).orElse(window);
            windows.add(window);
        }

        // 야경 장소는 날짜마다 따로 고르지 않고 여행 전체를 보고 나눈다 (전망대만 반복되지 않게)
        // 당일치기 날은 돌아올 시간 때문에 야경을 넣지 않는다 (그날은 야경 배정에서 뺀다)
        List<DayWindow> nightWindows = new ArrayList<>();
        for (int i = 0; i < zones.size(); i++) {
            nightWindows.add(DayTrips.routeOf(trip, zones.get(i).zone()).isPresent()
                    ? new DayWindow(null, null, false, false) : windows.get(i));
        }
        Map<Integer, ScoredAttraction> nights = nightView ? NightSpotPlanner.assign(zones, planned.scored(), nightWindows) : Map.of();
        Set<Long> nightIds = new HashSet<>();
        nights.values().forEach(n -> nightIds.add(n.attraction().getId()));

        List<ScheduledDay> scheduledDays = new ArrayList<>();
        Set<Long> usedIds = new HashSet<>();      // 앞 날짜에 실제로 들어간 관광지
        Set<String> usedBrands = new HashSet<>(); // 그 관광지의 가게 이름 (다른 지점도 빼려고, BrandKey)
        for (int i = 0; i < zones.size(); i++) {
            // 앞 날짜에 이미 들어간 관광지는 후보에서 뺀다.
            // (하루 두 지역이라 어떤 날의 예비 후보(이웃 지역)가 다른 날의 후보와 겹칠 수 있다)
            DayZone day = withoutUsed(zones.get(i), usedIds, usedBrands);
            DayWindow window = windows.get(i);
            // 하루를 쓰는 테마파크(USJ 등)가 그날 방문 후보에 있으면 그날은 그곳만, 점심은 파크 안에서
            day = FullDayParks.shape(day, trip.getTravelPace().attractionsPerDay(), window, days);
            boolean parkDay = FullDayParks.isParkDay(day);
            if (parkDay) {
                window = new DayWindow(window.start(), window.end(), false, window.dinner());
                windows.set(i, window);
            }
            // 당일치기 날은 그 도시 도착역에서 시작해서 도착역으로 돌아온다
            TravelPoint start = DayTrips.startPoint(trip, day.zone(), hotelPoint);
            var dayTrip = DayTrips.routeOf(trip, day.zone());
            // 하루 관광지 수는 여행 속도의 수 (야경 포함), 당일치기 날은 2~3곳. 저녁 전 빈 시간을 관광지로 채우지 않는다 (11-22)
            int limit = dayTrip.isPresent() ? trip.getTravelPace().dayTripAttractions() : trip.getTravelPace().attractionsPerDay();
            // 하루를 쓰는 테마파크 날은 야경을 넣지 않는다 (11-29: USJ 7시간 뒤 사키시마 전망대까지 들어갔다)
            ScoredAttraction night = parkDay ? null : nights.get(day.dayNumber());
            // 온천 도시(유후인·벳푸·하코네) 날은 당일 온천 하나 (11-29)
            if (!parkDay) day = OnsenDays.shape(day, limit - (night == null ? 0 : 1), planned.scored(), usedIds);
            DayRoute route = routeOptimizer.optimize(day, start, trip.getTravelPace(), options,
                    night, nightIds, limit, false);
            DayMeals meals = mealPlanner.plan(route, start, window, budget, filter, history);
            ScheduledDay scheduled = dayScheduler.schedule(route, meals, window, start, options,
                    trip.getTravelPace().getStayMultiplier());
            // 당일치기 날 관광이 일찍 끝나 저녁까지 한참 기다리면 그 도시 저녁은 빼고 돌아간다
            if (dayTrip.isPresent() && window.dinner() && DayTrips.longDinnerWait(scheduled)) {
                window = new DayWindow(window.start(), window.end(), window.lunch(), false);
                windows.set(i, window);
                meals = new DayMeals(meals.lunch(), null);   // 점심은 그대로 (다시 찾으면 같은 가게가 '이미 쓴 곳'이 된다)
                scheduled = dayScheduler.schedule(route, meals, window, start, options,
                        trip.getTravelPace().getStayMultiplier());
            }
            // 섬에서 나와 늦은 점심을 먹는 날(미야지마)은 점심 장소 근처 시내 관광지로 저녁 전 빈 시간을 채운다 (11-29 사용자 결정)
            if (DayScheduler.isLateLunch(route, meals)) {
                List<ScoredAttraction> extra = lateLunchSpares(planned.scored(), meals.lunch(), day.date(),
                        usedIds, usedBrands, nightIds, laterPicks(zones, i, limit));
                if (!extra.isEmpty()) {
                    route = new DayRoute(route.day(), route.morning(), route.afternoon(), route.night(), extra,
                            route.legs(), route.endLeg(), route.travelMinutes());
                    scheduled = dayScheduler.schedule(route, meals, window, start, options,
                            trip.getTravelPace().getStayMultiplier());
                }
            }
            // 오후 쉬는 시간 카페 한 곳 (시간이 남는 날만, 같은 가게는 여행 전체에서 한 번)
            if (trip.tasteOrNone().cafeBreakOn()) {   // 취향에서 카페를 끄면 넣지 않는다 (11-29)
                scheduled = cafePlanner.addBreak(scheduled, window, start, options, filter, history.usedIds());
            }
            if (parkDay) scheduled = withNote(scheduled, FullDayParks.NOTE);
            if (dayTrip.isPresent()) {
                scheduled = withNote(scheduled, DayTrips.note(trip.getBaseCity(), day.zone().getCity(), dayTrip.get(), window.dinner()));
            }
            if (i == 0) {
                for (String skipped : planned.assignment().skipped()) scheduled = withNote(scheduled, skipped);
            }
            for (String note : reservationNotes(scheduled)) scheduled = withNote(scheduled, note);
            scheduled.stops().stream().filter(stop -> stop.type() == StopType.CAFE)
                    .forEach(stop -> history.recordUsedOnly(stop.meal().chosen().restaurant().getId()));
            scheduled.stops().stream().filter(stop -> stop.attraction() != null)
                    .forEach(stop -> {
                        usedIds.add(stop.attraction().attraction().getId());
                        usedBrands.add(BrandKey.of(stop.attraction().attraction().getName()));
                    });
            scheduledDays.add(scheduled);
        }
        return new Result(options, nightView, budget, scheduledDays, windows);
    }

    /**
     * 예약이 필요한·권장되는 관광지 안내 (11-29, 7·8단계 B). 예: "妙立寺(忍者寺)은(는) 예약이 필요해요: 필수 (전화 예약만 가능, 1개월 전부터)"
     */
    static List<String> reservationNotes(ScheduledDay day) {
        List<String> notes = new ArrayList<>();
        for (ScheduledStop stop : day.stops()) {
            if (stop.attraction() == null) continue;
            var a = stop.attraction().attraction();
            var info = com.example.japantravelplanner.attraction.info.VisitInfo.of(a);
            if (info == null || info.reservationLevel() == null) continue;
            String name = a.getNameKo() != null && !a.getNameKo().isBlank() ? a.getNameKo() : a.getName();
            switch (info.reservationLevel()) {
                case com.example.japantravelplanner.attraction.info.VisitInfo.REQUIRED ->
                        notes.add(name + "은(는) 예약이 필요해요: " + info.reservation());
                case com.example.japantravelplanner.attraction.info.VisitInfo.RECOMMENDED ->
                        notes.add(name + "은(는) 미리 예매하는 게 좋아요: " + info.reservation());
                default -> { }
            }
        }
        return notes;
    }

    /** 늦은 점심 뒤 빈 시간을 채울 시내 후보를 찾는 반경 (점심 식당에서) */
    static final double LATE_LUNCH_SPARE_METERS = 2000;
    static final int LATE_LUNCH_SPARES = 3;

    /**
     * 늦은 점심 뒤에 넣을 예비 관광지: 점심 식당 2km 안, 칸 채우기 최소 점수 이상(또는 꼭 가는 곳), 그날 닫지 않는 곳,
     * 앞 날짜에 들어간 곳·야경 장소·뒤 날짜에 들어갈 곳은 빼고 점수순 3곳
     */
    static List<ScoredAttraction> lateLunchSpares(List<ScoredAttraction> scored, PlannedMeal lunch, java.time.LocalDate date,
                                                  Set<Long> usedIds, Set<String> usedBrands, Set<Long> nightIds,
                                                  Set<Long> laterPicks) {
        var location = lunch.chosen().restaurant().getLocation();
        if (location == null) return List.of();
        double lat = location.getY(), lng = location.getX();
        return scored.stream()
                .filter(c -> GeoUtils.distanceMeters(lat, lng, c.lat(), c.lng()) <= LATE_LUNCH_SPARE_METERS)
                .filter(c -> Boolean.TRUE.equals(c.attraction().getMustSee()) || c.score() >= MIN_FILL_SCORE)
                .filter(c -> !FullDayParks.isFullDay(c.attraction()))
                .filter(c -> !SeasonalClosures.closedOn(c.attraction(), date))
                .filter(c -> !usedIds.contains(c.attraction().getId()) && !nightIds.contains(c.attraction().getId())
                        && !laterPicks.contains(c.attraction().getId()))
                .filter(c -> !usedBrands.contains(BrandKey.of(c.attraction().getName())))
                .sorted(java.util.Comparator.comparingDouble(ScoredAttraction::score).reversed())
                .limit(LATE_LUNCH_SPARES)
                .toList();
    }

    /** 뒤 날짜에 들어갈 가능성이 높은 곳 (그날 후보 앞쪽 limit 곳). 늦은 점심 날이 뒤 날짜의 대표 명소를 가져가지 않게 */
    static Set<Long> laterPicks(List<DayZone> zones, int today, int limit) {
        Set<Long> ids = new HashSet<>();
        for (int j = today + 1; j < zones.size(); j++) {
            zones.get(j).candidates().stream().limit(limit).forEach(c -> ids.add(c.attraction().getId()));
        }
        return ids;
    }

    /** 그날 안내 문장을 하나 더 붙인다 */
    static ScheduledDay withNote(ScheduledDay day, String note) {
        List<String> warnings = new ArrayList<>(day.warnings());
        warnings.add(note);
        return new ScheduledDay(day.dayNumber(), day.date(), day.zone(), day.stops(), day.dropped(), List.copyOf(warnings));
    }

    /**
     * 칸을 채우는 최소 점수 (11-29). 꼭 가는 곳이 아니고 이보다 낮으면 하루 관광지 수를 채우려고 넣지 않고 빈 시간으로 둔다
     * (히로시마 도쇼구·시라카미 신사, 후쿠오카 솔라리아 플라자처럼 그 지역에 좋은 후보가 모자랄 때 들어가던 곳)
     */
    static final double MIN_FILL_SCORE = 4.5;

    /** 앞 날짜에 들어간 관광지, 같은 가게의 다른 지점(忍者体験カフェ原宿 ↔ 浅草), 그날 문을 닫는 곳, 약한 후보를 후보에서 뺀다 */
    static DayZone withoutUsed(DayZone day, Set<Long> usedIds, Set<String> usedBrands) {
        List<ScoredAttraction> open = day.candidates().stream()
                        .filter(c -> !SeasonalClosures.closedOn(c.attraction(), day.date()))   // 그날 닫는 곳 (11-22)
                        .filter(c -> !usedIds.contains(c.attraction().getId()))
                        .filter(c -> !usedBrands.contains(BrandKey.of(c.attraction().getName())))
                        .toList();
        List<ScoredAttraction> kept = open.stream()
                        .filter(c -> Boolean.TRUE.equals(c.attraction().getMustSee()) || c.score() >= MIN_FILL_SCORE)
                        .toList();
        // 점수 기준을 넘는 곳이 하나도 없으면 기준 아래도 둔다 (12-05 동선 점검: 마지막 날 숙소 근처 백화점·작은 도시의 남은 곳이
        // 모두 4.5 아래라 하루가 통째로 비었다. 빈 날보다 덜 유명한 곳이라도 있는 게 낫다)
        if (kept.isEmpty()) kept = open;
        if (kept.size() == day.candidates().size()) return day;   // 뺄 것이 없으면 그대로
        return new DayZone(day.dayNumber(), day.date(), day.zone(), kept, day.partner());
    }

    /**
     * 날짜별 지역과 관광지 후보
     * @param scored     모든 날의 후보 도시(숙소 도시 + 당일치기 도시) 관광지 점수 (야경 배정용)
     * @param assignment 당일치기 날 배정 (넣지 못한 도시 안내 포함)
     */
    record Zones(List<DayZone> days, List<ScoredAttraction> scored, DayTrips.Assignment assignment) {
    }

    /** 날짜별 지역과 관광지 후보 (②③ 단계) */
    public List<DayZone> planZones(Trip trip, List<PreferenceConstraint> constraints, Point hotel) {
        boolean compact = TravelOptions.of(trip, constraints, travelProperties).compact();
        return planZones(trip, constraints, hotel, compact, false).days();
    }

    /**
     * 날짜별 지역과 지역마다 관광지 후보.
     * 숙소 도시 날은 지금까지처럼 한 번에 배정하고(첫날·마지막 날 숙소 근처 규칙 그대로),
     * 당일치기 날은 그 도시 관광지로 하루짜리 배정을 따로 해서 그 날 번호에 끼운다 (도착역을 숙소처럼 본다)
     */
    /** @param lastDayFree 마지막 날이 떠나는 날이 아님 (다음 숙소로 옮기기 전 날, 11-29) → 당일치기를 넣을 수 있다 */
    private Zones planZones(Trip trip, List<PreferenceConstraint> constraints, Point hotel, boolean compact, boolean lastDayFree) {
        List<com.example.japantravelplanner.attraction.entity.Attraction> all = attractionRepository.findAll();
        List<Interest> interests = interestsOf(trip);
        java.util.Set<Wish> wishes = Wish.from(constraints);
        // 취향 대화에서 이름으로 말한 곳 (12-05: 후시미 이나리·지브리 파크를 말했는데 니조성·레고랜드가 들어갔다)
        com.example.japantravelplanner.itinerary.candidate.WantedPlaces wanted =
                com.example.japantravelplanner.itinerary.candidate.WantedPlaces.from(constraints);
        List<ScoredAttraction> scored = scorer.score(all, interests, wishes, trip.getBaseCity(), trip.tasteOrNone(), wanted);
        int days = daysOf(trip);
        int perDay = trip.getTravelPace().attractionsPerDay();
        double range = dayZonePlanner.rangeMeters(compact, trip.getTransportMode() == TransportMode.RENTAL_CAR);

        DayTrips.Assignment assignment = DayTrips.assign(trip, days, lastDayFree);
        Map<City, List<ScoredAttraction>> byCity = new java.util.EnumMap<>(City.class);
        for (City city : assignment.byDay().values()) {
            byCity.put(city, scorer.score(all, interests, wishes, city, trip.tasteOrNone(), wanted));
        }

        // 숙소 도시로 도는 날의 실제 날짜 (당일치기 날을 뺀 날): 그날 닫는 관광지를 날짜로 판단한다 (11-29)
        List<java.time.LocalDate> baseDates = new ArrayList<>();
        for (int d = 1; d <= days; d++) {
            if (!assignment.byDay().containsKey(d)) baseDates.add(trip.getStartDate().plusDays(d - 1));
        }
        List<DayZone> base = dayZonePlanner.plan(scored, baseDates, perDay,
                interests, constraints, hotel.getY(), hotel.getX(), compact, range,
                trip.departureAirportInfo().isPresent());   // 비행기로 떠나는 마지막 날은 숙소 근처 쇼핑

        List<DayZone> result = new ArrayList<>();
        List<ScoredAttraction> allScored = new ArrayList<>(scored);
        int next = 0;
        for (int d = 1; d <= days; d++) {
            java.time.LocalDate date = trip.getStartDate().plusDays(d - 1);
            City city = assignment.byDay().get(d);
            List<ScoredAttraction> cityScored = city == null ? List.of() : byCity.get(city);
            DayZone zone;
            if (city == null || cityScored.isEmpty()) {
                zone = next < base.size() ? base.get(next++) : null;
            } else {
                TravelPoint station = DayTrips.station(DayTripRoute.between(trip.getBaseCity(), city).orElseThrow(), city);
                zone = dayZonePlanner.plan(cityScored, date, 1, perDay, interests, constraints,
                        station.lat(), station.lng(), compact, range, false).get(0);
                allScored.addAll(cityScored);
            }
            if (zone == null) continue;   // 당일치기 도시에 관광지가 없어 숙소 도시 날이 모자란 경우 (데이터상 없음)
            result.add(new DayZone(d, date, zone.zone(), zone.candidates(), zone.partner()));
        }
        return new Zones(result, allScored, assignment);
    }

    /** 취향 정리본의 조건 (없으면 빈 목록) */
    public static List<PreferenceConstraint> constraintsOf(TripPreference preference) {
        return preference == null ? List.of() : preference.getConstraints();
    }

    /** 여행 관심사 (없으면 빈 목록) */
    public static List<Interest> interestsOf(Trip trip) {
        return trip.getInterests() == null ? List.of() : trip.getInterests();
    }

    /** 여행 날 수 */
    public static int daysOf(Trip trip) {
        return (int) ChronoUnit.DAYS.between(trip.getStartDate(), trip.getEndDate()) + 1;
    }
}

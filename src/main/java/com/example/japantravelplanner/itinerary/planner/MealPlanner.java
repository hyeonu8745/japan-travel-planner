package com.example.japantravelplanner.itinerary.planner;

import com.example.japantravelplanner.global.util.GeoUtils;
import com.example.japantravelplanner.itinerary.candidate.ScoredAttraction;
import com.example.japantravelplanner.itinerary.meal.*;
import com.example.japantravelplanner.itinerary.travel.TravelPoint;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import java.time.LocalDate;
import java.time.LocalTime;

/**
 * 정해진 관광지 순서 사이에 점심·저녁 식당을 넣는다.
 * - 점심: 오전 마지막 관광지와 오후 첫 관광지의 중간 지점 근처
 * - 저녁: 오후 마지막 관광지 근처. 저녁 후 야경 장소가 있으면 그곳과의 중간 지점
 * - 같은 묶음(라멘류 등)이 이미 나왔으면 점수를 깎아서 다른 음식이 위로 (여행 전체 기준)
 * - 바로 앞 끼니와 장르가 겹치면 다음 후보 (라멘 → 라멘 방지)
 * - 여행 전체에서 같은 식당은 한 번만
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MealPlanner {

    static final int SEARCH_LIMIT = 15;     // 감점·장르 겹침으로 순위가 바뀔 때 넘겨볼 여유
    static final int ALTERNATIVES = 2;

    private final RestaurantFinder restaurantFinder;
    private final MealProperties props;

    /** 그날 점심·저녁을 고른다 (시간대에 없는 끼니는 null, 그날 정기 휴일인 식당은 빼고) */
    public DayMeals plan(DayRoute route, TravelPoint hotel, DayWindow window,
                         MealBudget budget, FoodFilter filter, MealHistory history) {
        LocalDate date = route.day().date();   // 그날이 정기 휴일인 식당은 고르지 않는다
        PlannedMeal lunch = window.lunch()
                ? pick(Meal.LUNCH, lunchAnchor(route, hotel, window), budget, filter, history, date)
                : null;
        // 점심 위치 근처(3km 안)에 식당이 없으면 그날 다른 관광지 근처에서 (점심 위치에서 가까운 곳부터).
        // 11-29: 교토 료안지·금각사 사이 3km 안에 식당 데이터가 없어 점심이 통째로 빠졌다
        if (lunch != null && !lunch.found()) {
            lunch = lunchNearOtherStops(route, lunch, budget, filter, history, date);
        }
        // 그래도 없으면 숙소 근처에서 (관광을 마치고 나와서 늦은 점심, DayScheduler 가 순서를 바꾼다).
        // 11-29: 미야지마는 섬·미야지마구치 모두 식당 데이터가 없다
        if (lunch != null && !lunch.found() && hotel != null
                && GeoUtils.distanceMeters(lunch.anchor().lat(), lunch.anchor().lng(), hotel.lat(), hotel.lng()) > HOTEL_FALLBACK_METERS) {
            PlannedMeal nearHotel = pick(Meal.LUNCH, hotel, budget, filter, history, date);
            if (nearHotel.found()) lunch = nearHotel;
        }
        PlannedMeal dinner = window.dinner()
                ? pick(Meal.DINNER, dinnerAnchor(route, hotel), budget, filter, history, date)
                : null;
        // 저녁 위치 근처(3km 안)에 식당이 없으면 숙소 근처에서 (11-18: 고베 마야산 전망대에서 끝난 날).
        // 저녁 위치가 숙소에서 3km 안이면 숙소 근처도 이미 찾아본 셈이라 다시 찾지 않는다
        if (dinner != null && !dinner.found() && hotel != null
                && GeoUtils.distanceMeters(dinner.anchor().lat(), dinner.anchor().lng(), hotel.lat(), hotel.lng()) > HOTEL_FALLBACK_METERS) {
            PlannedMeal nearHotel = pick(Meal.DINNER, hotel, budget, filter, history, date);
            if (nearHotel.found()) dinner = nearHotel;
        }

        log.info("[Meal] DAY{} 점심 {} / 저녁 {}", route.day().dayNumber(), label(lunch), label(dinner));
        return new DayMeals(lunch, dinner);
    }

    /** 그날 관광지들 근처에서 점심을 다시 찾는다. 처음 위치와 3km 안인 곳은 이미 찾아본 셈이라 건너뛴다 */
    private PlannedMeal lunchNearOtherStops(DayRoute route, PlannedMeal notFound, MealBudget budget,
                                            FoodFilter filter, MealHistory history, LocalDate date) {
        TravelPoint anchor = notFound.anchor();
        List<ScoredAttraction> stops = new ArrayList<>(route.morning());
        stops.addAll(route.afternoon());
        stops.sort(Comparator.comparingDouble(a -> GeoUtils.distanceMeters(anchor.lat(), anchor.lng(), a.lat(), a.lng())));
        for (ScoredAttraction stop : stops) {
            if (GeoUtils.distanceMeters(anchor.lat(), anchor.lng(), stop.lat(), stop.lng()) <= HOTEL_FALLBACK_METERS) continue;
            PlannedMeal near = pick(Meal.LUNCH, point("점심 기준(다른 관광지)", stop), budget, filter, history, date);
            if (near.found()) return near;
        }
        return notFound;
    }

    /** 저녁 위치가 숙소에서 이보다 멀 때만 숙소 근처에서 다시 찾는다 (식당 검색의 가장 넓은 반경) */
    static final double HOTEL_FALLBACK_METERS = 3000;

    /** 한 끼 고르기: 후보를 찾아 같은 음식 묶음 반복을 감점해 다시 순위를 매기고, 앞 끼니와 같은 장르는 피해서 고른다 (다음 후보는 대안으로, 고른 곳은 기록) */
    private PlannedMeal pick(Meal meal, TravelPoint anchor, MealBudget budget,
                             FoodFilter filter, MealHistory history, LocalDate date) {
        List<RestaurantCandidate> ranked = restaurantFinder.find(anchor.lat(), anchor.lng(), meal,
                budget.of(meal), filter, history.usedIds(), SEARCH_LIMIT, date);
        if (ranked.isEmpty()) {
            return PlannedMeal.notFound(meal, anchor);
        }

        List<RestaurantCandidate> reranked = rerank(ranked, history, props.getRepeatGroupPenalty());
        PlannedMeal planned = chooseAvoidingRepeat(meal, anchor, reranked, history.lastGenres());
        history.record(planned.chosen());
        return planned;
    }

    /**
     * 이미 나온 묶음(라멘류 등)의 식당은 나온 횟수 × penalty 만큼 점수를 깎아서 다시 정렬한다.
     * 점수가 같으면 원래 순서 유지
     */
    static List<RestaurantCandidate> rerank(List<RestaurantCandidate> ranked, MealHistory history, double penalty) {
        List<RestaurantCandidate> sorted = new ArrayList<>(ranked);
        sorted.sort(Comparator.comparingDouble((RestaurantCandidate c) ->
                        c.score() - penalty * history.repeatCount(RestaurantFinder.genresOf(c.restaurant().genreOrBrand())))
                .reversed());
        return sorted;
    }

    /**
     * 점수순 후보에서 앞 끼니와 장르가 하나도 겹치지 않는 첫 식당을 고른다.
     * 모두 겹치면 1위를 고르고 genreRepeated = true
     */
    static PlannedMeal chooseAvoidingRepeat(Meal meal, TravelPoint anchor,
                                            List<RestaurantCandidate> ranked, Set<String> lastGenres) {
        int chosenIndex = -1;
        for (int i = 0; i < ranked.size(); i++) {
            Set<String> genres = RestaurantFinder.mainGenres(ranked.get(i).restaurant().genreOrBrand());
            if (Collections.disjoint(genres, lastGenres)) {
                chosenIndex = i;
                break;
            }
        }
        boolean repeated = chosenIndex < 0;
        if (repeated) chosenIndex = 0;

        List<RestaurantCandidate> alternatives = new ArrayList<>();
        for (int i = 0; i < ranked.size() && alternatives.size() < ALTERNATIVES; i++) {
            if (i != chosenIndex) alternatives.add(ranked.get(i));
        }
        return new PlannedMeal(meal, anchor, ranked.get(chosenIndex), List.copyOf(alternatives), repeated);
    }

    /** 이보다 늦게 시작하는 날(이동일·도착일 오후 출발)은 오전 관광 전에 점심부터 먹는다 */
    static final LocalTime LATE_START = LocalTime.of(11, 0);

    /**
     * 늦게 시작하는 날은 첫 관광지 근처 (12-04: 11:45 출발 날 점심 위치를 호젠지 ↔ 시텐노지 중간으로 잡았는데,
     * 점심이 맨 앞으로 와서 숙소 → 중간 식당 → 호젠지(되돌아감) → 시텐노지로 왔다 갔다 했다).
     * 그 밖에는 {@link #lunchAnchor(DayRoute, TravelPoint)}
     */
    static TravelPoint lunchAnchor(DayRoute route, TravelPoint hotel, DayWindow window) {
        if (window != null && window.start() != null && window.start().isAfter(LATE_START)) {
            if (!route.morning().isEmpty()) return point("점심 기준(늦은 출발)", route.morning().get(0));
            if (!route.afternoon().isEmpty()) return point("점심 기준(늦은 출발)", route.afternoon().get(0));
        }
        return lunchAnchor(route, hotel);
    }

    /** 오전 마지막 ↔ 오후 첫 관광지의 중간. 한쪽만 있으면 그곳, 둘 다 없으면 숙소 */
    static TravelPoint lunchAnchor(DayRoute route, TravelPoint hotel) {
        ScoredAttraction before = last(route.morning());
        ScoredAttraction after = route.afternoon().isEmpty() ? null : route.afternoon().get(0);

        if (before != null && after != null) return midpoint("점심 기준(중간)", before, after);
        if (before != null) return point("점심 기준", before);
        if (after != null) return point("점심 기준", after);
        return hotel;
    }

    /** 낮 마지막 관광지 근처. 야경 장소가 있으면 그 사이 중간 */
    static TravelPoint dinnerAnchor(DayRoute route, TravelPoint hotel) {
        ScoredAttraction lastDay = last(route.daytime());
        ScoredAttraction night = route.night();

        if (lastDay != null && night != null) return midpoint("저녁 기준(중간)", lastDay, night);
        if (lastDay != null) return point("저녁 기준", lastDay);
        if (night != null) return point("저녁 기준", night);
        return hotel;
    }

    /** 몇 km 안의 두 점이라 위도·경도 평균으로 충분 */
    private static TravelPoint midpoint(String name, ScoredAttraction a, ScoredAttraction b) {
        return new TravelPoint(name, (a.lat() + b.lat()) / 2, (a.lng() + b.lng()) / 2);
    }

    /** 관광지 위치 */
    private static TravelPoint point(String name, ScoredAttraction a) {
        return new TravelPoint(name, a.lat(), a.lng());
    }

    /** 목록의 마지막 (비었으면 null) */
    private static ScoredAttraction last(List<ScoredAttraction> list) {
        return list.isEmpty() ? null : list.get(list.size() - 1);
    }

    /** 로그용 한 줄 (식당 이름, 장르, 장르 중복) */
    private static String label(PlannedMeal meal) {
        if (meal == null) return "-";
        if (!meal.found()) return "후보 없음";
        return meal.chosen().restaurant().getName() + "(" + meal.chosen().restaurant().genreOrBrand() + ")"
                + (meal.genreRepeated() ? " 장르 중복" : "");
    }
}
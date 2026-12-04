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
                ? pickBetween(Meal.LUNCH, lunchLeg(route, hotel, window), budget, filter, history, date)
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
                ? pickBetween(Meal.DINNER, dinnerLeg(route, hotel), budget, filter, history, date)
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

    /** 식당까지 돌아가는 거리 1km 당 감점 (평점 0.4점). 평점이 조금 높은 먼 식당보다 가는 길에 있는 식당 */
    static final double DETOUR_PENALTY_PER_KM = 0.4;

    /**
     * 식당을 넣을 자리: 앞 장소 → 식당 → 다음 장소. search 는 식당을 찾아볼 곳 (관광지 근처),
     * anchor 는 식당을 못 찾았을 때 다른 곳에서 다시 찾는 기준 (예전 기준점)
     */
    record Leg(TravelPoint prev, TravelPoint next, List<TravelPoint> search, TravelPoint anchor) {
    }

    /**
     * 점심 자리 (12-04 동선 점검: 기준점 하나 근처에서 고르면 그 기준점이 실제 길에서 벗어나 있을 때
     * 숙소 → 남쪽 식당 → 북쪽 관광지처럼 되돌아갔다).
     * - 늦게 시작하는 날: 숙소 → 식당 → 첫 관광지 (첫 관광지 근처에서 찾는다)
     * - 오전·오후가 다 있으면: 오전 마지막 → 식당 → 오후 첫 (두 곳 근처에서 찾는다)
     * - 한쪽만 있으면 그곳 근처, 관광지가 없으면 숙소 근처.
     * 숙소 근처에서는 찾지 않는다 (관광지에서 3km 넘게 떨어지면 '늦은 점심'으로 순서가 바뀐다)
     */
    static Leg lunchLeg(DayRoute route, TravelPoint hotel, DayWindow window) {
        TravelPoint anchor = lunchAnchor(route, hotel, window);
        boolean late = window != null && window.start() != null && window.start().isAfter(LATE_START);
        ScoredAttraction before = last(route.morning());
        ScoredAttraction after = route.afternoon().isEmpty() ? null : route.afternoon().get(0);
        if (late && (before != null || after != null)) {
            TravelPoint first = point("점심 기준(늦은 출발)", !route.morning().isEmpty() ? route.morning().get(0) : after);
            return new Leg(hotel == null ? first : hotel, first, List.of(first), anchor);
        }
        if (before != null && after != null) {
            TravelPoint a = point("점심 기준(오전 마지막)", before), b = point("점심 기준(오후 첫)", after);
            return new Leg(a, b, List.of(a, b), anchor);
        }
        if (before != null) {
            TravelPoint a = point("점심 기준", before);
            return new Leg(a, a, List.of(a), anchor);
        }
        if (after != null) {
            TravelPoint b = point("점심 기준", after);
            return new Leg(hotel == null ? b : hotel, b, List.of(b), anchor);
        }
        return new Leg(hotel, hotel, hotel == null ? List.of() : List.of(hotel), anchor);
    }

    /**
     * 저녁 자리: 낮 마지막 관광지 → 식당 → 야경 장소(없으면 숙소로 돌아가는 길).
     * 낮 마지막 관광지와 야경 장소(없으면 숙소) 근처에서 찾는다
     */
    static Leg dinnerLeg(DayRoute route, TravelPoint hotel) {
        TravelPoint anchor = dinnerAnchor(route, hotel);
        ScoredAttraction lastDay = last(route.daytime());
        ScoredAttraction night = route.night();
        TravelPoint prev = lastDay != null ? point("저녁 기준", lastDay) : hotel;
        TravelPoint next = night != null ? point("저녁 기준(야경)", night) : hotel;
        if (prev == null) prev = next;
        if (next == null) next = prev;
        if (prev == null) return new Leg(null, null, List.of(), anchor);
        List<TravelPoint> search = new ArrayList<>();
        search.add(prev);
        if (GeoUtils.distanceMeters(prev.lat(), prev.lng(), next.lat(), next.lng()) > 1) search.add(next);
        return new Leg(prev, next, List.copyOf(search), anchor);
    }

    /**
     * 자리 양쪽 근처의 식당을 모아, 원래 점수에서 기준점 거리 감점을 되돌리고 돌아가는 거리만큼 감점해서 고른다.
     * 돌아가는 거리 = 앞 → 식당 → 다음 − 앞 → 다음
     */
    private PlannedMeal pickBetween(Meal meal, Leg leg, MealBudget budget,
                                    FoodFilter filter, MealHistory history, LocalDate date) {
        if (leg.search().isEmpty()) return PlannedMeal.notFound(meal, leg.anchor());
        java.util.Map<Long, RestaurantCandidate> merged = new java.util.LinkedHashMap<>();
        java.util.Map<Long, TravelPoint> nearOf = new java.util.HashMap<>();
        double direct = GeoUtils.distanceMeters(leg.prev().lat(), leg.prev().lng(), leg.next().lat(), leg.next().lng());
        List<TravelPoint> searchAt = new ArrayList<>(leg.search());
        collect(meal, leg, searchAt, direct, budget, filter, history, date, merged, nearOf);
        // 양쪽 근처에 없으면 (산 위 관광지 → 산 위 야경처럼) 두 곳 사이 길 위에서 (12-04: 大倉山 → 저녁 → 藻岩山 이 삿포로역 저녁)
        if (merged.isEmpty() && direct > ALONG_STEP_METERS) {
            List<TravelPoint> along = new ArrayList<>();
            int steps = (int) Math.min(4, Math.floor(direct / ALONG_STEP_METERS));
            for (int k = 1; k <= steps; k++) {
                double t = k / (double) (steps + 1);
                along.add(new TravelPoint(leg.anchor() == null ? "식당 기준(가는 길)" : leg.anchor().name(),
                        leg.prev().lat() + (leg.next().lat() - leg.prev().lat()) * t,
                        leg.prev().lng() + (leg.next().lng() - leg.prev().lng()) * t));
            }
            collect(meal, leg, along, direct, budget, filter, history, date, merged, nearOf);
        }
        if (merged.isEmpty()) return PlannedMeal.notFound(meal, leg.anchor());
        List<RestaurantCandidate> ranked = new ArrayList<>(merged.values());
        ranked.sort(Comparator.comparingDouble(RestaurantCandidate::score).reversed());
        List<RestaurantCandidate> reranked = rerank(ranked, history, props.getRepeatGroupPenalty());
        PlannedMeal chosen = chooseAvoidingRepeat(meal, leg.anchor(), reranked, history.lastGenres());
        TravelPoint near = nearOf.getOrDefault(chosen.chosen().restaurant().getId(), leg.anchor());
        PlannedMeal planned = new PlannedMeal(chosen.meal(), near, chosen.chosen(), chosen.alternatives(), chosen.genreRepeated());
        history.record(planned.chosen());
        return planned;
    }

    /** 점심을 앞 장소 쪽에서 먹도록 앞 장소에서 1km 당 조금 감점 (가는 길 위라면 앞쪽이 낫다) */
    static final double LUNCH_PREV_SIDE_PER_KM = 0.03;

    /** 두 곳 사이 길 위에서 찾을 때 간격 */
    static final double ALONG_STEP_METERS = 1500;

    /** searchAt 마다 식당을 찾아 돌아가는 거리로 점수를 다시 매겨 merged 에 모은다 (같은 식당은 가까이서 찾은 쪽) */
    private void collect(Meal meal, Leg leg, List<TravelPoint> searchAt, double direct, MealBudget budget, FoodFilter filter,
                         MealHistory history, LocalDate date, java.util.Map<Long, RestaurantCandidate> merged,
                         java.util.Map<Long, TravelPoint> nearOf) {
        for (TravelPoint at : searchAt) {
            for (RestaurantCandidate c : restaurantFinder.find(at.lat(), at.lng(), meal, budget.of(meal), filter,
                    history.usedIds(), SEARCH_LIMIT, date)) {
                Long id = c.restaurant().getId();
                double detour;
                if (c.restaurant().getLocation() == null) {   // 좌표 없는 식당(테스트·예전 데이터)은 찾은 곳까지 거리로
                    detour = c.distanceMeters();
                } else {
                    double lat = c.restaurant().getLocation().getY(), lng = c.restaurant().getLocation().getX();
                    detour = GeoUtils.distanceMeters(leg.prev().lat(), leg.prev().lng(), lat, lng)
                            + GeoUtils.distanceMeters(lat, lng, leg.next().lat(), leg.next().lng()) - direct;
                }
                double score = c.score() + c.distanceMeters() / 1000.0 * props.getDistancePenaltyPerKm()
                        - Math.max(0, detour) / 1000.0 * DETOUR_PENALTY_PER_KM;
                // 점심은 같은 길이면 앞 장소 쪽에서 먹고 옮긴다 (12-04: 다자이후 → 점심 → 텐진이 텐진 점심으로 되돌아 보였다)
                if (meal == Meal.LUNCH && c.restaurant().getLocation() != null && leg.prev() != leg.next()) {
                    score -= GeoUtils.distanceMeters(leg.prev().lat(), leg.prev().lng(),
                            c.restaurant().getLocation().getY(), c.restaurant().getLocation().getX()) / 1000.0 * LUNCH_PREV_SIDE_PER_KM;
                }
                RestaurantCandidate old = merged.get(id);
                if (old == null || c.distanceMeters() < old.distanceMeters()) {
                    merged.put(id, new RestaurantCandidate(c.restaurant(), c.distanceMeters(), score, c.budgetRelaxed()));
                    nearOf.put(id, at);
                }
            }
        }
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
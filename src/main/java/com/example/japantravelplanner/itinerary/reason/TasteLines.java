package com.example.japantravelplanner.itinerary.reason;

import com.example.japantravelplanner.itinerary.candidate.TasteScore;
import com.example.japantravelplanner.itinerary.entity.ItineraryStop;
import com.example.japantravelplanner.itinerary.planner.StopType;
import com.example.japantravelplanner.trip.entity.Avoid;
import com.example.japantravelplanner.trip.entity.Companion;
import com.example.japantravelplanner.trip.entity.DayStart;
import com.example.japantravelplanner.trip.entity.FoodStyle;
import com.example.japantravelplanner.trip.entity.TravelStyle;
import com.example.japantravelplanner.trip.entity.TripTaste;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * "이렇게 짰어요"의 취향 줄 (11-29). 서버가 실제로 반영한 것만 적는다 (AI 가 지어내지 않게).
 * 취향은 빼는 것이 아니라 점수라, 피하고 싶은 곳이 그래도 들어갔으면 이름을 들어 알린다.
 */
final class TasteLines {

    private TasteLines() {
    }

    static List<String> of(TripTaste taste, List<ItineraryStop> stops, Function<ItineraryStop, String> display) {
        List<String> lines = new ArrayList<>();
        if (taste == null || taste.isEmpty()) return lines;
        List<ItineraryStop> attractions = stops.stream()
                .filter(s -> s.getType() == StopType.ATTRACTION && s.getAttraction() != null).toList();
        List<ItineraryStop> meals = stops.stream()
                .filter(s -> s.getType() != StopType.ATTRACTION && s.getRestaurant() != null).toList();

        Companion companion = taste.getCompanion();
        if (companion != null) {
            Set<String> fit = names(attractions.stream()
                    .filter(s -> TasteScore.companion(s.getAttraction(), companion) > 0).toList(), display);
            String who = switch (companion) {
                case KIDS -> "아이와 함께라 동물원·수족관·체험할 수 있는 곳을";
                case PARENTS -> "부모님과 함께라 정원·절·신사처럼 천천히 둘러볼 곳을";
                case COUPLE -> "연인과 함께라 전망대·야경 명소를";
                case SOLO, FRIENDS -> null;
            };
            if (who != null && !fit.isEmpty()) lines.add(who + " 먼저 골랐어요: " + String.join(", ", fit));
        }

        if (taste.avoids(Avoid.STAIRS)) {
            Set<String> left = names(attractions.stream()
                    .filter(s -> TasteScore.isStairs(s.getAttraction(), nameOf(s))).toList(), display);
            lines.add(left.isEmpty() ? "계단·오르막이 많은 곳은 넣지 않았어요."
                    : "계단·오르막이 많은 곳은 되도록 뺐지만 " + String.join(", ", left) + "에는 오르막이 있어요.");
        }
        if (taste.avoids(Avoid.LONG_WALK)) lines.add("오래 걷지 않게 걸어서 10분 넘는 길은 대중교통으로 이동하게 짰어요.");
        if (taste.avoids(Avoid.PRICEY_FEE)) {
            Set<String> pricey = names(attractions.stream()
                    .filter(s -> TasteScore.feeYen(s.getAttraction()) > TasteScore.PRICEY_YEN).toList(), display);
            lines.add(pricey.isEmpty() ? "입장료가 비싼 곳(2,000엔 넘게)은 넣지 않았어요."
                    : "입장료가 비싼 곳은 되도록 뺐지만 " + String.join(", ", pricey) + "은(는) 2,000엔이 넘어요.");
        }

        TravelStyle style = taste.styleOrBalanced();
        if (style == TravelStyle.FAMOUS) lines.add("대표 명소 위주로 골랐어요.");
        if (style == TravelStyle.HIDDEN) lines.add("꼭 가는 곳은 남기고, 나머지는 덜 붐비는 곳을 먼저 골랐어요.");

        DayStart start = taste.dayStartOrNormal();
        if (start != DayStart.NORMAL) {
            lines.add("하루는 " + (start == DayStart.EARLY ? "8시 30분" : "11시") + "에 시작해요 (첫날은 도착 시각 기준).");
        }
        if (Boolean.FALSE.equals(taste.getNightOut())) lines.add("저녁을 먹은 뒤에는 숙소로 돌아가게 짰어요.");
        if (Boolean.TRUE.equals(taste.getNightOut())) lines.add("저녁 뒤에도 야경 명소를 넣었어요 (당일치기 날 제외).");
        if (!taste.visitedIds().isEmpty()) lines.add("다녀온 곳 " + taste.visitedIds().size() + "곳은 넣지 않았어요.");
        if (!taste.cafeBreakOn()) lines.add("쉬는 시간 카페는 넣지 않았어요.");

        FoodStyle food = taste.foodStyleOrAny();
        if (food == FoodStyle.FAMOUS) {
            long famous = meals.stream().filter(s -> Boolean.TRUE.equals(s.getRestaurant().getHyakumeiten())).count();
            lines.add(famous > 0 ? "유명 맛집(타베로그 백명점)을 " + famous + "끼에 넣었어요. 줄이 길거나 예약이 필요할 수 있어요."
                    : "동선 근처에 유명 맛집(타베로그 백명점)이 없어 평점 높은 곳으로 골랐어요.");
        }
        if (food == FoodStyle.VALUE) lines.add("식당은 예산 안에서 가격이 낮은 곳을 먼저 골랐어요.");
        if (Boolean.FALSE.equals(taste.getDrinks())) lines.add("술집 위주 가게(이자카야·바)는 뺐어요.");
        if (taste.smokeFreeOn()) lines.add("전 좌석 흡연 가게는 뺐어요.");
        if (taste.koreanMenuOn()) {
            long korean = meals.stream().filter(s -> Boolean.TRUE.equals(s.getRestaurant().getKoreanMenu())).count();
            lines.add(korean > 0 ? "한국어 메뉴가 있는 가게를 " + korean + "곳 넣었어요."
                    : "동선 근처에 한국어 메뉴가 있는 가게를 찾지 못했어요.");
        }
        return lines;
    }

    private static Set<String> names(List<ItineraryStop> stops, Function<ItineraryStop, String> display) {
        Set<String> names = new LinkedHashSet<>();
        stops.forEach(s -> names.add(display.apply(s)));
        return names;
    }

    private static String nameOf(ItineraryStop s) {
        return s.getAttraction().getName() == null ? "" : s.getAttraction().getName();
    }
}

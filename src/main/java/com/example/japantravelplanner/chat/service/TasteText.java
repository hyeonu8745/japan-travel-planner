package com.example.japantravelplanner.chat.service;

import com.example.japantravelplanner.trip.entity.Avoid;
import com.example.japantravelplanner.trip.entity.DayStart;
import com.example.japantravelplanner.trip.entity.FoodStyle;
import com.example.japantravelplanner.trip.entity.TravelStyle;
import com.example.japantravelplanner.trip.entity.TripTaste;

import java.util.ArrayList;
import java.util.List;

/**
 * 조건 화면에서 고른 취향 → 취향 대화 AI 에 주는 글 (11-29). 이미 고른 것은 AI 가 다시 묻지 않게.
 * 고르지 않은 칸은 적지 않는다 (AI 가 "모름"을 "상관없음"으로 착각하지 않게 비어 있으면 "고르지 않음").
 */
final class TasteText {

    private TasteText() {
    }

    /** 고른 취향 줄 (없으면 빈 목록) */
    static List<String> lines(TripTaste taste) {
        List<String> lines = new ArrayList<>();
        if (taste == null || taste.isEmpty()) return lines;
        if (taste.getCompanion() != null) {
            lines.add("동행: " + switch (taste.getCompanion()) {
                case SOLO -> "혼자";
                case FRIENDS -> "친구";
                case COUPLE -> "연인";
                case KIDS -> "아이 동반";
                case PARENTS -> "부모님";
            });
        }
        if (taste.styleOrBalanced() != TravelStyle.BALANCED) {
            lines.add("스타일: " + (taste.styleOrBalanced() == TravelStyle.FAMOUS ? "대표 명소 위주" : "덜 알려진 곳"));
        }
        if (taste.dayStartOrNormal() != DayStart.NORMAL) {
            lines.add("하루 시작: " + (taste.dayStartOrNormal() == DayStart.EARLY ? "8시 30분" : "11시"));
        }
        if (taste.getNightOut() != null) lines.add("밤: " + (taste.getNightOut() ? "야경까지 다님" : "저녁 뒤 숙소로"));
        if (!taste.avoidSet().isEmpty()) {
            lines.add("피하고 싶은 것: " + String.join(", ", taste.avoidSet().stream().map(a -> switch (a) {
                case STAIRS -> "계단·오르막";
                case LONG_WALK -> "오래 걷기";
                case PRICEY_FEE -> "비싼 입장료";
            }).toList()));
        }
        if (!taste.visitedIds().isEmpty()) lines.add("다녀온 곳 " + taste.visitedIds().size() + "곳 (일정에서 뺌)");
        if (!taste.cafeBreakOn()) lines.add("쉬는 시간 카페: 넣지 않음");
        if (taste.foodStyleOrAny() != FoodStyle.ANY) {
            lines.add("식당: " + (taste.foodStyleOrAny() == FoodStyle.FAMOUS ? "유명 맛집" : "가성비"));
        }
        if (taste.getDrinks() != null) lines.add("술: " + (taste.getDrinks() ? "좋아함" : "안 마심"));
        if (taste.smokeFreeOn()) lines.add("흡연석 있는 가게 피하기");
        if (taste.koreanMenuOn()) lines.add("한국어 메뉴 있는 가게 우선");
        if (taste.getFoodLikes() != null) lines.add("좋아하는 음식: " + taste.getFoodLikes());
        if (taste.getFoodAvoids() != null) lines.add("피하는 음식: " + taste.getFoodAvoids());
        return lines;
    }

    /** 음식 취향을 조건 화면에서 이미 받았는지 (첫 질문을 음식 대신 가고 싶은 곳으로) */
    static boolean hasFood(TripTaste taste) {
        return taste != null && (taste.getFoodLikes() != null || taste.getFoodAvoids() != null);
    }
}

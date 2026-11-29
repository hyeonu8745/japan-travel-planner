package com.example.japantravelplanner.itinerary.meal;

import com.example.japantravelplanner.trip.entity.FoodStyle;
import com.example.japantravelplanner.trip.entity.TripTaste;

/**
 * 조건 화면의 음식 취향 (11-29). 타베로그 평점 차이가 0.1 단위라 가산도 작게 둔다 (좋아하는 음식 가산 0.1과 같은 크기).
 *
 * @param style      유명 맛집(백명점 +0.15) · 가성비(예산 상한보다 쌀수록 최대 +0.1) · 상관없음
 * @param drinks     true 저녁 이자카야 +0.05 · false 술집 위주 장르(이자카야·바·바르) 빼기 · null 상관없음
 * @param smokeFree  전 좌석 흡연 가게 빼기
 * @param koreanMenu 한국어 메뉴 있는 가게 +0.1
 */
public record FoodTaste(FoodStyle style, Boolean drinks, boolean smokeFree, boolean koreanMenu) {

    public static final FoodTaste NONE = new FoodTaste(FoodStyle.ANY, null, false, false);

    static final double FAMOUS_BONUS = 0.15;
    static final double VALUE_BONUS = 0.1;
    static final double KOREAN_MENU_BONUS = 0.1;
    static final double DRINKS_BONUS = 0.05;

    public FoodTaste {
        style = style == null ? FoodStyle.ANY : style;
    }

    /** 여행 취향 → 음식 취향 */
    public static FoodTaste of(TripTaste taste) {
        if (taste == null) return NONE;
        return new FoodTaste(taste.foodStyleOrAny(), taste.getDrinks(), taste.smokeFreeOn(), taste.koreanMenuOn());
    }

    /** 술을 안 마셔서 술집 위주 가게를 빼는지 */
    public boolean noDrinks() {
        return Boolean.FALSE.equals(drinks);
    }
}

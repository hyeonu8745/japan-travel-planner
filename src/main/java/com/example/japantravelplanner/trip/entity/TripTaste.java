package com.example.japantravelplanner.trip.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 여행 취향 (11-26 사용자 결정, 11-29 구현). 자동·직접 짜기 공통으로 조건 화면에서 받는다.
 * 모두 선택이고, 비어 있으면 지금과 같은 기본값이라 예전 여행은 그대로 짜인다.
 *
 * 취향은 관광지를 빼지 않고 점수로만 바꾼다 (TasteScore, 합 ±0.6 상한). 빼는 것은 다녀온 곳뿐.
 * 부딪히면 동행 > 피하고 싶은 것 > 스타일 순으로 크게 준다.
 */
@Embeddable
@Getter
@Builder(toBuilder = true)
@EqualsAndHashCode
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class TripTaste {

    /** 다녀온 곳은 이만큼까지 받는다 */
    public static final int MAX_VISITED = 50;

    @Enumerated(EnumType.STRING)
    @Column(name = "taste_companion", length = 10)
    private Companion companion;

    @Enumerated(EnumType.STRING)
    @Column(name = "taste_style", length = 10)
    private TravelStyle style;

    @Enumerated(EnumType.STRING)
    @Column(name = "taste_day_start", length = 10)
    private DayStart dayStart;

    /** 밤에도 돌아다니는지 (true 야경까지 / false 저녁 뒤 숙소로 / null 관심사 야경이 있으면 야경) */
    @Column(name = "taste_night_out")
    private Boolean nightOut;

    /** 피하고 싶은 것 (DB "STAIRS,LONG_WALK") */
    @Column(name = "taste_avoids", length = 100)
    private String avoids;

    /** 다녀온 관광지 id (DB "12,345") → 일정·교체 후보에서 뺀다 */
    @Column(name = "taste_visited", length = 1000)
    private String visited;

    /** 오후 쉬는 시간 카페를 넣을지 (null 이면 넣음) */
    @Column(name = "taste_cafe_break")
    private Boolean cafeBreak;

    @Enumerated(EnumType.STRING)
    @Column(name = "taste_food_style", length = 10)
    private FoodStyle foodStyle;

    /** 술 (true 저녁에 술집·이자카야도 좋음 / false 술집 위주 가게 빼기 / null 상관없음) */
    @Column(name = "taste_drinks")
    private Boolean drinks;

    /** 흡연석 있는 가게 피하기 (전 좌석 흡연 가게를 뺀다) */
    @Column(name = "taste_smoke_free")
    private Boolean smokeFree;

    /** 한국어 메뉴 있는 가게 우선 */
    @Column(name = "taste_korean_menu")
    private Boolean koreanMenu;

    /** 좋아하는 음식·피하는 음식 (직접 짜기는 취향 대화가 없어 여기에 적는다, 자동은 대화 내용과 합친다) */
    @Column(name = "taste_food_likes", length = 300)
    private String foodLikes;

    @Column(name = "taste_food_avoids", length = 300)
    private String foodAvoids;

    /** 아무것도 고르지 않은 취향 (지금과 같은 기본값) */
    public static TripTaste none() {
        return new TripTaste();
    }

    public TravelStyle styleOrBalanced() {
        return style == null ? TravelStyle.BALANCED : style;
    }

    public DayStart dayStartOrNormal() {
        return dayStart == null ? DayStart.NORMAL : dayStart;
    }

    public FoodStyle foodStyleOrAny() {
        return foodStyle == null ? FoodStyle.ANY : foodStyle;
    }

    public boolean cafeBreakOn() {
        return cafeBreak == null || cafeBreak;
    }

    public boolean smokeFreeOn() {
        return Boolean.TRUE.equals(smokeFree);
    }

    public boolean koreanMenuOn() {
        return Boolean.TRUE.equals(koreanMenu);
    }

    /** 피하고 싶은 것 */
    public Set<Avoid> avoidSet() {
        if (avoids == null || avoids.isBlank()) return EnumSet.noneOf(Avoid.class);
        EnumSet<Avoid> set = EnumSet.noneOf(Avoid.class);
        for (String part : avoids.split(",")) {
            try {
                set.add(Avoid.valueOf(part.trim()));
            } catch (IllegalArgumentException ignored) {
                // 예전 값은 건너뛴다
            }
        }
        return set;
    }

    public boolean avoids(Avoid avoid) {
        return avoidSet().contains(avoid);
    }

    /** 다녀온 관광지 id */
    public Set<Long> visitedIds() {
        if (visited == null || visited.isBlank()) return Set.of();
        Set<Long> ids = new LinkedHashSet<>();
        for (String part : visited.split(",")) {
            try {
                ids.add(Long.parseLong(part.trim()));
            } catch (NumberFormatException ignored) {
                // 건너뛴다
            }
        }
        return ids;
    }

    /** 목록 → DB 문자열 (비면 null) */
    public static String joinAvoids(Set<Avoid> avoids) {
        if (avoids == null || avoids.isEmpty()) return null;
        return EnumSet.copyOf(avoids).stream().map(Enum::name).collect(Collectors.joining(","));
    }

    public static String joinIds(Set<Long> ids) {
        if (ids == null || ids.isEmpty()) return null;
        return ids.stream().filter(Objects::nonNull).distinct().limit(MAX_VISITED)
                .map(String::valueOf).collect(Collectors.joining(","));
    }

    /** 고른 것이 하나라도 있는지 */
    public boolean isEmpty() {
        return equals(none());
    }
}

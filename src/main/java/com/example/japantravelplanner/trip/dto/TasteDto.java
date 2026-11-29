package com.example.japantravelplanner.trip.dto;

import com.example.japantravelplanner.trip.entity.Avoid;
import com.example.japantravelplanner.trip.entity.Companion;
import com.example.japantravelplanner.trip.entity.DayStart;
import com.example.japantravelplanner.trip.entity.FoodStyle;
import com.example.japantravelplanner.trip.entity.TravelStyle;
import com.example.japantravelplanner.trip.entity.TripTaste;
import jakarta.validation.constraints.Size;

import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 여행 취향 (11-29). 요청·응답 모두 이 모양. 모두 선택이고 비우면 기본값(지금과 같음).
 *
 * @param companion            SOLO · FRIENDS · COUPLE · KIDS · PARENTS
 * @param style                FAMOUS 대표 명소 · BALANCED 반반(기본) · HIDDEN 덜 알려진 곳
 * @param dayStart             EARLY 8:30 · NORMAL 9:30(기본) · LATE 11:00
 * @param nightOut             true 야경까지 · false 저녁 뒤 숙소로 · null 관심사에 야경이 있으면 야경
 * @param avoids               STAIRS 계단·오르막 · LONG_WALK 오래 걷기 · PRICEY_FEE 비싼 입장료
 * @param visitedAttractionIds 다녀온 관광지 id (최대 50, GET /api/places/must-see 목록이나 검색에서 고름) → 일정에 넣지 않음
 * @param cafeBreak            오후 쉬는 시간 카페 (null·true 넣음, false 안 넣음)
 * @param foodStyle            ANY(기본) · FAMOUS 유명 맛집 · VALUE 가성비
 * @param drinks               true 술집·이자카야도 좋음 · false 술집 위주 가게 빼기 · null 상관없음
 * @param smokeFree            true 전 좌석 흡연 가게 빼기
 * @param koreanMenu           true 한국어 메뉴 있는 가게 우선
 * @param foodLikes            좋아하는 음식 (자유롭게, 예 "라멘, 초밥")
 * @param foodAvoids           피하는 음식 (예 "날생선, 내장")
 */
public record TasteDto(Companion companion, TravelStyle style, DayStart dayStart, Boolean nightOut,
                       List<Avoid> avoids, @Size(max = TripTaste.MAX_VISITED, message = "다녀온 곳은 50곳까지 고를 수 있어요.") List<Long> visitedAttractionIds,
                       Boolean cafeBreak, FoodStyle foodStyle, Boolean drinks, Boolean smokeFree, Boolean koreanMenu,
                       @Size(max = 300, message = "좋아하는 음식은 300자 이하로 적어주세요.") String foodLikes,
                       @Size(max = 300, message = "피하는 음식은 300자 이하로 적어주세요.") String foodAvoids) {

    /** 요청 → 엔티티 */
    public TripTaste toEntity() {
        // 기본값은 비워서 저장한다: 응답(기본값을 채워 줌)을 그대로 다시 보내도 "바뀜"으로 보지 않게
        return TripTaste.builder()
                .companion(companion)
                .style(style == TravelStyle.BALANCED ? null : style)
                .dayStart(dayStart == DayStart.NORMAL ? null : dayStart)
                .nightOut(nightOut)
                .avoids(TripTaste.joinAvoids(avoids == null || avoids.isEmpty() ? EnumSet.noneOf(Avoid.class) : EnumSet.copyOf(avoids)))
                .visited(TripTaste.joinIds(visitedAttractionIds == null ? null : new LinkedHashSet<>(visitedAttractionIds)))
                .cafeBreak(Boolean.FALSE.equals(cafeBreak) ? Boolean.FALSE : null)
                .foodStyle(foodStyle == FoodStyle.ANY ? null : foodStyle)
                .drinks(drinks)
                .smokeFree(Boolean.TRUE.equals(smokeFree) ? Boolean.TRUE : null)
                .koreanMenu(Boolean.TRUE.equals(koreanMenu) ? Boolean.TRUE : null)
                .foodLikes(blank(foodLikes)).foodAvoids(blank(foodAvoids))
                .build();
    }

    /** 엔티티 → 응답 (고르지 않은 칸은 기본값으로 채워 준다) */
    public static TasteDto from(TripTaste t) {
        TripTaste taste = t == null ? TripTaste.none() : t;
        return new TasteDto(taste.getCompanion(), taste.styleOrBalanced(), taste.dayStartOrNormal(), taste.getNightOut(),
                List.copyOf(taste.avoidSet()), List.copyOf(taste.visitedIds()), taste.cafeBreakOn(), taste.foodStyleOrAny(),
                taste.getDrinks(), taste.smokeFreeOn(), taste.koreanMenuOn(), taste.getFoodLikes(), taste.getFoodAvoids());
    }

    private static String blank(String v) {
        return v == null || v.isBlank() ? null : v.strip();
    }
}

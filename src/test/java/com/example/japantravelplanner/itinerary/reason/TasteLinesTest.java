package com.example.japantravelplanner.itinerary.reason;

import com.example.japantravelplanner.attraction.entity.Attraction;
import com.example.japantravelplanner.attraction.entity.AttractionKind;
import com.example.japantravelplanner.itinerary.entity.ItineraryStop;
import com.example.japantravelplanner.itinerary.planner.StopType;
import com.example.japantravelplanner.restaurant.entity.Restaurant;
import com.example.japantravelplanner.trip.entity.*;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** "이렇게 짰어요"의 취향 줄 (11-29) */
class TasteLinesTest {

    private static ItineraryStop spot(String name, AttractionKind kind) {
        return ItineraryStop.builder().type(StopType.ATTRACTION)
                .attraction(Attraction.builder().name(name).kind(kind).build()).build();
    }

    private static ItineraryStop meal(String name, boolean hyakumeiten) {
        return ItineraryStop.builder().type(StopType.DINNER)
                .restaurant(Restaurant.builder().name(name).hyakumeiten(hyakumeiten).build()).build();
    }

    private static List<String> lines(TripTaste taste, ItineraryStop... stops) {
        return TasteLines.of(taste, List.of(stops), s -> s.getAttraction() != null ? s.getAttraction().getName() : s.getRestaurant().getName());
    }

    @Test
    void 취향을_고르지_않으면_줄이_없다() {
        assertThat(lines(TripTaste.none(), spot("浅草寺", AttractionKind.TEMPLE))).isEmpty();
    }

    @Test
    void 반영한_것과_그래도_들어간_곳을_이름으로_알린다() {
        TripTaste taste = TripTaste.builder().companion(Companion.KIDS).dayStart(DayStart.LATE).nightOut(false)
                .avoids(TripTaste.joinAvoids(Set.of(Avoid.STAIRS))).cafeBreak(false).foodStyle(FoodStyle.FAMOUS).build();

        List<String> lines = lines(taste, spot("天王寺動物園", AttractionKind.ATTRACTION), spot("伏見稲荷大社", AttractionKind.SHRINE),
                meal("백명점 라멘", true), meal("보통집", false));

        assertThat(lines).contains(
                "아이와 함께라 동물원·수족관·체험할 수 있는 곳을 먼저 골랐어요: 天王寺動物園",
                "계단·오르막이 많은 곳은 되도록 뺐지만 伏見稲荷大社에는 오르막이 있어요.",
                "하루는 11시에 시작해요 (첫날은 도착 시각 기준).",
                "저녁을 먹은 뒤에는 숙소로 돌아가게 짰어요.",
                "쉬는 시간 카페는 넣지 않았어요.",
                "유명 맛집(타베로그 백명점)을 1끼에 넣었어요. 줄이 길거나 예약이 필요할 수 있어요.");
    }
}

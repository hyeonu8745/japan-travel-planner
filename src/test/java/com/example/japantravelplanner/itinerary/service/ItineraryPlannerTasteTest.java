package com.example.japantravelplanner.itinerary.service;

import com.example.japantravelplanner.itinerary.planner.TravelOptions;
import com.example.japantravelplanner.itinerary.travel.TravelProperties;
import com.example.japantravelplanner.trip.entity.*;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** 취향의 밤 일정·오래 걷기 (11-29) */
class ItineraryPlannerTasteTest {

    private static Trip trip(TripTaste taste) {
        return Trip.builder().transportMode(TransportMode.PUBLIC_TRANSIT).taste(taste).build();
    }

    @Test
    void 밤_일정을_고르면_관심사보다_먼저() {
        List<Interest> night = List.of(Interest.NIGHT_VIEW);
        assertThat(ItineraryPlanner.nightViewOf(trip(null), night)).isTrue();
        assertThat(ItineraryPlanner.nightViewOf(trip(null), List.of())).isFalse();
        assertThat(ItineraryPlanner.nightViewOf(trip(TripTaste.builder().nightOut(false).build()), night)).isFalse();
        assertThat(ItineraryPlanner.nightViewOf(trip(TripTaste.builder().nightOut(true).build()), List.of())).isTrue();
    }

    @Test
    void 오래_걷기를_피하면_10분_넘는_길은_대중교통으로_하고_종류_섞기는_그대로() {
        TripTaste avoidWalk = TripTaste.builder().avoids(TripTaste.joinAvoids(Set.of(Avoid.LONG_WALK))).build();
        assertThat(TravelOptions.of(trip(null), List.of(), new TravelProperties()).walkThresholdMinutes()).isEqualTo(30);
        TravelOptions options = TravelOptions.of(trip(avoidWalk), List.of(), new TravelProperties());
        assertThat(options.walkThresholdMinutes()).isEqualTo(10);
        assertThat(options.compact()).isFalse();   // compact 는 종류를 섞지 않아 전망대가 몰린다
    }
}

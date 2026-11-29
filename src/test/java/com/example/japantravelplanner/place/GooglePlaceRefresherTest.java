package com.example.japantravelplanner.place;

import com.example.japantravelplanner.global.google.GooglePlacesClient;
import com.example.japantravelplanner.global.google.GooglePlacesClient.BasicPlace;
import com.example.japantravelplanner.global.google.GooglePlacesClient.LatLng;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 링크로 넣은 Google 장소 좌표 30일 뒤 다시 받기 (11-29) */
class GooglePlaceRefresherTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final GooglePlacesClient google = mock(GooglePlacesClient.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-30T03:00:00Z"), ZoneId.of("Asia/Seoul"));
    private final GooglePlaceRefresher refresher = new GooglePlaceRefresher(jdbc, google, clock);

    private static BasicPlace place(String id, Double lat, Double lng, String status) {
        return new BasicPlace(id, null, null, lat == null ? null : new LatLng(lat, lng), List.of(), null, status, null);
    }

    @Test
    void 받은_지_30일_지난_장소만_찾고_새_좌표와_오늘_날짜로_고친다() {
        when(jdbc.queryForList(anyString(), eq(String.class), eq(5L), eq(LocalDate.of(2026, 11, 30)), eq(10)))
                .thenReturn(List.of("ChIJ_a"));
        when(google.basics("ChIJ_a")).thenReturn(Optional.of(place("ChIJ_a", 35.0, 135.7, "OPERATIONAL")));

        assertThat(refresher.refreshStale(5L)).isEqualTo(1);

        verify(jdbc).update(contains("UPDATE itinerary_stops"), eq(35.0), eq(135.7), eq(LocalDate.of(2026, 12, 30)), eq(5L), eq("ChIJ_a"));
    }

    @Test
    void Google_이_실패하거나_좌표가_없으면_그대로_두고_다음에_다시() {
        when(jdbc.queryForList(anyString(), eq(String.class), any(), any(), any())).thenReturn(List.of("ChIJ_a", "ChIJ_b"));
        when(google.basics("ChIJ_a")).thenReturn(Optional.empty());
        when(google.basics("ChIJ_b")).thenReturn(Optional.of(place("ChIJ_b", null, null, null)));

        assertThat(refresher.refreshStale(5L)).isZero();
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void 오래된_장소가_없으면_Google_을_부르지_않는다() {
        when(jdbc.queryForList(anyString(), eq(String.class), any(), any(), any())).thenReturn(List.of());
        assertThat(refresher.refreshStale(5L)).isZero();
        verifyNoInteractions(google);
    }
}

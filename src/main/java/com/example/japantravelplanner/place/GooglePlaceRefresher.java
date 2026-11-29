package com.example.japantravelplanner.place;

import com.example.japantravelplanner.global.google.GooglePlacesClient;
import com.example.japantravelplanner.global.google.GooglePlacesClient.BasicPlace;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * 링크로 넣은 Google 장소의 좌표를 30일이 지나면 다시 받는다 (11-29).
 * Google 약관: place_id 는 계속 저장할 수 있지만 좌표는 30일까지만 둘 수 있다.
 *
 * 일정을 볼 때(최신 일정 조회) 그 여행의 오래된 장소만, 한 번에 최대 {@link #MAX_PER_CALL}곳. 같은 장소 id 는 그 여행의
 * 모든 버전 항목을 함께 고친다(옛 버전도 좌표가 30일을 넘지 않게). 사용자가 붙인 표시 이름은 그대로 둔다.
 * Google 이 실패하면 아무것도 바꾸지 않고 다음에 다시 본다. 시각이 바뀌는 수정이 아니라 새 버전을 만들지 않는다.
 */
@Slf4j
@Component
public class GooglePlaceRefresher {

    static final int KEEP_DAYS = 30;
    static final int MAX_PER_CALL = 10;

    private final JdbcTemplate jdbc;
    private final GooglePlacesClient google;
    private final Clock clock;

    public GooglePlaceRefresher(JdbcTemplate jdbc, GooglePlacesClient google, Clock clock) {
        this.jdbc = jdbc;
        this.google = google;
        this.clock = clock;
    }

    /** 이 여행에서 받은 지 30일이 지난 Google 장소를 다시 받는다. 고친 장소 수 */
    public int refreshStale(Long tripId) {
        LocalDate today = LocalDate.now(clock);
        List<String> stale = jdbc.queryForList("""
                SELECT DISTINCT s.place_id FROM itinerary_stops s
                JOIN itinerary_days d ON d.id = s.day_id
                JOIN itineraries i ON i.id = d.itinerary_id
                WHERE i.trip_id = ? AND s.place_id IS NOT NULL
                  AND (s.place_cached_at IS NULL OR s.place_cached_at <= ?)
                LIMIT ?""", String.class, tripId, today.minusDays(KEEP_DAYS), MAX_PER_CALL);
        int refreshed = 0;
        for (String placeId : stale) {
            Optional<BasicPlace> found = google.basics(placeId);
            if (found.isEmpty() || found.get().location() == null || found.get().location().latitude() == null) {
                log.info("[Places] 좌표 다시 받기 실패 tripId={} placeId={} (다음에 다시)", tripId, placeId);
                continue;
            }
            BasicPlace place = found.get();
            int rows = jdbc.update("""
                    UPDATE itinerary_stops s SET place_lat = ?, place_lng = ?, place_cached_at = ?
                    FROM itinerary_days d, itineraries i
                    WHERE d.id = s.day_id AND i.id = d.itinerary_id AND i.trip_id = ? AND s.place_id = ?""",
                    place.location().latitude(), place.location().longitude(), today, tripId, placeId);
            if ("CLOSED_PERMANENTLY".equals(place.businessStatus())) {
                log.info("[Places] 넣은 장소가 폐업으로 나옴 tripId={} placeId={}", tripId, placeId);
            }
            refreshed++;
            log.info("[Places] 좌표 다시 받음 tripId={} placeId={} rows={}", tripId, placeId, rows);
        }
        return refreshed;
    }
}

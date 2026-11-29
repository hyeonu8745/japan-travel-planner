package com.example.japantravelplanner.place;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 링크로 찾은 Google 장소를 잠깐 기억한다 (사용자·장소 id, 1시간). 일정에 넣을 때 화면이 보낸 이름·좌표를 믿지 않고
 * 서버가 확인한 값(PlaceLinkService)을 쓰려고. Google 을 다시 부르지 않는다. 서버를 다시 켜면 링크를 다시 붙여야 한다
 */
@Component
public class LinkPlaceCache {

    static final Duration TTL = Duration.ofHours(1);

    private final Clock clock;
    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    private record Entry(PlaceLinkService.LinkPlace place, Instant at) {
    }

    public LinkPlaceCache(Clock clock) {
        this.clock = clock;
    }

    public void put(Long userId, PlaceLinkService.LinkPlace place) {
        if (place.place().placeId() == null) return;
        Instant now = clock.instant();
        entries.values().removeIf(e -> e.at().plus(TTL).isBefore(now));
        entries.put(userId + ":" + place.place().placeId(), new Entry(place, now));
    }

    public Optional<PlaceLinkService.LinkPlace> get(Long userId, String placeId) {
        Entry e = entries.get(userId + ":" + placeId);
        if (e == null || e.at().plus(TTL).isBefore(clock.instant())) return Optional.empty();
        return Optional.of(e.place());
    }
}

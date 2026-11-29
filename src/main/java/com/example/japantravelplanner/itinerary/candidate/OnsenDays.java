package com.example.japantravelplanner.itinerary.candidate;

import com.example.japantravelplanner.attraction.entity.AttractionKind;
import com.example.japantravelplanner.global.util.GeoUtils;
import com.example.japantravelplanner.trip.region.City;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * 온천 도시(유후인·벳푸·하코네) 날에는 당일 온천 하나를 넣는다 (11-26 사용자 결정, 11-29 구현).
 * 당일치기든 숙박이든 같은 규칙: 그날 낮 관광지 수 안에 온천이 없으면 꼭 가는 곳이 아닌 가장 낮은 곳과 바꾼다.
 * 온천은 그날 고른 곳들 가운데에서 가까운 곳(1km 당 0.3점 감점)을 고르고, 시간이 모자라 뺄 때 먼저 빠지지 않게
 * 점수를 그날 꼭 가는 곳이 아닌 곳 중 가장 높은 점수보다 조금 위로 둔다. 머무는 시간은 90분 (StayTimes spa).
 * 온천 데이터는 data/scripts/onsen_manual.tsv (공용 욕장 중 이름난 당일 온천만, 족욕·손 온천·주민 전용 제외).
 */
public final class OnsenDays {

    static final Set<City> CITIES = Set.of(City.YUFUIN, City.BEPPU, City.HAKONE);
    static final double DISTANCE_PENALTY_PER_KM = 0.3;

    private OnsenDays() {
    }

    public static boolean isOnsen(ScoredAttraction c) {
        return c.attraction().getKind() == AttractionKind.ONSEN;
    }

    /**
     * @param daytime 그날 낮 관광지 수 (야경 자리 제외)
     */
    public static DayZone shape(DayZone day, int daytime) {
        return shape(day, daytime, List.of(), Set.of());
    }

    /**
     * @param cityPool 여행 전체 점수 목록 (그날 지역에 온천이 없으면 같은 도시의 온천을 여기서, 하코네 고라 날 → 유모토·고와키다니)
     * @param used     이미 다른 날 들어간 관광지 id
     */
    public static DayZone shape(DayZone day, int daytime, List<ScoredAttraction> cityPool, Set<Long> used) {
        if (day.zone() == null || !CITIES.contains(day.zone().getCity()) || daytime <= 0) return day;
        List<ScoredAttraction> candidates = day.candidates();
        int n = Math.min(daytime, candidates.size());
        List<ScoredAttraction> picks = new ArrayList<>(candidates.subList(0, n));
        // 낮 관광지 안에 온천이 이미 있으면 하나만 남긴다
        if (picks.stream().anyMatch(OnsenDays::isOnsen)) {
            List<ScoredAttraction> result = new ArrayList<>();
            boolean kept = false;
            for (ScoredAttraction c : candidates) {
                if (isOnsen(c)) {
                    if (kept) continue;
                    kept = true;
                }
                result.add(c);
            }
            return new DayZone(day.dayNumber(), day.date(), day.zone(), result, day.partner());
        }
        List<ScoredAttraction> onsens = candidates.stream().filter(OnsenDays::isOnsen).toList();
        if (onsens.isEmpty()) {
            City city = day.zone().getCity();
            onsens = cityPool.stream().filter(OnsenDays::isOnsen)
                    .filter(o -> o.zone() != null && o.zone().getCity() == city)
                    .filter(o -> o.attraction().getId() == null || !used.contains(o.attraction().getId()))
                    .toList();
        }
        if (onsens.isEmpty()) return day;

        double lat = picks.stream().mapToDouble(ScoredAttraction::lat).average().orElse(onsens.get(0).lat());
        double lng = picks.stream().mapToDouble(ScoredAttraction::lng).average().orElse(onsens.get(0).lng());
        ScoredAttraction onsen = onsens.stream().max(Comparator.comparingDouble(o -> o.score()
                - GeoUtils.distanceMeters(lat, lng, o.lat(), o.lng()) / 1000.0 * DISTANCE_PENALTY_PER_KM)).orElseThrow();

        // 바꿀 자리: 꼭 가는 곳이 아닌 곳 중 점수가 가장 낮은 곳 (모두 꼭 가는 곳이면 마지막 자리)
        int replace = -1;
        for (int i = picks.size() - 1; i >= 0; i--) {
            if (!picks.get(i).attraction().isMustSee()) {
                replace = i;
                break;
            }
        }
        if (picks.size() < daytime) replace = -1;   // 자리가 남으면 바꾸지 않고 더한다
        double top = picks.stream().filter(p -> !p.attraction().isMustSee()).mapToDouble(ScoredAttraction::score).max()
                .orElse(onsen.score());
        ScoredAttraction boosted = new ScoredAttraction(onsen.attraction(), onsen.zone(), Math.max(onsen.score(), top + 0.01));

        List<ScoredAttraction> result = new ArrayList<>(picks);
        ScoredAttraction removed = null;
        if (replace >= 0) {
            removed = result.remove(replace);
        } else if (result.size() >= daytime) {
            removed = result.remove(result.size() - 1);
        }
        result.add(boosted);
        result.sort(Comparator.comparingDouble(ScoredAttraction::score).reversed());
        // 나머지 후보는 예비로 뒤에 (뺀 곳 포함, 다른 온천은 빼서 하루 하나만)
        if (removed != null) result.add(removed);
        for (ScoredAttraction c : candidates.subList(n, candidates.size())) {
            if (!isOnsen(c)) result.add(c);
        }
        return new DayZone(day.dayNumber(), day.date(), day.zone(), result, day.partner());
    }
}

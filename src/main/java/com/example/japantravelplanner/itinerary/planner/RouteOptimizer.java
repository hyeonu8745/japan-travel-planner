package com.example.japantravelplanner.itinerary.planner;

import com.example.japantravelplanner.itinerary.candidate.DayZone;
import com.example.japantravelplanner.itinerary.candidate.NightSpots;
import com.example.japantravelplanner.itinerary.candidate.ScoredAttraction;
import com.example.japantravelplanner.itinerary.travel.TravelLeg;
import com.example.japantravelplanner.itinerary.travel.TravelMatrix;
import com.example.japantravelplanner.itinerary.travel.TravelPoint;
import com.example.japantravelplanner.itinerary.travel.TravelTimeService;
import com.example.japantravelplanner.trip.entity.TravelPace;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * 하루의 관광지 방문 순서를 정한다 (TSP).
 *
 * 1. 저녁 후 야경 장소(NightSpotPlanner가 여행 전체를 보고 정한 곳)를 후보에서 뺀다 (낮 관광지 수는 그대로).
 *    다른 날 야경으로 잡힌 곳도 낮 후보에서 빼고, 야경이 전망대인 날은 다른 전망대를 낮에 넣지 않는다
 * 2. 남은 후보 상위 perDay곳을 숙소에서 출발하는 모든 순서(최대 5! = 120가지)로 비교해
 *    이동 시간 합이 가장 짧은 순서를 고른다. 끝은 야경 장소가 있으면 그곳, 없으면 숙소로 돌아오는 것까지 계산
 * 3. 앞에서 오전 개수만큼 자르면 오전/오후
 *
 * 관광지가 많아야 5곳이라 모든 경우를 비교해도 충분히 빠르고, 항상 최적이 나온다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RouteOptimizer {

    static final int MAX_STOPS = 7;               // 7! = 5,040. 이 이상은 받지 않음

    private final TravelTimeService travelTimeService;

    /** 야경 없이 (야경 관심사가 없거나 그날 야경 장소가 없는 경우) */
    public DayRoute optimize(DayZone day, TravelPoint hotel, TravelPace pace, TravelOptions options) {
        return optimize(day, hotel, pace, options, null, Set.of());
    }

    /**
     * @param night    저녁 뒤 야경 장소. 없으면 null
     * @param reserved 다른 날 야경으로 잡힌 관광지 id (낮 후보에서 뺀다)
     */
    public DayRoute optimize(DayZone day, TravelPoint hotel, TravelPace pace, TravelOptions options,
                             ScoredAttraction night, Set<Long> reserved) {
        return optimize(day, hotel, pace, options, night, reserved, pace.attractionsPerDay() + (night == null ? 0 : 1), true);
    }

    /**
     * @param limit      그날 관광지 수 (야경 장소 포함). 낮 관광지는 limit − (야경이 있으면 1)
     * @param withSpares false면 예비 후보를 넘기지 않는다 (저녁 전 빈 시간을 관광지로 채우지 않음, 11-22)
     */
    public DayRoute optimize(DayZone day, TravelPoint hotel, TravelPace pace, TravelOptions options,
                             ScoredAttraction night, Set<Long> reserved, int limit, boolean withSpares) {
        // ① 낮 후보: 야경 장소와 다른 날 야경 장소를 빼고, 야경이 전망대면 다른 전망대도 뺀다
        //    (예비로 두면 빈 시간 채우기에서 다시 낮에 들어가 낮·밤 모두 전망대가 된다)
        // 12-04 동선 점검: 산 전망대(摩耶山 掬星台 낮 → 六甲山 天覧台 야경)도 같은 전망대 반복이라 뺀다 (야경 종류 '전망대')
        boolean observatoryNight = night != null && isLookout(night.attraction());
        List<ScoredAttraction> pool = new ArrayList<>();
        for (ScoredAttraction c : day.candidates()) {
            Long id = c.attraction().getId();
            if (night != null && id.equals(night.attraction().getId())) continue;
            if (reserved.contains(id)) continue;
            if (observatoryNight && isLookout(c.attraction())) continue;
            pool.add(c);
        }
        if (pool.isEmpty() && night == null) {
            log.warn("[Route] DAY{} {} 관광지 후보 없음", day.dayNumber(), day.zone().getLabel());
            return DayRoute.empty(day);
        }

        // ② 낮 관광지와 예비 후보
        int perDay = Math.max(0, Math.min(limit - (night == null ? 0 : 1), pool.size()));
        List<ScoredAttraction> stops = pool.subList(0, perDay);
        List<ScoredAttraction> spares = withSpares ? List.copyOf(pool.subList(perDay, pool.size())) : List.of();

        // 이동 시간 표: 0 = 숙소, 1..n = 낮 관광지, n+1 = 야경 장소(있으면)
        List<TravelPoint> points = new ArrayList<>();
        points.add(hotel);
        stops.forEach(s -> points.add(toPoint(s)));
        if (night != null) points.add(toPoint(night));
        TravelMatrix matrix = travelTimeService.buildMatrix(points, options.mode(), options.walkThresholdMinutes());

        int end = night != null ? stops.size() + 1 : 0;
        int[] order = bestOrder(matrix, stops.size(), end);

        // ③ 순서대로 정리하고 오전/오후로 자르기
        List<ScoredAttraction> ordered = new ArrayList<>();
        List<TravelLeg> legs = new ArrayList<>();
        int prev = 0;
        for (int idx : order) {
            ordered.add(stops.get(idx - 1));
            legs.add(matrix.get(prev, idx));
            prev = idx;
        }
        TravelLeg endLeg = prev == end ? null : matrix.get(prev, end);
        int total = pathMinutes(matrix, order, end);

        int morningCount = Math.min(pace.getMorningCount(), ordered.size());
        DayRoute route = new DayRoute(day,
                List.copyOf(ordered.subList(0, morningCount)),
                List.copyOf(ordered.subList(morningCount, ordered.size())),
                night, spares, List.copyOf(legs), endLeg, total);

        log.info("[Route] DAY{} {} 오전 {} / 오후 {} / 야경 {} / 이동 {}분",
                day.dayNumber(), day.zone().getLabel(),
                names(route.morning()), names(route.afternoon()),
                night == null ? "-" : night.attraction().getName(), total);
        return route;
    }

    /** 건물 전망대이거나 야경 종류가 전망대인 곳 (산 전망대 포함) */
    static boolean isLookout(com.example.japantravelplanner.attraction.entity.Attraction a) {
        return NightSpots.isObservatory(a) || NightSpots.kindOf(a) == NightSpots.Kind.OBSERVATORY;
    }

    /**
     * 0번(출발)에서 시작해 1..stopCount번을 모두 한 번씩 들르고 end번에서 끝나는 가장 짧은 순서.
     * end가 0이면 출발지로 돌아오는 것까지 계산한다.
     * 이동 시간이 같으면 먼저 찾은 순서(점수 높은 관광지가 앞)를 유지한다.
     *
     * @return 방문할 번호(1..stopCount)의 순서
     */
    static int[] bestOrder(TravelMatrix matrix, int stopCount, int end) {
        if (stopCount > MAX_STOPS) {
            throw new IllegalArgumentException("관광지가 너무 많습니다: " + stopCount);
        }
        if (stopCount == 0) return new int[0];

        Search search = new Search(matrix, stopCount, end);
        search.permute(0, 0, 0);
        return search.best;
    }

    /** 숙소 → 순서대로 → 끝 지점까지 이동 분 합계 */
    static int pathMinutes(TravelMatrix matrix, int[] order, int end) {
        int total = 0;
        int prev = 0;
        for (int idx : order) {
            total += matrix.minutes(prev, idx);
            prev = idx;
        }
        return total + matrix.minutes(prev, end);
    }

    /** 모든 순서를 깊이 우선으로 만들며, 이미 최선보다 길어진 순서는 더 보지 않는다 */
    private static final class Search {
        private final TravelMatrix matrix;
        private final int stopCount;
        private final int end;
        private final int[] current;
        private final boolean[] used;
        private int[] best;
        private int bestCost = Integer.MAX_VALUE;

        Search(TravelMatrix matrix, int stopCount, int end) {
            this.matrix = matrix;
            this.stopCount = stopCount;
            this.end = end;
            this.current = new int[stopCount];
            this.used = new boolean[stopCount + 1];
        }

        /** 모든 순서를 깊이 우선으로 시도하고, 지금까지 최선보다 길어지면 그 갈래는 버린다 (가지치기) */
        void permute(int depth, int prev, int cost) {
            if (cost >= bestCost) return;
            if (depth == stopCount) {
                int total = cost + matrix.minutes(prev, end);
                if (total < bestCost) {
                    bestCost = total;
                    best = current.clone();
                }
                return;
            }
            for (int next = 1; next <= stopCount; next++) {
                if (used[next]) continue;
                used[next] = true;
                current[depth] = next;
                permute(depth + 1, next, cost + matrix.minutes(prev, next));
                used[next] = false;
            }
        }
    }

    /** 관광지 위치 */
    private static TravelPoint toPoint(ScoredAttraction s) {
        return new TravelPoint(s.attraction().getName(), s.lat(), s.lng());
    }

    /** 로그용 이름 목록 */
    private static List<String> names(List<ScoredAttraction> list) {
        return list.stream().map(s -> s.attraction().getName()).toList();
    }
}
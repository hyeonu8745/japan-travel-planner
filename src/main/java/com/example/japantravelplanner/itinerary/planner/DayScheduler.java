package com.example.japantravelplanner.itinerary.planner;

import com.example.japantravelplanner.global.util.GeoUtils;
import com.example.japantravelplanner.itinerary.candidate.DayZone;
import com.example.japantravelplanner.itinerary.candidate.ScoredAttraction;
import com.example.japantravelplanner.itinerary.travel.LegMode;
import com.example.japantravelplanner.itinerary.travel.TravelLeg;
import com.example.japantravelplanner.itinerary.travel.TravelMatrix;
import com.example.japantravelplanner.itinerary.travel.TravelPoint;
import com.example.japantravelplanner.itinerary.travel.TravelTimeService;
import com.example.japantravelplanner.restaurant.entity.Restaurant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 하루 일정에 시각을 붙인다.
 *
 * 순서: 숙소 → 오전 관광지 → 점심 → 오후 관광지 → 저녁 → 야경 장소
 * 시각: 이동 시간 + 10분 여유 → (식사는 시간대까지 대기) → 체류 시간
 *
 * 시간이 안 맞으면 고친다.
 *  - 점심이 13:30을 넘기면: 오전 관광지 중 점수 낮은 곳을 오후로 옮김 (오후에서 넘치면 아래 규칙으로 빠짐)
 *  - 저녁이 20:00을 넘기거나 하루가 끝나는 시각을 넘기면: 점수 낮은 관광지부터 제외
 *    (점심이 있으면 오후 → 오전 순서, 없으면 전체에서 점수 낮은 순). 제외해도 나아지지 않으면 야경 장소를 제외
 *
 * 뺀 관광지 중 지금 일정에 혼자 다시 들어갈 수 있는 곳은 되돌려 넣는다 (점수 높은 순)
 *  - 예: 짧은 마지막 날에 긴 박물관을 빼다가 짧은 장소까지 같이 빠져 하루가 비는 것을 막는다
 * 고친 뒤에도 저녁 전에 1시간 이상 비면(식사 시간대 대기) 예비 관광지를 끼워 넣는다
 *
 * 이동 시간 표는 하루에 한 번만 만든다 (Google 실시간 도보 조회가 켜져 있어도 호출은 한 번)
 * 하루 도보 거리 제한("하루 2km 이내 도보")이 있으면 탈것 표를 하나 더 만들어, 걸은 거리가 제한을 넘는 구간부터 탈것으로 바꾼다
 * 단, 끼워 넣어서 이동이 15분 넘게 늘어나는 예비는 쓰지 않는다 (멀리 돌아가는 일정 방지)
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DayScheduler {

    /** 이동마다 더하는 여유 시간 (길 찾기·신호·역 안에서 걷기) */
    static final int MOVE_BUFFER_MINUTES = 10;

    /** 저녁 전에 이만큼 이상 기다리면 예비 관광지로 채운다 */
    static final int FILL_IDLE_MINUTES = 60;

    /**
     * 예비 관광지를 끼워 넣어서 늘어나는 이동 시간의 상한(분). 이보다 많이 돌아가야 하면 그 예비는 쓰지 않는다.
     * (빈 시간을 채우려고 왔던 길을 되돌아가는 곳을 넣지 않게)
     */
    static final int MAX_FILL_DETOUR_MINUTES = 15;
    /** 빈 시간 채우기로 하루 이동이 이보다 늘면 넣지 않는다 */
    static final int MAX_FILL_DETOUR_METERS = 2500;

    private static final int MAX_REPAIRS = 40;
    /** 닫기 이 시간 전에는 들어가야 본다 (12-04 영업시간) */
    static final int MIN_OPEN_VISIT_MINUTES = 30;
    /** 뺀 곳을 다시 넣을 때 하루 이동이 이보다 늘면 넣지 않는다 */
    static final int RESTORE_MAX_EXTRA_METERS = 4000;
    /** 순서를 그대로 두고 시각만 다시 계산할 때 영업시간을 넘긴 곳이 있으면 */
    public static final String CLOSED_WARNING = "문 닫는 시간을 넘겨 도착하는 곳이 있어요.";

    private final TravelTimeService travelTimeService;

    /** 하루에 시각을 붙인다: 순서대로 이동 + 체류, 끼니 시간대 맞추기, 시간이 안 맞으면 옮기거나 빼고, 빈 시간은 예비 관광지로 채운다 */
    public ScheduledDay schedule(DayRoute route, DayMeals meals, DayWindow window,
                                 TravelPoint hotel, TravelOptions options, double stayMultiplier) {
        DayZone day = route.day();
        List<String> warnings = new ArrayList<>();
        List<DroppedStop> dropped = new ArrayList<>();

        if (window.isEmpty()) {
            warnings.add("도착·출발 시간 때문에 이 날은 일정을 넣을 수 없어요.");
            return new ScheduledDay(day.dayNumber(), day.date(), day.zone(), List.of(), dropped, warnings);
        }

        // ① 항목과 좌표 모으기 (좌표 번호 0 = 숙소)
        List<TravelPoint> points = new ArrayList<>();
        points.add(hotel);
        Plan plan = new Plan();
        for (ScoredAttraction a : route.morning()) {
            plan.morning.add(attractionItem(a, points, stayMultiplier, day.date()));
        }
        for (ScoredAttraction a : route.afternoon()) {
            plan.afternoon.add(attractionItem(a, points, stayMultiplier, day.date()));
        }
        plan.lunch = mealItem(StopType.LUNCH, meals.lunch(), points, stayMultiplier, warnings);
        plan.dinner = mealItem(StopType.DINNER, meals.dinner(), points, stayMultiplier, warnings);

        if (route.night() != null) {
            if (plan.dinner != null) {
                plan.night = nightItem(route.night(), points, stayMultiplier);
            } else {
                dropped.add(new DroppedStop(route.night().attraction().getName(), DropReason.NIGHT_WITHOUT_DINNER));
            }
        }

        List<Item> spares = new ArrayList<>();
        for (ScoredAttraction a : route.spares()) {
            spares.add(attractionItem(a, points, stayMultiplier, day.date()));
        }

        // 점심 식당이 그날 관광지 어디와도 멀면(섬·산처럼 근처에 식당이 없어 숙소 쪽에서 먹는 날)
        // 관광을 모두 마치고 나와서 늦은 점심 (11-29 사용자 결정: 미야지마는 섬에서 나와 늦은 점심)
        boolean lateLunch = plan.lunch != null && isLateLunch(route, meals);
        if (lateLunch) {
            plan.morning.addAll(plan.afternoon);
            plan.afternoon.clear();
            warnings.add("관광지 근처에 식당이 없어 관광을 마치고 나와서 늦은 점심을 먹어요.");
        }

        Context ctx = context(points, options, toMinutes(window.start()), toMinutes(window.end()),
                lateLunch ? LATE_LUNCH_LATEST : DayWindow.LUNCH_LATEST);

        // ② 시간이 안 맞으면 고치기
        List<Item> droppedItems = new ArrayList<>();
        for (int i = 0; i < MAX_REPAIRS; i++) {
            Sim sim = simulate(plan, ctx);

            // 늦은 점심 날은 관광을 점심 뒤로 옮기지 않는다 (섬에 다시 들어가게 된다)
            if (sim.lunchLate && !plan.morning.isEmpty() && !lateLunch) {
                plan = moveLowestMorningToAfternoon(plan, ctx);
                continue;
            }
            // 영업시간 밖 관광지: 순서를 바꿔서 맞출 수 있으면 바꾸고, 안 되면 그곳을 뺀다
            if (sim.closed > 0) {
                Plan reordered = reorderForHours(plan, sim, ctx, lateLunch);
                if (reordered != null) {
                    plan = reordered;
                    continue;
                }
                Plan next = dropClosed(plan, sim, dropped, droppedItems);
                if (next != null) {
                    plan = next;
                    continue;
                }
            }
            if (sim.dinnerLate || sim.endExceeded) {
                Plan next = dropOne(plan, sim, ctx, dropped, droppedItems);
                if (next != null) {
                    plan = next;
                    continue;
                }
            }
            break;   // 문제가 없거나, 더 고칠 수 없음
        }

        // ②-1 뺀 곳 중 혼자 다시 들어가는 곳은 되돌리기
        plan = restoreDropped(plan, droppedItems, ctx, dropped);

        // ②-2 하나도 못 넣은 짧은 날(마지막 날 체크아웃 뒤 두 시간 등)은 머무는 시간을 줄여서라도 한 곳 (12-05: 나고야 마지막 날이 비었다)
        if (plan.attractions().isEmpty()) plan = shortVisit(plan, droppedItems, ctx, dropped, warnings);

        // ③ 저녁 전에 시간이 많이 비면 예비 관광지로 채우기 (시간이 모자라 뺀 날은 건너뜀)
        if (dropped.stream().noneMatch(d -> d.reason() == DropReason.TIME_SHORTAGE)) {
            plan = fillIdleTime(plan, spares, ctx);
        }

        // ③-1 순서 다듬기: 넣고·빼고·되돌리는 동안 생긴 왔다 갔다를 이동이 줄어드는 쪽으로 (12-04 동선 점검)
        plan = tidyOrder(plan, ctx, lateLunch);

        // ④ 결과
        Sim finalSim = simulate(plan, ctx);
        if (finalSim.lunchLate) warnings.add("점심 시간이 " + toTime(ctx.lunchLatest) + "을 넘겼어요.");
        if (finalSim.dinnerLate) warnings.add("저녁 시간이 20:00을 넘겼어요.");
        if (finalSim.endExceeded) warnings.add("일정이 " + window.end() + "을 넘겨 끝나요.");

        List<ScheduledStop> stops = finalSim.timed.stream()
                .map(t -> new ScheduledStop(t.item.type, t.item.attraction, t.item.meal,
                        toTime(t.arrival), toTime(t.departure), t.departure - t.arrival, t.waited, t.leg))
                .toList();

        log.info("[Schedule] DAY{} {} / 빠진 곳 {} / {}", day.dayNumber(), day.zone().getLabel(),
                dropped.stream().map(DroppedStop::name).toList(),
                stops.stream().map(s -> s.arrival() + " " + s.name()).toList());
        return new ScheduledDay(day.dayNumber(), day.date(), day.zone(), stops, List.copyOf(dropped), List.copyOf(warnings));
    }

    // ── 순서는 그대로 두고 시각만 다시 계산 (식당 교체용) ──

    /** 다시 계산할 항목. point는 이동 시간 계산에 쓸 좌표, stayMinutes는 이미 정해진 체류 시간 */
    public record RetimeItem(StopType type, TravelPoint point, int stayMinutes, List<OpeningHours.Interval> hours) {

        /** 영업시간 모름 */
        public RetimeItem(StopType type, TravelPoint point, int stayMinutes) {
            this(type, point, stayMinutes, null);
        }
    }

    /** 다시 계산된 시각 (입력 항목과 같은 순서) */
    public record RetimedStop(LocalTime arrival, LocalTime departure, int waitMinutes, TravelLeg travelIn) {
    }

    /** @param warnings 시간이 안 맞는 경우의 안내 문장 (관광지를 빼거나 옮기지는 않는다) */
    public record Retimed(List<RetimedStop> stops, List<String> warnings) {
    }

    /**
     * 정해진 순서 그대로 시각만 다시 계산한다. 식당을 바꿨을 때처럼 장소 하나만 달라진 일정에 쓴다.
     * 처음 만들 때와 같은 규칙(이동 + 10분 여유, 식사 시간대 대기)을 쓰지만, 시간이 모자라도 관광지를 빼지 않고
     * 안내 문장으로만 알린다. 사용자가 고른 일정을 서버가 마음대로 줄이면 안 되기 때문이다.
     */
    public Retimed retime(List<RetimeItem> items, LocalTime windowStart, LocalTime windowEnd,
                          TravelPoint hotel, TravelOptions options) {
        List<TravelPoint> points = new ArrayList<>();
        points.add(hotel);
        List<Item> sequence = new ArrayList<>();
        for (RetimeItem item : items) {
            int index = points.size();
            points.add(item.point());
            Item it = new Item(item.type(), null, null, index, item.stayMinutes(), 0);
            it.hours = item.hours();
            sequence.add(it);
        }

        Sim sim = simulateSequence(sequence, context(points, options, toMinutes(windowStart), toMinutes(windowEnd),
                DayWindow.LUNCH_LATEST));

        List<String> warnings = new ArrayList<>();
        if (sim.lunchLate) warnings.add("점심 시간이 13:30을 넘겼어요.");
        if (sim.dinnerLate) warnings.add("저녁 시간이 20:00을 넘겼어요.");
        if (sim.endExceeded) warnings.add("일정이 " + windowEnd + "을 넘겨 끝나요.");
        if (sim.closed > 0) warnings.add(CLOSED_WARNING);

        List<RetimedStop> stops = sim.timed.stream()
                .map(t -> new RetimedStop(toTime(t.arrival), toTime(t.departure), t.waited, t.leg))
                .toList();
        return new Retimed(stops, List.copyOf(warnings));
    }

    // ── 시간 계산 ──

    /**
     * 이동 시간 표. 하루 도보 제한이 있으면 걷는 기준 0분으로 만든 탈것 표도 같이 둔다
     * (탈것 표도 아주 가까운 곳은 걷는 쪽이 빨라서 걷기로 남는다)
     */
    private Context context(List<TravelPoint> points, TravelOptions options, int start, int end, int lunchLatest) {
        TravelMatrix matrix = travelTimeService.buildMatrix(points, options.mode(), options.walkThresholdMinutes());
        if (options.dailyWalkMeters() == null) {
            return new Context(matrix, null, Integer.MAX_VALUE, start, end, lunchLatest);
        }
        TravelMatrix rides = travelTimeService.buildMatrix(points, options.mode(), 0);
        return new Context(matrix, rides, options.dailyWalkMeters(), start, end, lunchLatest);
    }

    /** 계획대로 하루를 보냈을 때의 시각표와 문제점 */
    static Sim simulate(Plan plan, Context ctx) {
        return simulateSequence(plan.sequence(), ctx);
    }

    /** 정해진 순서 그대로 하루를 보냈을 때의 시각표와 문제점 */
    static Sim simulateSequence(List<Item> sequence, Context ctx) {
        List<Timed> timed = new ArrayList<>();
        boolean lunchLate = false;
        boolean dinnerLate = false;
        int closed = 0;
        int now = ctx.start;
        int prev = 0;
        int walked = 0;

        for (Item item : sequence) {
            TravelLeg leg = ctx.matrix.get(prev, item.pointIndex);
            // 하루 도보 제한: 이 구간까지 걸으면 넘는 경우 탈것으로
            if (leg.mode() == LegMode.WALK && ctx.rides != null && walked + leg.distanceMeters() > ctx.walkBudget) {
                leg = ctx.rides.get(prev, item.pointIndex);
            }
            if (leg.mode() == LegMode.WALK) walked += leg.distanceMeters();
            int arrive = now + leg.minutes() + MOVE_BUFFER_MINUTES;
            int begin = arrive;

            if (item.type == StopType.LUNCH) {
                begin = Math.max(arrive, DayWindow.LUNCH_EARLIEST);
                if (begin > ctx.lunchLatest) lunchLate = true;
            } else if (item.type == StopType.DINNER) {
                begin = Math.max(arrive, DayWindow.DINNER_EARLIEST);
                if (begin > DayWindow.DINNER_LATEST) dinnerLate = true;
            }

            int departure = begin + item.stay;
            if (item.hours != null) {
                // 영업시간: 열기 전이면 기다리고, 닫기 MIN_OPEN_VISIT 분 전까지 못 들어가면 문제, 닫는 시각에는 나온다
                OpeningHours.Interval open = item.hours.stream()
                        .filter(h -> h.close() - MIN_OPEN_VISIT_MINUTES >= arrive).findFirst().orElse(null);
                if (open == null) {
                    closed++;
                } else {
                    begin = Math.max(arrive, open.open());
                    departure = Math.min(begin + item.stay, open.close());
                }
            }
            timed.add(new Timed(item, begin, begin - arrive, departure, leg));
            now = departure;
            prev = item.pointIndex;
        }
        return new Sim(timed, lunchLate, dinnerLate, now > ctx.end, now, closed);
    }

    // ── 고치기 ──

    /** 오전 관광지 중 점수가 가장 낮은 곳을 오후로 옮긴다. 오후에서 하루가 가장 일찍 끝나는 자리에 넣음 */
    private Plan moveLowestMorningToAfternoon(Plan plan, Context ctx) {
        Item lowest = ascendingByScore(plan.morning).get(0);
        Plan base = plan.without(lowest);

        Plan best = null;
        int bestEnd = Integer.MAX_VALUE;
        for (int position = 0; position <= base.afternoon.size(); position++) {
            Plan trial = base.withAfternoonInserted(lowest, position);
            int end = simulate(trial, ctx).end;
            if (end < bestEnd) {
                bestEnd = end;
                best = trial;
            }
        }
        log.debug("[Schedule] 점심이 늦어 오전 관광지를 오후로 이동: {}", lowest.attraction.attraction().getName());
        return best;
    }

    /**
     * 꼭 가는 곳이 아닌 곳 → 점수 낮은 관광지부터 (오전·오후 상관없이) 하나씩 빼보고, 문제가 줄어드는 첫 번째를 고른다.
     * 어떤 관광지를 빼도 나아지지 않으면(식사 시간 대기 때문 등) 야경 장소를 뺀다.
     * 더 뺄 것이 없으면 null
     */
    private Plan dropOne(Plan plan, Sim current, Context ctx, List<DroppedStop> dropped, List<Item> droppedItems) {
        // 오전·오후 상관없이 꼭 가는 곳이 아닌 곳 → 점수 낮은 곳부터 (11-29: 오후부터 빼서 신주쿠교엔이 빠지고
        // 오전의 약한 곳이 남았다). 같은 점수면 오후 것부터
        List<Item> all = new ArrayList<>(plan.afternoon);
        all.addAll(plan.morning);
        List<Item> candidates = new ArrayList<>(all.stream()
                .sorted(Comparator.comparing((Item i) -> Boolean.TRUE.equals(i.attraction.attraction().getMustSee()))
                        .thenComparingDouble(i -> i.attraction.score()))
                .toList());
        if (plan.night != null) candidates.add(plan.night);

        for (Item candidate : candidates) {
            Plan trial = plan.without(candidate);
            if (isBetter(simulate(trial, ctx), current)) {
                dropped.add(new DroppedStop(candidate.attraction.attraction().getName(), DropReason.TIME_SHORTAGE));
                if (candidate != plan.night) droppedItems.add(candidate);
                return trial;
            }
        }
        return null;
    }

    /**
     * 시간이 모자라 뺀 관광지를 점수 높은 순으로 하나씩 다시 넣어본다. 문제(저녁 지연·하루 초과·점심 지연)가 생기지 않는
     * 자리가 있으면 하루가 가장 일찍 끝나는 자리에 넣고 '빠진 곳'에서 지운다. 야경 장소는 되돌리지 않는다.
     * 긴 곳부터 빼다 보면 짧은 곳까지 빠져 하루가 비는 경우를 막는다.
     */
    private Plan restoreDropped(Plan plan, List<Item> droppedItems, Context ctx, List<DroppedStop> dropped) {
        List<Item> remaining = new ArrayList<>(droppedItems);
        remaining.sort(Comparator.comparingDouble((Item item) -> item.score).reversed());
        boolean restored = true;
        while (restored) {
            restored = false;
            for (Item item : List.copyOf(remaining)) {
                Plan best = null;
                int bestEnd = Integer.MAX_VALUE;
                int baseMeters = routeMeters(plan, ctx);
                for (Plan trial : insertions(plan, item)) {
                    // 멀리 떨어진 곳을 되돌려 넣지 않는다 (12-04: 우메다 저녁에 天保山 왕복 15km)
                    // 하루가 비어 있으면 거리 상관없이 (혼자 들어가는 곳이라도 있는 게 낫다)
                    if (!plan.attractions().isEmpty() && routeMeters(trial, ctx) - baseMeters > RESTORE_MAX_EXTRA_METERS) continue;
                    Sim sim = simulate(trial, ctx);
                    if (sim.problems() == 0 && !sim.lunchLate && sim.end < bestEnd) {
                        bestEnd = sim.end;
                        best = trial;
                    }
                }
                Item swappedOut = null;
                if (best == null && isMustSee(item)) {
                    // 꼭 가는 곳은 자리가 없으면 꼭 가는 곳이 아닌 곳 하나와 바꿔본다 (점수 낮은 곳부터)
                    // 11-29: 마지막 날 신주쿠교엔(오후)이 빠지고 오전의 약한 곳이 남았다
                    for (Item weak : ascendingByScore(plan.attractions())) {
                        if (isMustSee(weak)) continue;
                        Plan base = plan.without(weak);
                        int weakBase = routeMeters(base, ctx);
                        for (Plan trial : insertions(base, item)) {
                            if (!base.attractions().isEmpty() && routeMeters(trial, ctx) - weakBase > RESTORE_MAX_EXTRA_METERS) continue;
                            Sim sim = simulate(trial, ctx);
                            if (sim.problems() == 0 && !sim.lunchLate && sim.end < bestEnd) {
                                bestEnd = sim.end;
                                best = trial;
                            }
                        }
                        if (best != null) {
                            swappedOut = weak;
                            break;
                        }
                    }
                }
                if (best != null) {
                    plan = best;
                    remaining.remove(item);
                    String name = item.attraction.attraction().getName();
                    dropped.removeIf(d -> d.name().equals(name)
                            && (d.reason() == DropReason.TIME_SHORTAGE || d.reason() == DropReason.CLOSED_HOURS));
                    if (swappedOut != null) {
                        dropped.add(new DroppedStop(swappedOut.attraction.attraction().getName(), DropReason.TIME_SHORTAGE));
                    }
                    log.debug("[Schedule] 뺀 관광지를 다시 넣음: {}", name);
                    restored = true;
                }
            }
        }
        return plan;
    }

    /** 짧게라도 둘러볼 만한 최소 시간 */
    static final int SHORT_VISIT_MIN_MINUTES = 40;

    /** 뺀 곳 중 점수 높은 곳부터, 머무는 시간을 3/4 · 1/2 · 최소로 줄여서 들어가는 첫 곳을 넣는다 */
    private Plan shortVisit(Plan plan, List<Item> droppedItems, Context ctx, List<DroppedStop> dropped, List<String> warnings) {
        List<Item> byScore = new ArrayList<>(droppedItems);
        byScore.sort(Comparator.comparingDouble((Item item) -> item.score).reversed());
        for (Item item : byScore) {
            for (int stay : List.of(item.stay * 3 / 4, item.stay / 2, SHORT_VISIT_MIN_MINUTES)) {
                if (stay < SHORT_VISIT_MIN_MINUTES || stay >= item.stay) continue;
                Item shorter = new Item(item.type, item.attraction, item.meal, item.pointIndex, stay, item.score);
                shorter.hours = item.hours;
                for (Plan trial : insertions(plan, shorter)) {
                    Sim sim = simulate(trial, ctx);
                    if (sim.problems() == 0 && !sim.lunchLate) {
                        String name = item.attraction.attraction().getName();
                        dropped.removeIf(d -> d.name().equals(name) && d.reason() == DropReason.TIME_SHORTAGE);
                        warnings.add("시간이 짧아 " + name + "은(는) " + stay + "분만 둘러봐요.");
                        log.debug("[Schedule] 짧게 넣음: {} {}분", name, stay);
                        return trial;
                    }
                }
            }
        }
        return plan;
    }

    /**
     * 늦은 점심을 허용하는 시각 (관광을 마치고 나와서 먹는 날). 미야지마는 신사 + 미센(로프웨이 2시간)을 보고
     * 숙소 쪽으로 돌아오면 15시를 넘긴다 (11-29)
     */
    static final int LATE_LUNCH_LATEST = 16 * 60;

    /**
     * 관광을 모두 마치고 나와서 먹는 늦은 점심인지: 점심 식당이 그날 모든 낮 관광지에서 3km 넘게 떨어졌다
     * (섬·산처럼 근처에 식당이 없어 숙소 쪽에서 찾은 날)
     */
    public static boolean isLateLunch(DayRoute route, DayMeals meals) {
        if (meals.lunch() == null || !meals.lunch().found()) return false;
        Restaurant r = meals.lunch().chosen().restaurant();
        List<ScoredAttraction> stops = route.daytime();
        if (r.getLocation() == null || stops.isEmpty()) return false;
        double lat = r.getLocation().getY(), lng = r.getLocation().getX();
        return stops.stream().allMatch(a ->
                GeoUtils.distanceMeters(lat, lng, a.lat(), a.lng()) > MealPlanner.HOTEL_FALLBACK_METERS);
    }

    private static boolean isMustSee(Item item) {
        return item.attraction != null && Boolean.TRUE.equals(item.attraction.attraction().getMustSee());
    }

    /** 관광지 하나를 넣을 수 있는 모든 자리 (점심이 있으면 점심 앞·뒤 모두) */
    private static List<Plan> insertions(Plan plan, Item item) {
        List<Plan> result = new ArrayList<>();
        for (int position = 0; position <= plan.morning.size(); position++) {
            Plan p = plan.copy();
            p.morning.add(position, item);
            result.add(p);
        }
        if (plan.lunch != null) {
            for (int position = 0; position <= plan.afternoon.size(); position++) {
                result.add(plan.withAfternoonInserted(item, position));
            }
        }
        return result;
    }

    /**
     * 저녁 식사 대기가 길면 예비 관광지(점수 높은 순)를 오후에 끼워 넣는다.
     * 문제가 생기지 않고 대기가 줄어드는 자리 중 이동이 가장 짧은 곳에 넣는다. 넣어도 안 되는 예비는 건너뜀
     */
    private Plan fillIdleTime(Plan plan, List<Item> spares, Context ctx) {
        for (Item spare : spares) {
            Sim current = simulate(plan, ctx);
            if (current.dinnerWait() < FILL_IDLE_MINUTES) break;

            Plan best = null;
            int bestTravel = Integer.MAX_VALUE;
            int baseMeters = routeMeters(plan, ctx);
            for (int position = 0; position <= plan.afternoon.size(); position++) {
                Plan trial = plan.withAfternoonInserted(spare, position);
                Sim sim = simulate(trial, ctx);
                // 12-04: 분 추정만 보면 7km 떨어진 곳(天保山)도 15분 안으로 잡혀 저녁 전에 왕복했다 → 거리도 본다
                boolean ok = sim.problems() == 0 && !sim.lunchLate && sim.dinnerWait() < current.dinnerWait()
                        && sim.travelMinutes() - current.travelMinutes() <= MAX_FILL_DETOUR_MINUTES
                        && routeMeters(trial, ctx) - baseMeters <= MAX_FILL_DETOUR_METERS;
                if (ok && sim.travelMinutes() < bestTravel) {
                    bestTravel = sim.travelMinutes();
                    best = trial;
                }
            }
            if (best != null) {
                log.debug("[Schedule] 저녁 전 대기가 길어 예비 관광지 추가: {}", spare.attraction.attraction().getName());
                plan = best;
            }
        }
        return plan;
    }

    /**
     * 관광지 하나를 다른 자리(오전·오후 어디든)로 옮기거나 같은 쪽 두 곳을 바꿔서 하루 이동 거리(숙소로 돌아가는 길 포함)가
     * 300m 넘게 줄면 바꾼다. 시간 문제(저녁 지연·하루 초과)가 늘거나 점심이 늦어지면 바꾸지 않는다. 더 줄지 않을 때까지 반복.
     * 12-04 동선 점검: 넣을 자리를 '하루가 가장 일찍 끝나는 곳'으로 고르면 18시 저녁 대기 때문에 여러 자리가 같아
     * 맨 앞 자리에 들어갔다 (海遊館 → 점심 → 通天閣 → 天保山(다시 바다 쪽) → ハルカス).
     * 늦은 점심 날(섬에서 나와 먹는 날)은 점심을 넘겨 옮기지 않는다
     */
    private Plan tidyOrder(Plan plan, Context ctx, boolean lateLunch) {
        Sim current = simulate(plan, ctx);
        int currentCost = routeMeters(plan, ctx);
        for (int round = 0; round < TIDY_ROUNDS; round++) {
            Plan best = null;
            Sim bestSim = null;
            int bestCost = currentCost - TIDY_MIN_GAIN_METERS;
            for (Plan trial : rearrangements(plan, lateLunch)) {
                Sim sim = simulate(trial, ctx);
                if (sim.problems() > current.problems() || lunchWorse(sim, current, ctx)) continue;
                if (sim.endExceeded && !current.endExceeded) continue;
                // 식사 시간을 기다리며 버리는 시간이 늘면 안 된다 (09:30 출발 → 점심집 앞에서 11:30까지 대기)
                if (sim.mealWait() > current.mealWait() + TIDY_MAX_EXTRA_WAIT_MINUTES) continue;
                // 아침 관광을 오후로 다 옮겨 09:50 부터 점심집 앞에서 기다리는 순서는 안 된다 (저녁 전 대기가 줄어도)
                if (sim.lunchWait() > current.lunchWait() + TIDY_MAX_EXTRA_WAIT_MINUTES) continue;
                int cost = routeMeters(trial, ctx);
                if (cost < bestCost) {
                    best = trial;
                    bestSim = sim;
                    bestCost = cost;
                }
            }
            if (best == null) break;
            plan = best;
            current = bestSim;
            currentCost = bestCost;
        }
        return plan;
    }

    static final int TIDY_ROUNDS = 6;
    /** 순서를 바꿔 식사 대기가 이보다 많이 늘면 바꾸지 않는다 */
    static final int TIDY_MAX_EXTRA_WAIT_MINUTES = 15;
    /** 영업시간에 맞추려고 순서를 바꿀 때 점심 대기가 이보다 많이 늘면 그 순서는 쓰지 않는다 (그때는 그곳을 뺀다) */
    static final int HOURS_MAX_EXTRA_LUNCH_WAIT_MINUTES = 45;
    /** 이만큼은 줄어야 바꾼다 (작은 차이로 순서가 흔들리지 않게) */
    static final int TIDY_MIN_GAIN_METERS = 300;

    /**
     * 하루 이동 거리: 구간 거리 합 + 마지막 장소에서 출발점(숙소·도착역)으로 돌아가는 길.
     * 분이 아니라 거리로 본다: 대중교통 추정 분(기본 8분 + 거리)은 먼 곳을 먼저 갔다 되돌아오는 순서를
     * 더 짧게 보기도 해서 (숙소 → 2번째 → 3번째 → 1번째) 동선 다듬기 기준으로는 맞지 않다
     */
    private static int routeMeters(Plan plan, Context ctx) {
        int total = 0, prev = 0;
        for (Item item : plan.sequence()) {
            total += ctx.matrix.get(prev, item.pointIndex).distanceMeters();
            prev = item.pointIndex;
        }
        return total + (prev == 0 ? 0 : ctx.matrix.get(prev, 0).distanceMeters());
    }

    /** 관광지 하나 옮기기(모든 자리)와 같은 쪽 두 곳 바꾸기 */
    private static List<Plan> rearrangements(Plan plan, boolean lateLunch) {
        List<Plan> result = new ArrayList<>();
        for (Item item : plan.attractions()) {
            Plan base = plan.without(item);
            boolean inMorning = plan.morning.contains(item);
            for (int i = 0; i <= base.morning.size(); i++) {
                if (lateLunch && !inMorning) break;
                Plan p = base.copy();
                p.morning.add(i, item);
                result.add(p);
            }
            if (base.lunch != null || !inMorning) {
                for (int i = 0; i <= base.afternoon.size(); i++) {
                    if (lateLunch && inMorning) break;
                    result.add(base.withAfternoonInserted(item, i));
                }
            }
        }
        // 붙어 있는 두 곳을 같이 옮기기 (한 곳씩 옮기면 중간이 더 길어져서 못 넘는 경우: 海遊館·天保山 을 같이 오전으로)
        List<Item> seq = plan.attractions();
        for (int i = 0; i + 1 < seq.size(); i++) {
            Item x = seq.get(i), y = seq.get(i + 1);
            boolean sameSide = plan.morning.contains(x) == plan.morning.contains(y);
            if (!sameSide) continue;
            Plan base = plan.without(x).without(y);
            boolean inMorning = plan.morning.contains(x);
            for (int k = 0; k <= base.morning.size(); k++) {
                if (lateLunch && !inMorning) break;
                Plan p = base.copy();
                p.morning.add(k, y);
                p.morning.add(k, x);
                result.add(p);
            }
            if (base.lunch != null || !inMorning) {
                for (int k = 0; k <= base.afternoon.size(); k++) {
                    if (lateLunch && inMorning) break;
                    Plan p = base.copy();
                    p.afternoon.add(k, y);
                    p.afternoon.add(k, x);
                    result.add(p);
                }
            }
        }
        for (List<Item> side : List.of(plan.morning, plan.afternoon)) {
            boolean morning = side == plan.morning;
            for (int i = 0; i < side.size(); i++) {
                for (int j = i + 1; j < side.size(); j++) {
                    Plan p = plan.copy();
                    List<Item> list = morning ? p.morning : p.afternoon;
                    Item t = list.get(i);
                    list.set(i, list.get(j));
                    list.set(j, t);
                    result.add(p);
                }
            }
        }
        return result;
    }

    /**
     * 점심이 더 나빠지는지: 점심 마감(13:30, 늦은 점심 날은 16:00)을 새로 넘기거나, 이미 넘긴 날은 더 늦어지면.
     * 12-04: 12:55 출발 날 점심이 13:31 로 1분 늦자 '이미 늦었으니' 관광지 둘을 점심 앞으로 옮겨 16:31 점심이 됐다
     */
    private static boolean lunchWorse(Sim trial, Sim current, Context ctx) {
        if (!trial.lunchLate) return false;
        if (!current.lunchLate) return true;
        return trial.lunchBegin() > Math.max(current.lunchBegin(), ctx.lunchLatest);
    }

    /** 영업시간 밖 관광지가 줄어드는 순서 바꾸기 중 이동이 가장 짧은 것 (점심이 새로 늦어지면 안 됨). 없으면 null */
    private Plan reorderForHours(Plan plan, Sim current, Context ctx, boolean lateLunch) {
        Plan best = null;
        int bestProblems = current.problems();
        int bestCost = Integer.MAX_VALUE;
        List<Plan> trials = new ArrayList<>();
        for (Plan trial : rearrangements(plan, lateLunch)) {
            Sim sim = simulate(trial, ctx);
            if (sim.lunchLate && !current.lunchLate && !lateLunch && sim.problems() < current.problems()) {
                // 일찍 닫는 곳을 앞으로 당기면 점심이 늦어질 때: 다른 오전 관광지 하나를 점심 뒤로 같이 옮겨 본다
                for (Item m : trial.morning) {
                    Plan base = trial.without(m);
                    for (int i = 0; i <= base.afternoon.size(); i++) trials.add(base.withAfternoonInserted(m, i));
                }
                continue;
            }
            trials.add(trial);
        }
        for (Plan trial : trials) {
            Sim sim = simulate(trial, ctx);
            if (lunchWorse(sim, current, ctx)) continue;
            if (sim.lunchWait() > current.lunchWait() + HOURS_MAX_EXTRA_LUNCH_WAIT_MINUTES) continue;
            int problems = sim.problems();
            if (problems > bestProblems || (problems == bestProblems && best == null)) continue;
            int cost = routeMeters(trial, ctx);
            if (problems < bestProblems || cost < bestCost) {
                best = trial;
                bestProblems = problems;
                bestCost = cost;
            }
        }
        return best;
    }

    /** 영업시간 안에 못 들르는 관광지 중 점수가 가장 낮은 곳을 뺀다 */
    private Plan dropClosed(Plan plan, Sim sim, List<DroppedStop> dropped, List<Item> droppedItems) {
        Item worst = null;
        for (Timed t : sim.timed) {
            if (t.item.type != StopType.ATTRACTION || t.item.hours == null) continue;
            boolean inside = t.item.hours.stream().anyMatch(h -> h.close() - MIN_OPEN_VISIT_MINUTES >= t.arrival - t.waited);
            if (inside) continue;
            if (worst == null || t.item.score < worst.score) worst = t.item;
        }
        if (worst == null) return null;
        dropped.add(new DroppedStop(worst.attraction.attraction().getName(), DropReason.CLOSED_HOURS));
        if (worst != plan.night) droppedItems.add(worst);
        return plan.without(worst);
    }

    /** 두 시뮬레이션 중 나은 쪽 (문제 수가 적고, 같으면 일찍 끝나는 쪽) */
    private static boolean isBetter(Sim candidate, Sim current) {
        int a = candidate.problems();
        int b = current.problems();
        return a < b || (a == b && candidate.end < current.end);
    }

    /** 점수 낮은 순 (뺄 때 낮은 것부터) */
    private static List<Item> ascendingByScore(List<Item> items) {
        List<Item> sorted = new ArrayList<>(items);
        sorted.sort(Comparator.comparingDouble(item -> item.score));
        return sorted;
    }

    // ── 항목 만들기 ──

    /** 관광지 → 시뮬레이션 항목 (이동 표에 위치를 더하고 체류 시간은 여행 속도 배율로) */
    private static Item attractionItem(ScoredAttraction a, List<TravelPoint> points, double multiplier) {
        return attractionItem(a, points, multiplier, null);
    }

    /** 그날 영업시간도 붙인다 (모르면 제한 없음) */
    private static Item attractionItem(ScoredAttraction a, List<TravelPoint> points, double multiplier, java.time.LocalDate date) {
        int index = points.size();
        points.add(new TravelPoint(a.attraction().getName(), a.lat(), a.lng()));
        int stay = StayTimes.of(a.attraction(), multiplier);
        Item item = new Item(StopType.ATTRACTION, a, null, index, stay, a.score());
        // 대표 야경 명소(浅草寺 등 경내·거리)는 본당이 닫아도 밖에서 보니 영업시간을 보지 않는다
        boolean openAfterHours = com.example.japantravelplanner.itinerary.candidate.NightSpots.isListed(a.attraction());
        item.hours = date == null || openAfterHours ? null : OpeningHours.on(a.attraction().getOpeningHours(), date).orElse(null);
        return item;
    }

    /** 저녁 뒤 야경 장소 (체류 시간이 낮과 다르다: StayTimes.nightBaseOf) */
    private static Item nightItem(ScoredAttraction a, List<TravelPoint> points, double multiplier) {
        int index = points.size();
        points.add(new TravelPoint(a.attraction().getName(), a.lat(), a.lng()));
        int stay = StayTimes.scaled(StayTimes.nightBaseOf(a.attraction().typesOrKind()), multiplier);
        Item item = new Item(StopType.ATTRACTION, a, null, index, stay, a.score());
        item.hours = nightHours(a.attraction());
        return item;
    }

    /**
     * 야경 장소의 밤 영업시간 ("10:00-21:00 (마지막 입장 20:30)" → 10:00~21:00. 닫기 30분 전까지 들어가야 하는 규칙은 낮과 같다).
     * '상시 개방'·'일몰~' 처럼 시각으로 시작하지 않으면 모름 (12-04: 21:00 에 닫는 スカイガーデン 에 20:32 도착해 80분)
     */
    static List<OpeningHours.Interval> nightHours(com.example.japantravelplanner.attraction.entity.Attraction a) {
        if (a.getNightInfo() == null || a.getNightInfo().getHours() == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(\\d{1,2}):(\\d{2})\\s*-\\s*(\\d{1,2}):(\\d{2})")
                .matcher(a.getNightInfo().getHours().trim());
        if (!m.find()) return null;
        int open = Integer.parseInt(m.group(1)) * 60 + Integer.parseInt(m.group(2));
        int close = Integer.parseInt(m.group(3)) * 60 + Integer.parseInt(m.group(4));
        if (close <= open) close += 24 * 60;
        return List.of(new OpeningHours.Interval(open, close));
    }

    /** 끼니가 없거나(시간대 없음) 식당 후보가 없으면 null */
    private static Item mealItem(StopType type, PlannedMeal planned, List<TravelPoint> points,
                                 double multiplier, List<String> warnings) {
        if (planned == null) return null;
        String label = type == StopType.LUNCH ? "점심" : "저녁";
        if (!planned.found()) {
            warnings.add(label + " 식당 후보를 찾지 못했어요. 조건을 조금 넓혀서 다시 찾아볼 수 있어요.");
            return null;
        }
        Restaurant r = planned.chosen().restaurant();
        int index = points.size();
        points.add(TravelPoint.of(r));
        int stay = StayTimes.scaled(type == StopType.LUNCH ? StayTimes.LUNCH : StayTimes.DINNER, multiplier);
        return new Item(type, null, planned, index, stay, 0);
    }

    // ── 시각 변환 ──

    /** 시각 → 하루 분 */
    private static int toMinutes(LocalTime time) {
        return time.getHour() * 60 + time.getMinute();
    }

    /** 하루 분 → 시각 (00:00~23:59 사이로) */
    private static LocalTime toTime(int minutes) {
        int clamped = Math.min(Math.max(minutes, 0), 23 * 60 + 59);
        return LocalTime.of(clamped / 60, clamped % 60);
    }

    // ── 내부 자료 ──

    /**
     * @param rides      걷는 기준 0분으로 만든 탈것 표 (하루 도보 제한이 없으면 null)
     * @param walkBudget 하루에 걸을 최대 거리(미터)
     */
    private record Context(TravelMatrix matrix, TravelMatrix rides, int walkBudget, int start, int end, int lunchLatest) {
    }

    /** 일정 항목 하나. pointIndex는 이동 시간 표의 번호 */
    private static final class Item {
        final StopType type;
        final ScoredAttraction attraction;
        final PlannedMeal meal;
        final int pointIndex;
        final int stay;
        final double score;
        /** 그날 여는 시간 (null = 모름, 빈 목록 = 쉬는 날). 낮 관광지만 */
        List<OpeningHours.Interval> hours;

        Item(StopType type, ScoredAttraction attraction, PlannedMeal meal, int pointIndex, int stay, double score) {
            this.type = type;
            this.attraction = attraction;
            this.meal = meal;
            this.pointIndex = pointIndex;
            this.stay = stay;
            this.score = score;
        }
    }

    /** 하루 계획. 바꿀 때는 복사본을 만들어서 비교해보고 고른다 */
    private static final class Plan {
        List<Item> morning = new ArrayList<>();
        List<Item> afternoon = new ArrayList<>();
        Item lunch;
        Item dinner;
        Item night;

        /** 하루 순서: 오전 → 점심 → 오후 → 저녁 → 야경 */
        List<Item> sequence() {
            List<Item> all = new ArrayList<>(morning);
            if (lunch != null) all.add(lunch);
            all.addAll(afternoon);
            if (dinner != null) all.add(dinner);
            if (night != null) all.add(night);
            return all;
        }

        /** 오전·오후 관광지 (야경 제외) */
        List<Item> attractions() {
            List<Item> all = new ArrayList<>(morning);
            all.addAll(afternoon);
            return all;
        }

        /** 복사본 (목록은 새로 만들고 항목은 같이 쓴다) */
        Plan copy() {
            Plan p = new Plan();
            p.morning = new ArrayList<>(morning);
            p.afternoon = new ArrayList<>(afternoon);
            p.lunch = lunch;
            p.dinner = dinner;
            p.night = night;
            return p;
        }

        /** 그 항목을 뺀 복사본 */
        Plan without(Item item) {
            Plan p = copy();
            p.morning.remove(item);
            p.afternoon.remove(item);
            if (p.night == item) p.night = null;
            return p;
        }

        /** 오후 position 자리에 항목을 끼운 복사본 */
        Plan withAfternoonInserted(Item item, int position) {
            Plan p = copy();
            p.afternoon.add(position, item);
            return p;
        }
    }

    private record Timed(Item item, int arrival, int waited, int departure, TravelLeg leg) {
    }

    private record Sim(List<Timed> timed, boolean lunchLate, boolean dinnerLate, boolean endExceeded, int end, int closed) {

        /** 관광지를 빼서 고칠 수 있는 문제의 수 (점심 지연은 옮겨서 고치므로 제외). 영업시간 밖 관광지 수 포함 */
        int problems() {
            return (dinnerLate ? 1 : 0) + (endExceeded ? 1 : 0) + closed;
        }

        /** 점심 시간대를 기다린 시간 */
        int lunchWait() {
            return timed.stream().filter(t -> t.item.type == StopType.LUNCH).mapToInt(Timed::waited).sum();
        }

        /** 점심 시작 시각 (분, 점심이 없으면 0) */
        int lunchBegin() {
            return timed.stream().filter(t -> t.item.type == StopType.LUNCH).mapToInt(Timed::arrival).findFirst().orElse(0);
        }

        /** 점심·저녁 시간대를 기다린 시간 합 */
        int mealWait() {
            return timed.stream().filter(t -> t.item.type == StopType.LUNCH || t.item.type == StopType.DINNER)
                    .mapToInt(Timed::waited).sum();
        }

        /** 저녁 시간대를 기다린 시간 (저녁이 없으면 0) */
        int dinnerWait() {
            return timed.stream().filter(t -> t.item.type == StopType.DINNER).mapToInt(Timed::waited).sum();
        }

        /** 하루 이동 시간 합 (여유 10분 제외) */
        int travelMinutes() {
            return timed.stream().mapToInt(t -> t.leg.minutes()).sum();
        }
    }
}

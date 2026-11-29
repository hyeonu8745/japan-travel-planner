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

    private static final int MAX_REPAIRS = 40;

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
            plan.morning.add(attractionItem(a, points, stayMultiplier));
        }
        for (ScoredAttraction a : route.afternoon()) {
            plan.afternoon.add(attractionItem(a, points, stayMultiplier));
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
            spares.add(attractionItem(a, points, stayMultiplier));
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

        // ③ 저녁 전에 시간이 많이 비면 예비 관광지로 채우기 (시간이 모자라 뺀 날은 건너뜀)
        if (dropped.stream().noneMatch(d -> d.reason() == DropReason.TIME_SHORTAGE)) {
            plan = fillIdleTime(plan, spares, ctx);
        }

        // ④ 결과
        Sim finalSim = simulate(plan, ctx);
        if (finalSim.lunchLate) warnings.add("점심 시간이 " + toTime(ctx.lunchLatest) + "을 넘겼어요.");
        if (finalSim.dinnerLate) warnings.add("저녁 시간이 20:00을 넘겼어요.");
        if (finalSim.endExceeded) warnings.add("일정이 " + window.end() + "을 넘겨 끝나요.");

        List<ScheduledStop> stops = finalSim.timed.stream()
                .map(t -> new ScheduledStop(t.item.type, t.item.attraction, t.item.meal,
                        toTime(t.arrival), toTime(t.departure), t.item.stay, t.waited, t.leg))
                .toList();

        log.info("[Schedule] DAY{} {} / 빠진 곳 {} / {}", day.dayNumber(), day.zone().getLabel(),
                dropped.stream().map(DroppedStop::name).toList(),
                stops.stream().map(s -> s.arrival() + " " + s.name()).toList());
        return new ScheduledDay(day.dayNumber(), day.date(), day.zone(), stops, List.copyOf(dropped), List.copyOf(warnings));
    }

    // ── 순서는 그대로 두고 시각만 다시 계산 (식당 교체용) ──

    /** 다시 계산할 항목. point는 이동 시간 계산에 쓸 좌표, stayMinutes는 이미 정해진 체류 시간 */
    public record RetimeItem(StopType type, TravelPoint point, int stayMinutes) {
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
            sequence.add(new Item(item.type(), null, null, index, item.stayMinutes(), 0));
        }

        Sim sim = simulateSequence(sequence, context(points, options, toMinutes(windowStart), toMinutes(windowEnd),
                DayWindow.LUNCH_LATEST));

        List<String> warnings = new ArrayList<>();
        if (sim.lunchLate) warnings.add("점심 시간이 13:30을 넘겼어요.");
        if (sim.dinnerLate) warnings.add("저녁 시간이 20:00을 넘겼어요.");
        if (sim.endExceeded) warnings.add("일정이 " + windowEnd + "을 넘겨 끝나요.");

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
            timed.add(new Timed(item, begin, begin - arrive, departure, leg));
            now = departure;
            prev = item.pointIndex;
        }
        return new Sim(timed, lunchLate, dinnerLate, now > ctx.end, now);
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
                for (Plan trial : insertions(plan, item)) {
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
                        for (Plan trial : insertions(base, item)) {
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
                    dropped.removeIf(d -> d.name().equals(name) && d.reason() == DropReason.TIME_SHORTAGE);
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
            for (int position = 0; position <= plan.afternoon.size(); position++) {
                Plan trial = plan.withAfternoonInserted(spare, position);
                Sim sim = simulate(trial, ctx);
                boolean ok = sim.problems() == 0 && !sim.lunchLate && sim.dinnerWait() < current.dinnerWait()
                        && sim.travelMinutes() - current.travelMinutes() <= MAX_FILL_DETOUR_MINUTES;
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
        int index = points.size();
        points.add(new TravelPoint(a.attraction().getName(), a.lat(), a.lng()));
        int stay = StayTimes.of(a.attraction(), multiplier);
        return new Item(StopType.ATTRACTION, a, null, index, stay, a.score());
    }

    /** 저녁 뒤 야경 장소 (체류 시간이 낮과 다르다: StayTimes.nightBaseOf) */
    private static Item nightItem(ScoredAttraction a, List<TravelPoint> points, double multiplier) {
        int index = points.size();
        points.add(new TravelPoint(a.attraction().getName(), a.lat(), a.lng()));
        int stay = StayTimes.scaled(StayTimes.nightBaseOf(a.attraction().typesOrKind()), multiplier);
        return new Item(StopType.ATTRACTION, a, null, index, stay, a.score());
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

    private record Sim(List<Timed> timed, boolean lunchLate, boolean dinnerLate, boolean endExceeded, int end) {

        /** 관광지를 빼서 고칠 수 있는 문제의 수 (점심 지연은 옮겨서 고치므로 제외) */
        int problems() {
            return (dinnerLate ? 1 : 0) + (endExceeded ? 1 : 0);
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

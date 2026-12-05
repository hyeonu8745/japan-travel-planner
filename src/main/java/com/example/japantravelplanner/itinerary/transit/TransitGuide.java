package com.example.japantravelplanner.itinerary.transit;

import com.example.japantravelplanner.global.util.GeoUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import com.example.japantravelplanner.trip.entity.TransitPreference;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 구간마다 대강의 대중교통 경로 찾기 (11-22 사용자 결정: "대강 보여 주는 느낌", 시간 계산은 지금 추정 그대로).
 *
 * - 앞 장소·다음 장소에서 걸어서 800m 안의 역(각 6곳까지)을 보고
 * - 한 노선으로 가면 직통, 아니면 두 노선이 같이 서는 역에서 한 번 갈아타기까지
 * - 고르는 순서 (11-23 사용자 결정): 환승 적은 것 → 걷는 거리 짧은 것(200m 단위) → 비교 값.
 *   직통이 역까지 1.5km 넘게 걸어야 하고 갈아타기가 덜 걸으면, 또는 직통이 30분 넘게 오래 걸리면 갈아타기
 * - 전철 우선·버스 우선(여행 조건, 11-29)이면 같은 환승 수 안에서 그 탈것만 타는 길을 먼저
 * - 비교 값(분) = 걷기(80m/분) + 타는 거리 ÷ 속도(철도 600m/분, 버스 250m/분) + 정거장마다 0.5분 + 갈아타기 10분 + 버스 3분
 *   + 화면에 보이기 나쁜 노선 이름 조금: 직통 운전 노선("京浜電鉄 - 都営浅草線快特 - …") 3분, 색이 없는 노선(국토수치정보 "1号線(御堂筋線)") 3분
 * - 특급·신칸센·라이너(따로 요금이 드는 열차)와 배는 시내 구간에 쓰지 않는다
 * - 직선 600m 미만이면 걷는 구간이라 찾지 않는다
 * - 800m 안에 맞는 역이 없으면 1.5km 까지 넓혀 보되, 그 길이 다 걷는 것보다 빠를 때만
 *
 * 노선은 DB(transit_routes·transit_stops, transit 프로필로 넣음)에서 처음 쓸 때 한 번 읽어 메모리에 둔다. 표가 비어 있으면 늘 빈 결과.
 */
@Slf4j
@Component
public class TransitGuide {

    static final double WALK_RADIUS = 800;
    /** 800m 안에서 못 찾으면 한 번 더 넓혀 본다 (역에서 먼 전망대·공원). 그래도 다 걷는 것보다 빠를 때만 */
    static final double WIDE_WALK_RADIUS = 1500;
    static final int NEAR_LIMIT = 6;
    static final int NEAR_POOL = 150;   // 12-02: 60 → 150 (아라시야마처럼 정류장이 촘촘하면 700m 의 JR 역이 60곳 안에 안 들었다)
    static final int EXTRA_RAIL = 3;
    static final int RAIL_STATIONS_PER_LINE = 2;
    static final double MIN_LEG_METERS = 600;
    static final double WALK_PER_MIN = 80;
    static final double RAIL_PER_MIN = 600;
    static final double BUS_PER_MIN = 250;
    static final double PER_STOP = 0.5;
    static final double TRANSFER = 10;
    static final double BUS_PENALTY = 3;
    static final double THROUGH_PENALTY = 3;
    static final double NO_COLOUR_PENALTY = 3;
    /** 직통이 역까지 이만큼 넘게 걸어야 하면 덜 걷는 갈아타기를 쓴다 (앞뒤 걷기 합, 11-23) */
    static final int LONG_WALK_METERS = 1500;
    /** 직통이 갈아타기보다 이만큼 넘게 오래 걸리면 갈아타기를 쓴다 (분) */
    static final double SLOW_DIRECT_MINUTES = 30;
    /** 같은 환승 수끼리 걷는 거리를 비교하는 단위 */
    static final int WALK_BUCKET_METERS = 200;
    private static final Pattern THROUGH_SERVICE = Pattern.compile(" - |直通|アクセス|エアポート");
    // 특급·신칸센 (열차 이름만 있는 노선 포함: のぞみ·ソニック 등)
    private static final Pattern PAID_EXPRESS = Pattern.compile("特急|新幹線|ライナー|ロマンスカー|はるか|ラピート|スカイライナー|成田エクスプレス"
            + "|Shinkansen|Limited Express|^(のぞみ|ひかり|こだま|みずほ|さくら|つばめ|はやぶさ|やまびこ|なすの|とき|たにがわ|かがやき|はくたか"
            + "|あさま|つるぎ|ソニック|にちりん|ゆふ|ゆふいんの森|かもめ|みどり|ハウステンボス|きらめき|かいおう|サンダーバード|しらさぎ|ひだ|しなの"
            + "|くろしお|こうのとり|きのさき|はまかぜ|スーパーはくと|あずさ|かいじ|ひたち|ときわ|踊り子|サフィール踊り子|スペーシア|けごん|きぬ"
            + "|ふじかわ|富士回遊|カムイ|すずらん|北斗|ライラック|おおぞら|とかち)");

    private final JdbcTemplate jdbc;
    private volatile TransitGraph graph;

    /** 생성자가 둘이라 Spring 이 쓸 쪽을 표시한다 (10-11 기동 사고와 같은 이유) */
    @Autowired
    public TransitGuide(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 테스트용: 그래프를 직접 준다 */
    public TransitGuide(TransitGraph graph) {
        this.jdbc = null;
        this.graph = graph;
    }

    /** 앞 장소 → 다음 장소의 대강의 경로. 가까운 역이 없거나 노선으로 이어지지 않으면 empty */
    public Optional<TransitPlan> plan(double fromLat, double fromLng, double toLat, double toLng) {
        return plan(fromLat, fromLng, toLat, toLng, TransitPreference.ANY);
    }

    /** @param preference 전철 우선·버스 우선 (11-29). 같은 환승 수 안에서 그 쪽을 먼저 고른다 */
    public Optional<TransitPlan> plan(double fromLat, double fromLng, double toLat, double toLng, TransitPreference preference) {
        TransitPreference pref = preference == null ? TransitPreference.ANY : preference;
        if (GeoUtils.distanceMeters(fromLat, fromLng, toLat, toLng) < MIN_LEG_METERS) return Optional.empty();
        TransitGraph g = graph();
        if (g.stationCount() == 0) return Optional.empty();
        return found(g, fromLat, fromLng, toLat, toLng, pref).map(f -> f.chosen().toPlan(g));
    }

    /** 고를 수 있는 경로 하나 (11-29) */
    public record RouteOption(String kind, String label, TransitPlan route) {
    }

    /** 경로 고르기 종류 */
    public static final String RECOMMENDED = "RECOMMENDED";
    public static final String LESS_WALK = "LESS_WALK";
    public static final String RAIL_ONLY = "RAIL_ONLY";
    public static final String WITH_BUS = "WITH_BUS";
    public static final String FASTER = "FASTER";
    static final int MAX_OPTIONS = 3;
    /** 걷기보다 시간을 먼저 보는 차이: 15분 넘게 빠르고, 더 걷는 게 500m 안 */
    static final double MUCH_FASTER_MINUTES = 15;
    static final int MUCH_FASTER_EXTRA_WALK = 500;
    /** 덜 걷는 길이라고 보여 줄 만한 차이 (m) */
    static final int LESS_WALK_METERS = 150;

    /**
     * 구간마다 고를 수 있는 경로 최대 3개 (11-26 사용자 결정, 7·8단계 A): 추천(plan 과 같은 것)을 맨 앞에,
     * 그다음 덜 걷는 길, 다른 탈것(추천이 버스를 타면 전철만, 아니면 버스 포함), 남으면 더 빠른 길.
     * 같은 노선 조합은 하나만, 추천보다 30분 넘게 오래 걸리는 길은 보여 주지 않는다. 이동 시간 계산에는 쓰지 않는다
     */
    public List<RouteOption> options(double fromLat, double fromLng, double toLat, double toLng, TransitPreference preference) {
        TransitPreference pref = preference == null ? TransitPreference.ANY : preference;
        if (GeoUtils.distanceMeters(fromLat, fromLng, toLat, toLng) < MIN_LEG_METERS) return List.of();
        TransitGraph g = graph();
        if (g.stationCount() == 0) return List.of();
        Optional<Found> found = found(g, fromLat, fromLng, toLat, toLng, pref);
        if (found.isEmpty()) return List.of();
        Candidate rec = found.get().chosen();
        List<Candidate> pool = found.get().byLines().values().stream()
                .filter(c -> c.cost <= rec.cost + SLOW_DIRECT_MINUTES)
                .filter(c -> c.cost < found.get().walkAllMinutes())
                .toList();

        List<Candidate> picked = new ArrayList<>(List.of(rec));
        List<String> kinds = new ArrayList<>(List.of(RECOMMENDED));
        java.util.function.BiConsumer<String, Optional<Candidate>> add = (kind, c) -> c.ifPresent(x -> {
            if (picked.size() < MAX_OPTIONS && picked.stream().noneMatch(p -> sameRoute(g, p, x))) {
                picked.add(x);
                kinds.add(kind);
            }
        });
        add.accept(LESS_WALK, pool.stream()
                .filter(c -> c.walkMeters() <= rec.walkMeters() - LESS_WALK_METERS)
                .min(java.util.Comparator.comparingInt(Candidate::walkMeters).thenComparingDouble(Candidate::cost)));
        boolean recBus = rec.buses() > 0;
        Optional<Candidate> other = pool.stream()
                .filter(c -> recBus ? c.buses() == 0 : c.buses() > 0)
                .reduce((x, y) -> better(y, x) ? y : x);
        if (recBus && other.isEmpty()) other = railFarther(g, fromLat, fromLng, toLat, toLng, rec, found.get().walkAllMinutes());
        add.accept(recBus ? RAIL_ONLY : WITH_BUS, other);
        add.accept(FASTER, pool.stream()
                .filter(c -> c.cost < rec.cost - 3)
                .min(java.util.Comparator.comparingDouble(Candidate::cost)));
        List<RouteOption> result = new ArrayList<>();
        for (int i = 0; i < picked.size(); i++) {
            result.add(new RouteOption(kinds.get(i), labelOf(kinds.get(i), picked.get(i)), picked.get(i).toPlan(g)));
        }
        return result;
    }

    /**
     * 추천이 버스인데 가까운 역(800m)으로는 전철 길이 없을 때, 1.5km 안의 역까지 넓혀 본 전철만 가는 길 (12-02).
     * 예: 교토역 → 기요미즈데라는 추천이 EX100번 버스지만, 기요미즈고조역(게이한)에서 내려 고조자카·기요미즈자카를
     * 걸어 오르는 길을 고르는 사람이 많다. 추천보다 30분 넘게 오래 걸리거나 다 걷는 것보다 느리면 보여 주지 않는다
     */
    private Optional<Candidate> railFarther(TransitGraph g, double fromLat, double fromLng, double toLat, double toLng,
                                            Candidate rec, double walkAllMinutes) {
        return search(g, fromLat, fromLng, toLat, toLng, WIDE_WALK_RADIUS, TransitPreference.RAIL, walkAllMinutes)
                .flatMap(f -> f.byLines().values().stream()
                        .filter(c -> c.buses() == 0)
                        .filter(c -> c.cost <= rec.cost + SLOW_DIRECT_MINUTES && c.cost < walkAllMinutes)
                        .reduce((x, y) -> better(y, x) ? y : x));
    }

    /** 두 데이터(OSM·국토수치정보)에 같은 노선이 따로 있어 역만 조금 다른 같은 길은 하나로 본다 */
    static final double SAME_STATION_METERS = 400;

    /**
     * 같은 길인지: 노선 조합이 같거나, 철도끼리 구간 수가 같고 타는 역·갈아타는 역·내리는 역이 서로 400m 안
     * (11-29: 난바 → 우메다가 "Osaka Metro御堂筋線"과 "1号線(御堂筋線)" 두 길로 나왔다)
     */
    static boolean sameRoute(TransitGraph g, Candidate x, Candidate y) {
        if (x.lines().equals(y.lines())) return true;
        // 버스는 번호가 다르면 다른 길이다 (205번·48번). 두 데이터에 겹쳐 들어간 건 철도뿐 (국토수치정보 보충)
        if (x.buses() > 0 || y.buses() > 0) return false;
        if ((x.transferA() == null) != (y.transferA() == null)) return false;
        if (!near(g, x.start()[0], y.start()[0]) || !near(g, x.end()[1], y.end()[1])) return false;
        if (x.transferA() == null) return true;
        int tx = g.line(x.transferA().line()).stations()[x.transferA().position()];
        int ty = g.line(y.transferA().line()).stations()[y.transferA().position()];
        return near(g, tx, ty);
    }

    private static boolean near(TransitGraph g, int a, int b) {
        TransitGraph.Station sa = g.station(a), sb = g.station(b);
        return GeoUtils.distanceMeters(sa.lat(), sa.lng(), sb.lat(), sb.lng()) <= SAME_STATION_METERS;
    }

    /** 화면 이름표: 추천 · 덜 걷는 길 · 전철만 · 버스 포함 · 더 빠른 길 (+ 환승 수) */
    static String labelOf(String kind, Candidate c) {
        String base = switch (kind) {
            case RECOMMENDED -> "추천";
            case LESS_WALK -> "덜 걷는 길";
            case RAIL_ONLY -> "전철만";
            case WITH_BUS -> "버스 포함";
            default -> "더 빠른 길";
        };
        return base + (c.transferA() == null ? " · 직통" : " · 1번 환승");
    }

    /** 찾은 결과: 고른 것, 노선 조합별 가장 나은 것, 다 걸었을 때 분 */
    private record Found(Candidate chosen, Map<String, Candidate> byLines, double walkAllMinutes) {
    }

    /** 가까운 역(800m)에서 찾고, 없으면 넓게(1.5km) — 넓게 찾은 길은 다 걷는 것보다 빠를 때만 */
    private Optional<Found> found(TransitGraph g, double fromLat, double fromLng, double toLat, double toLng, TransitPreference pref) {
        double walkAll = GeoUtils.distanceMeters(fromLat, fromLng, toLat, toLng) / WALK_PER_MIN;
        Optional<Found> near = search(g, fromLat, fromLng, toLat, toLng, WALK_RADIUS, pref, Double.MAX_VALUE);
        if (near.isPresent()) return near;
        return search(g, fromLat, fromLng, toLat, toLng, WIDE_WALK_RADIUS, pref, walkAll)
                .filter(f -> f.chosen().cost < walkAll)
                .filter(f -> !missesCloseRail(g, f.chosen(), fromLat, fromLng, toLat, toLng));
    }

    /** 바로 옆(400m)에 철도역이 있다고 보는 거리 */
    static final double CLOSE_RAIL_METERS = 400;

    /**
     * 넓게 찾은 길이 바로 옆 철도역을 두고 멀리서 타거나 내리는지 (12-02 전 도시 점검).
     * 갈아타기 한 번으로는 그 역에 못 가서 800m 넘게 떨어진 다른 역이 뽑힌 경우다 — 예: USJ 를 유니버설시티역(265m) 대신
     * 강 건너 朝潮橋(1.3km)에서 내림. 걸을 수 없는 길일 수 있어 경로를 보여 주지 않는다 (길찾기 링크만)
     */
    static boolean missesCloseRail(TransitGraph g, Candidate c, double fromLat, double fromLng, double toLat, double toLng) {
        return (c.start()[1] > WALK_RADIUS && railWithin(g, fromLat, fromLng, CLOSE_RAIL_METERS))
                || (c.end()[2] > WALK_RADIUS && railWithin(g, toLat, toLng, CLOSE_RAIL_METERS));
    }

    private static boolean railWithin(TransitGraph g, double lat, double lng, double meters) {
        for (int[] n : g.near(lat, lng, meters, NEAR_POOL)) {
            if (g.stopsAt(n[0]).stream().anyMatch(s -> !"bus".equals(g.line(s.line()).mode()) && usable(g.line(s.line())))) {
                return true;
            }
        }
        return false;
    }

    private Optional<Found> search(TransitGraph g, double fromLat, double fromLng, double toLat, double toLng, double radius,
                                   TransitPreference pref, double walkAllMinutes) {
        List<int[]> starts = usableNear(g, fromLat, fromLng, radius);
        List<int[]> ends = usableNear(g, toLat, toLng, radius);
        if (starts.isEmpty() || ends.isEmpty()) return Optional.empty();

        // 내릴 역 후보를 노선별로: 노선 번호 → [위치, 역, 걷기 거리]
        Map<Integer, List<int[]>> endsByLine = new HashMap<>();
        for (int[] e : ends) {
            for (TransitGraph.Stop s : g.stopsAt(e[0])) {
                if (usable(g.line(s.line()))) endsByLine.computeIfAbsent(s.line(), k -> new ArrayList<>()).add(new int[]{s.position(), e[0], e[1]});
            }
        }

        double directMeters = GeoUtils.distanceMeters(fromLat, fromLng, toLat, toLng);
        Candidate direct = null;     // 직통 중 가장 나은 것
        Candidate transfer = null;   // 한 번 갈아타기 중 가장 나은 것
        Map<String, Candidate> byLines = new HashMap<>();   // 노선 조합별 가장 나은 것 (경로 고르기용)
        for (int[] st : starts) {
            for (TransitGraph.Stop a : g.stopsAt(st[0])) {
                TransitGraph.Line lineA = g.line(a.line());
                if (!usable(lineA)) continue;
                // 직통
                for (int[] e : endsByLine.getOrDefault(a.line(), List.of())) {
                    if (e[0] == a.position() || pointless(g, st, e, directMeters)) continue;
                    double cost = walk(st[1]) + walk(e[2]) + ride(g, lineA, a.position(), e[0]);
                    Candidate c = new Candidate(cost, st, e, a, null, null, bus(lineA), 1);
                    if (better(c, direct, pref)) direct = c;
                    byLines.merge(c.lines(), c, (old, nw) -> better(nw, old) ? nw : old);
                }
                // 한 번 갈아타기: 노선 A 의 역마다 그 역에 서는 다른 노선 B 가 내릴 역에 가는지
                int[] seq = lineA.stations();
                for (int pos = 0; pos < seq.length; pos++) {
                    if (pos == a.position()) continue;
                    double rideA = ride(g, lineA, a.position(), pos);
                    double base = walk(st[1]) + rideA + TRANSFER;
                    // 걷기가 비슷하면 시간으로 고르니, 지금 가장 나은 갈아타기보다 한참 오래 걸리면 볼 필요가 없다
                    if (transfer != null && base >= transfer.cost + SLOW_DIRECT_MINUTES) continue;
                    for (TransitGraph.Stop b : g.stopsAt(seq[pos])) {
                        if (b.line() == a.line()) continue;
                        TransitGraph.Line lineB = g.line(b.line());
                        for (int[] e : endsByLine.getOrDefault(b.line(), List.of())) {
                            if (e[0] == b.position() || pointless(g, st, e, directMeters)) continue;
                            double cost = base + walk(e[2]) + ride(g, lineB, b.position(), e[0]);
                            Candidate c = new Candidate(cost, st, e, a, new TransitGraph.Stop(a.line(), pos),
                                    new TransitGraph.Stop(b.line(), b.position()), bus(lineA) + bus(lineB), 2);
                            if (better(c, transfer, pref)) transfer = c;
                            byLines.merge(c.lines(), c, (old, nw) -> better(nw, old) ? nw : old);
                        }
                    }
                }
            }
        }
        Candidate chosen = choose(direct, transfer, pref);
        return chosen == null ? Optional.empty() : Optional.of(new Found(chosen, byLines, walkAllMinutes));
    }

    /**
     * 직통과 갈아타기 중 고르기 (11-23 사용자 결정: 환승 적은 것 최우선).
     * 직통이 있으면 직통. 단 직통이 역까지 오래 걸어야 하고(합 1.5km 넘게) 갈아타기 쪽이 덜 걸으면,
     * 또는 직통이 갈아타기보다 30분 넘게 오래 걸리면(멀리 도는 버스 등) 갈아타기
     */
    static Candidate choose(Candidate direct, Candidate transfer) {
        return choose(direct, transfer, TransitPreference.ANY);
    }

    /**
     * 전철 우선·버스 우선이면 (11-29): 직통이 다른 쪽 탈것뿐이고 갈아타기가 원하는 탈것뿐이면 갈아타기.
     * 그 밖에는 환승 적은 것 우선 그대로
     */
    static Candidate choose(Candidate direct, Candidate transfer, TransitPreference pref) {
        if (direct == null) return transfer;
        if (transfer == null) return direct;
        if (pref != TransitPreference.ANY && direct.mismatches(pref) > 0 && transfer.mismatches(pref) == 0) return transfer;
        boolean longWalk = direct.walkMeters() > LONG_WALK_METERS && transfer.walkMeters() < direct.walkMeters();
        boolean muchSlower = direct.cost > transfer.cost + SLOW_DIRECT_MINUTES;
        return longWalk || muchSlower ? transfer : direct;
    }

    /**
     * 같은 환승 수끼리: 걷는 거리(200m 단위로 묶어서, 숙소·장소에 가까운 역) → 비교 값(타는 시간 등) 순.
     * 200m 단위로 묶는 건 몇십 m 차이로 훨씬 오래 걸리는 길을 고르지 않게
     */
    static boolean better(Candidate c, Candidate best) {
        return better(c, best, TransitPreference.ANY);
    }

    /** 전철 우선·버스 우선이면 원하는 탈것이 아닌 구간이 적은 것부터 (11-29) */
    static boolean better(Candidate c, Candidate best, TransitPreference pref) {
        if (best == null) return true;
        int mc = c.mismatches(pref), mb = best.mismatches(pref);
        if (mc != mb) return mc < mb;
        // 15분 넘게 빠르고 더 걷는 게 500m 안이면 빠른 길 (12-02: 교토역 → 아라시야마가 JR 대신 버스 21정거장이었다)
        if (c.cost + MUCH_FASTER_MINUTES < best.cost && c.walkMeters() - best.walkMeters() <= MUCH_FASTER_EXTRA_WALK) return true;
        if (best.cost + MUCH_FASTER_MINUTES < c.cost && best.walkMeters() - c.walkMeters() <= MUCH_FASTER_EXTRA_WALK) return false;
        int walkC = c.walkMeters() / WALK_BUCKET_METERS;
        int walkB = best.walkMeters() / WALK_BUCKET_METERS;
        if (walkC != walkB) return walkC < walkB;
        return c.cost < best.cost;
    }

    /**
     * 타도 소용없는 길 (12-02 전 도시 점검): 탄 역 근처(400m)로 다시 돌아와 내리거나(긴테쓰나라 → 신오미야 → 긴테쓰나라,
     * 가마쿠라 → 와다즈카 → 가마쿠라), 역까지·역에서 걷는 거리 합이 그냥 걸어가는 거리 이상인 길
     * (히로시마역 → 걸어서 이나리마치 → 히로시마역 → 걸어서 슛케이엔). 조금이라도 덜 걷게 해 주는 길은 남긴다
     */
    static final double POINTLESS_WALK_SHARE = 1.0;   // 12-02: 0.8 → 1.0 (걷기가 힘든 사람에게 시텐노지 → 덴노지 한 정거장 길이 사라졌다)

    static boolean pointless(TransitGraph g, int[] start, int[] end, double directMeters) {
        if (start[1] + end[2] >= directMeters * POINTLESS_WALK_SHARE) return true;
        TransitGraph.Station a = g.station(start[0]), b = g.station(end[1]);
        return GeoUtils.distanceMeters(a.lat(), a.lng(), b.lat(), b.lng()) <= SAME_STATION_METERS;
    }

    /** 비교 값 계산 중의 후보. transferA = 노선 A 에서 내리는 위치, transferB = 노선 B 에서 타는 위치 (직통이면 null) */
    record Candidate(double cost, int[] start, int[] end, TransitGraph.Stop board,
                     TransitGraph.Stop transferA, TransitGraph.Stop transferB, int buses, int segments) {

        /** 탈것 수 없이 (테스트): 전부 전철로 본다 */
        Candidate(double cost, int[] start, int[] end, TransitGraph.Stop board,
                  TransitGraph.Stop transferA, TransitGraph.Stop transferB) {
            this(cost, start, end, board, transferA, transferB, 0, transferA == null ? 1 : 2);
        }

        /** 노선 조합 (같은 노선을 다른 역에서 타는 길은 하나로 본다) */
        String lines() {
            return board.line() + (transferB == null ? "" : ">" + transferB.line());
        }

        /** 원하는 탈것이 아닌 구간 수 (상관없음이면 0) */
        int mismatches(TransitPreference pref) {
            return switch (pref) {
                case ANY -> 0;
                case RAIL -> buses;
                case BUS -> segments - buses;
            };
        }

        /** 앞 장소 → 타는 역 + 내리는 역 → 다음 장소 걷는 거리 */
        int walkMeters() {
            return start[1] + end[2];
        }

        TransitPlan toPlan(TransitGraph g) {
            TransitGraph.Station from = g.station(start[0]);
            TransitGraph.Station to = g.station(end[1]);
            List<TransitPlan.Segment> segments = new ArrayList<>();
            if (transferA == null) {
                segments.add(segment(g, board.line(), board.position(), end[0]));
            } else {
                segments.add(segment(g, board.line(), board.position(), transferA.position()));
                segments.add(segment(g, transferB.line(), transferB.position(), end[0]));
            }
            return new TransitPlan(from.name(), from.nameKo(), start[1], to.name(), to.nameKo(), end[2], List.copyOf(segments));
        }

        private static TransitPlan.Segment segment(TransitGraph g, int lineIndex, int fromPos, int toPos) {
            TransitGraph.Line line = g.line(lineIndex);
            TransitGraph.Station a = g.station(line.stations()[fromPos]);
            TransitGraph.Station b = g.station(line.stations()[toPos]);
            List<TransitPlan.Point> path = new ArrayList<>();
            // 지도 선: 쾌속·급행은 서는 역만 있어 40km 를 직선 몇 개로 그었다 (12-02, 오사카 → 교토 新快速 3정거장).
            // 같은 두 역을 지나는 다른 철도 노선(보통열차) 중 사이 역이 가장 많은 것의 역 순서로 긋는다. 정거장 수는 탄 노선 그대로
            // 돌아가는 길(순환선 반대쪽 등)은 안 쓰게 탄 노선 길이의 1.25배까지만
            int[] seq = line.stations();
            int pFrom = fromPos, pTo = toPos;
            TransitGraph.Line shapeOwner = line;
            // 버스도 같은 방식 (12-02: 급행 EX100번이 교토역 앞 → 기요미즈미치 2정거장이라 직선 하나로 그었다 → 206·86번 정류장 순서로).
            // 버스는 버스 노선끼리, 철도는 철도끼리만 빌린다
            boolean isBus = "bus".equals(line.mode());
            {
                double limit = length(g, seq, fromPos, toPos) * 1.25 + 200;
                for (TransitGraph.Stop st : g.stopsAt(seq[fromPos])) {
                    TransitGraph.Line other = g.line(st.line());
                    if ("bus".equals(other.mode()) != isBus) continue;
                    int[] os = other.stations();
                    for (int i = 0; i < os.length; i++) {
                        if (os[i] == line.stations()[toPos] && Math.abs(i - st.position()) > Math.abs(pTo - pFrom)
                                && length(g, os, st.position(), i) <= limit) {
                            if (line.shape() == null && other.shape() != null) shapeOwner = other;
                            seq = os;
                            pFrom = st.position();
                            pTo = i;
                        }
                    }
                }
            }
            int step = pTo >= pFrom ? 1 : -1;
            for (int pos = pFrom; ; pos += step) {
                TransitGraph.Station st = g.station(seq[pos]);
                path.add(new TransitPlan.Point(st.name(), st.nameKo(), round(st.lat()), round(st.lng())));
                if (pos == pTo) break;
            }
            // 탄 노선에 모양이 없으면(반대 방향 관계만 받았거나 국토수치정보 노선) 같은 두 역을 지나는 같은 종류 노선의 모양
            if (shapeOwner.shape() == null) {
                int alight = line.stations()[toPos];
                for (TransitGraph.Stop st : g.stopsAt(line.stations()[fromPos])) {
                    TransitGraph.Line other = g.line(st.line());
                    if (other.shape() == null || "bus".equals(other.mode()) != isBus) continue;
                    if (java.util.Arrays.stream(other.stations()).anyMatch(x -> x == alight)) {
                        shapeOwner = other;
                        break;
                    }
                }
            }
            // 노선 모양이 있으면 실제 선로·도로를 따라 (12-02 사용자: 정류장끼리 직선이 건물·강 위를 가로질렀다)
            List<TransitPlan.Point> shaped = shapePath(shapeOwner.shape() != null ? shapeOwner.shape() : line.shape(), a, b,
                    length(g, seq, pFrom, pTo));
            if (shaped != null) path = shaped;
            return new TransitPlan.Segment(line.name(), line.mode(), line.ref(), line.colour(), line.operator(),
                    a.name(), a.nameKo(), b.name(), b.nameKo(), Math.abs(toPos - fromPos), List.copyOf(path));
        }

        /** 역이 노선 모양에서 이만큼 안에 있어야 그 모양을 쓴다 */
        static final double SHAPE_SNAP_METERS = 250;

        /**
         * 노선 모양에서 두 역 사이를 잘라 지도 선으로 (12-02). 양 끝은 역 좌표, 가운데는 모양의 꼭짓점(이름 없음).
         * 역이 모양에서 250m 넘게 떨어졌거나, 자른 길이가 역을 이은 길이의 0.7~1.6배 밖이면(모양이 같은 곳을 두 번 지나
         * 엉뚱한 쪽을 잘랐을 때) null → 역을 이은 선. 순환선 모양은 반대쪽(이음매를 넘는 쪽)도 본다
         */
        static List<TransitPlan.Point> shapePath(double[][] shape, TransitGraph.Station a, TransitGraph.Station b,
                                                 double stationMeters) {
            if (shape == null || shape.length < 2) return null;
            // 꼭짓점이 아니라 선분에 내린 발로 맞춘다 (12-02: 모양을 10m 기준으로 줄여 꼭짓점이 드문드문이라, 꼭짓점으로 재면
            // 역 대부분이 250m 밖으로 나왔다. 선분 기준으로는 받은 노선 역 964곳이 모두 150m 안)
            double[] pa = project(shape, a.lat(), a.lng()), pb = project(shape, b.lat(), b.lng());
            if (pa[3] > SHAPE_SNAP_METERS || pb[3] > SHAPE_SNAP_METERS) return null;
            List<double[]> cut = between(shape, pa, pb, false);
            boolean closed = GeoUtils.distanceMeters(shape[0][0], shape[0][1], shape[shape.length - 1][0], shape[shape.length - 1][1]) < 300;
            if (closed && !fits(cut, stationMeters)) cut = between(shape, pa, pb, true);   // 이음매를 넘어 반대쪽으로
            if (cut.size() < 2 || !fits(cut, stationMeters)) return null;
            List<TransitPlan.Point> out = new ArrayList<>(cut.size() + 2);
            out.add(new TransitPlan.Point(a.name(), a.nameKo(), round(a.lat()), round(a.lng())));
            // 양 끝은 발 대신 역 좌표 (역은 선에서 150m 안이라 바로 잇는다)
            for (int i = 1; i < cut.size() - 1; i++) out.add(new TransitPlan.Point(null, null, round(cut.get(i)[0]), round(cut.get(i)[1])));
            out.add(new TransitPlan.Point(b.name(), b.nameKo(), round(b.lat()), round(b.lng())));
            return out;
        }

        /** 점을 모양에 내린 발: {선분 번호 + 비율(0~1), 위도, 경도, 거리 m} */
        static double[] project(double[][] shape, double lat, double lng) {
            double cos = Math.cos(Math.toRadians(lat));
            double[] best = null;
            for (int i = 1; i < shape.length; i++) {
                double ay = shape[i - 1][0], ax = shape[i - 1][1] * cos, by = shape[i][0], bx = shape[i][1] * cos;
                double py = lat, px = lng * cos, dy = by - ay, dx = bx - ax;
                double len2 = dx * dx + dy * dy;
                double t = len2 == 0 ? 0 : Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / len2));
                double fy = ay + t * dy, fx = (ax + t * dx) / cos;
                double d = GeoUtils.distanceMeters(lat, lng, fy, fx);
                if (best == null || d < best[3]) best = new double[]{i - 1 + t, fy, fx, d};
            }
            return best;
        }

        /** 두 발 사이의 모양 (발 → 사이 꼭짓점들 → 발). wrap 이면 닫힌 모양의 반대쪽으로 */
        private static List<double[]> between(double[][] shape, double[] pa, double[] pb, boolean wrap) {
            List<double[]> cut = new ArrayList<>();
            cut.add(new double[]{pa[1], pa[2]});
            double from = pa[0], to = pb[0];
            int n = shape.length - 1;   // 선분 수
            if (!wrap) {
                if (to >= from) for (int v = (int) Math.floor(from) + 1; v <= Math.ceil(to) - 1 && v <= n; v++) cut.add(shape[v]);
                else for (int v = (int) Math.ceil(from) - 1 + (from == Math.floor(from) ? 0 : 0); v >= Math.floor(to) + 1; v--) cut.add(shape[v]);
            } else if (to >= from) {   // 뒤로 가서 처음으로 넘어감
                for (int v = (int) Math.ceil(from) - 1; v >= 0; v--) cut.add(shape[v]);
                for (int v = n - 1; v >= Math.floor(to) + 1; v--) cut.add(shape[v]);
            } else {                   // 앞으로 가서 끝을 넘어감
                for (int v = (int) Math.floor(from) + 1; v <= n; v++) cut.add(shape[v]);
                for (int v = 1; v <= Math.ceil(to) - 1; v++) cut.add(shape[v]);
            }
            cut.add(new double[]{pb[1], pb[2]});
            return cut;
        }

        private static boolean fits(List<double[]> cut, double stationMeters) {
            double len = 0;
            for (int i = 1; i < cut.size(); i++) len += GeoUtils.distanceMeters(cut.get(i - 1)[0], cut.get(i - 1)[1], cut.get(i)[0], cut.get(i)[1]);
            return len >= stationMeters * 0.7 && len <= stationMeters * 1.6 + 300;
        }

        /** 노선의 두 위치 사이 역을 이은 길이 (m) */
        private static double length(TransitGraph g, int[] seq, int from, int to) {
            double sum = 0;
            int step = to >= from ? 1 : -1;
            for (int pos = from; pos != to; pos += step) {
                TransitGraph.Station x = g.station(seq[pos]), y = g.station(seq[pos + step]);
                sum += GeoUtils.distanceMeters(x.lat(), x.lng(), y.lat(), y.lng());
            }
            return sum;
        }

        /** 좌표는 소수 6자리 (약 10cm) */
        private static double round(double v) {
            return Math.round(v * 1_000_000d) / 1_000_000d;
        }
    }

    /** 걸어갈 수 있는 역 중 쓸 수 있는 노선이 서는 곳 (가까운 순 NEAR_LIMIT 곳). 신칸센 승강장처럼 따로 묶인 역은 건너뛴다 */
    private static List<int[]> usableNear(TransitGraph g, double lat, double lng, double radius) {
        List<int[]> result = new ArrayList<>();
        int extra = 0;
        Map<String, Integer> railLines = new HashMap<>();   // 철도 노선 이름 → 넣은 역 수
        for (int[] n : g.near(lat, lng, radius, NEAR_POOL)) {
            boolean usable = g.stopsAt(n[0]).stream().anyMatch(s -> usable(g.line(s.line())));
            if (!usable) continue;
            List<String> rails = g.stopsAt(n[0]).stream().map(s -> g.line(s.line()))
                    .filter(l -> usable(l) && !"bus".equals(l.mode())).map(TransitGraph.Line::name).toList();
            // 가까운 역 6곳 + 버스 정류장에 밀린 철도역 (교토 시내처럼 정류장이 촘촘한 곳).
            // 12-02: 철도역 수가 아니라 아직 없는 철도 노선의 가장 가까운 역을 넣는다 — 아라시야마는 란덴·도롯코 역이 먼저 차서
            // 786m 의 JR 사가아라시야마역(교토역 직통)이 빠지고 버스 19정거장이 나왔다
            // 같은 노선은 가까운 역 두 곳까지 (12-02: 기요미즈데라는 게이한 기온시조 1,247m·기요미즈고조 1,266m 가
            // 거의 같아, 한 곳만 넣으면 한 정거장 더 가는 기온시조로 바뀌었다 → 둘 다 넣고 비교 값으로)
            if (result.size() < NEAR_LIMIT) {
                result.add(n);
                rails.forEach(l -> railLines.merge(l, 1, Integer::sum));
            } else if (extra < EXTRA_RAIL * 2 && rails.stream().anyMatch(l -> railLines.getOrDefault(l, 0) < RAIL_STATIONS_PER_LINE)) {
                result.add(n);
                rails.forEach(l -> railLines.merge(l, 1, Integer::sum));
                extra++;
            }
        }
        return result;
    }

    private static int bus(TransitGraph.Line line) {
        return "bus".equals(line.mode()) ? 1 : 0;
    }

    /**
     * 응답을 만들 때 쓰는 경로 찾기 (11-29): 여행의 전철 우선·버스 우선을 붙여서 쓴다
     * ({@link com.example.japantravelplanner.itinerary.dto.ItineraryResponseDto.TransitLookup#with})
     */
    public com.example.japantravelplanner.itinerary.dto.ItineraryResponseDto.TransitLookup lookup() {
        return lookup(TransitPreference.ANY);
    }

    private com.example.japantravelplanner.itinerary.dto.ItineraryResponseDto.TransitLookup lookup(TransitPreference pref) {
        return new com.example.japantravelplanner.itinerary.dto.ItineraryResponseDto.TransitLookup() {
            @Override
            public Optional<TransitPlan> plan(double fromLat, double fromLng, double toLat, double toLng) {
                return TransitGuide.this.plan(fromLat, fromLng, toLat, toLng, pref);
            }

            @Override
            public List<RouteOption> options(double fromLat, double fromLng, double toLat, double toLng) {
                return TransitGuide.this.options(fromLat, fromLng, toLat, toLng, pref);
            }

            @Override
            public com.example.japantravelplanner.itinerary.dto.ItineraryResponseDto.TransitLookup with(TransitPreference preference) {
                return lookup(preference == null ? TransitPreference.ANY : preference);
            }
        };
    }

    private static double walk(int meters) {
        return meters / WALK_PER_MIN;
    }

    private static double ride(TransitGraph g, TransitGraph.Line line, int from, int to) {
        boolean bus = "bus".equals(line.mode());
        return g.rideMeters(line, from, to) / (bus ? BUS_PER_MIN : RAIL_PER_MIN)
                + Math.abs(to - from) * PER_STOP + (bus ? BUS_PENALTY : 0)
                + (THROUGH_SERVICE.matcher(line.name()).find() ? THROUGH_PENALTY : 0)
                + (line.colour() == null || line.colour().isBlank() ? NO_COLOUR_PENALTY : 0);
    }

    /** 시내 구간에 쓸 노선인지 (따로 요금이 드는 특급·신칸센은 뺀다) */
    static boolean usable(TransitGraph.Line line) {
        return line.name() != null && !PAID_EXPRESS.matcher(line.name()).find();
    }

    /** 노선 데이터가 있는지 (DB 표가 비었거나 못 읽었으면 false) */
    /**
     * 이름으로 역 찾기 (12-05, 채팅 "나고야역 근처에서 저녁"). 일본어·한국어·영어 이름, 끝의 "역·駅·Station"과 띄어쓰기는 무시.
     * 같은 이름이 여럿이면 near 에서 maxMeters 안의 가장 가까운 곳
     */
    public Optional<com.example.japantravelplanner.itinerary.travel.TravelPoint> station(String name, double nearLat, double nearLng, double maxMeters) {
        String q = stationKey(name);
        if (q.length() < 2) return Optional.empty();
        TravelGraphHolder best = null;
        TransitGraph g = graph();
        for (int i = 0; i < g.stationCount(); i++) {
            TransitGraph.Station st = g.station(i);
            if (!q.equals(stationKey(st.name())) && !q.equals(stationKey(st.nameKo())) && !q.equals(stationKey(st.nameEn()))) continue;
            double d = com.example.japantravelplanner.global.util.GeoUtils.distanceMeters(nearLat, nearLng, st.lat(), st.lng());
            if (d > maxMeters) continue;
            if (best == null || d < best.meters()) best = new TravelGraphHolder(st, d);
        }
        return best == null ? Optional.empty() : Optional.of(new com.example.japantravelplanner.itinerary.travel.TravelPoint(best.station().name(), best.station().lat(), best.station().lng()));
    }

    private record TravelGraphHolder(TransitGraph.Station station, double meters) {
    }

    /** 역 이름 비교용: 소문자, 띄어쓰기·가운뎃점 빼고, 끝의 역·駅·station 떼기 */
    static String stationKey(String name) {
        if (name == null) return "";
        String s = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFKC).toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[\\s・·()（）]", "");
        return s.replaceAll("(역|駅|えき|station|sta\\.?)$", "");
    }

    public boolean loaded() {
        return graph().stationCount() > 0;
    }

    /** 처음 쓸 때 DB에서 한 번 읽는다 */
    TransitGraph graph() {
        TransitGraph g = graph;
        if (g != null) return g;
        synchronized (this) {
            if (graph == null) graph = load();
            return graph;
        }
    }

    private TransitGraph load() {
        try {
            List<TransitGraph.StopRow> stops = jdbc.query(
                    "SELECT id, name, name_en, name_ko, lat, lng FROM public.transit_stops ORDER BY id",
                    (rs, n) -> new TransitGraph.StopRow(rs.getString(1), rs.getString(2), rs.getString(3),
                            rs.getString(4), rs.getDouble(5), rs.getDouble(6)));
            List<TransitGraph.RouteRow> routes = jdbc.query(
                    "SELECT id, mode, ref, line, operator, colour, stop_ids, shape FROM public.transit_routes ORDER BY id",
                    (rs, n) -> new TransitGraph.RouteRow(rs.getString(1), rs.getString(2), rs.getString(3),
                            rs.getString(4), rs.getString(5), rs.getString(6), Arrays.asList(rs.getString(7).split(",")),
                            rs.getString(8)));
            TransitGraph g = new TransitGraph(stops, routes);
            log.info("[Transit] 노선 {} · 역 {} 읽음", g.lineCount(), g.stationCount());
            return g;
        } catch (RuntimeException e) {
            log.warn("[Transit] 노선을 읽지 못해 경로 안내 없이 진행: {}", e.getClass().getSimpleName());
            return TransitGraph.EMPTY;
        }
    }
}

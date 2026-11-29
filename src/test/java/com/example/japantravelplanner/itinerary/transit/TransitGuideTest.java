package com.example.japantravelplanner.itinerary.transit;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 구간마다 대강의 대중교통 경로 (11-22). 작은 가짜 노선망으로 */
class TransitGuideTest {

    // 동서로 놓인 역 A(0) — B — C(환승) — D, C 에서 남북으로 C — E — F. 역 사이 약 1.1km (경도 0.012)
    private static TransitGraph.StopRow stop(String id, String name, double lat, double lng) {
        return new TransitGraph.StopRow(id, name, null, name.equals("C駅") ? "C역" : null, lat, lng);
    }

    private static final List<TransitGraph.StopRow> STOPS = List.of(
            stop("a", "A", 35.000, 139.000), stop("b", "B", 35.000, 139.012),
            stop("c1", "C駅", 35.000, 139.024), stop("c2", "C", 35.0005, 139.0242),   // 같은 역의 다른 노선 정차 지점
            stop("d", "D", 35.000, 139.036),
            stop("e", "E", 34.990, 139.0242), stop("f", "F", 34.980, 139.0242),
            stop("x", "A", 35.200, 139.000));   // 이름만 같은 먼 역

    private static TransitGraph.RouteRow route(String id, String mode, String line, String colour, String... stops) {
        return new TransitGraph.RouteRow(id, mode, null, line, "会社", colour, List.of(stops));
    }

    private final TransitGraph graph = new TransitGraph(STOPS, List.of(
            route("east", "subway", "東西線", "#009BBF", "a", "b", "c1", "d"),
            route("south", "subway", "南北線", "#00AC9B", "c2", "e", "f"),
            route("express", "train", "特急はやて", null, "a", "f")));
    private final TransitGuide guide = new TransitGuide(graph);

    @Test
    void 같은_이름이고_가까운_정차_지점은_한_역으로_묶고_먼_곳은_따로() {
        assertThat(graph.stationCount()).isEqualTo(7);   // C駅·C 는 하나, 먼 A 는 따로
        assertThat(TransitGraph.key("新宿駅")).isEqualTo(TransitGraph.key("新宿"));
        assertThat(TransitGraph.display("佐保小学校 (Saho)")).isEqualTo("佐保小学校");
    }

    @Test
    void 한_노선으로_가면_직통() {
        TransitPlan plan = guide.plan(35.0002, 139.0001, 35.0001, 139.0359).orElseThrow();

        assertThat(plan.fromStation()).isEqualTo("A");
        assertThat(plan.toStation()).isEqualTo("D");
        assertThat(plan.segments()).singleElement().satisfies(s -> {
            assertThat(s.line()).isEqualTo("東西線");
            assertThat(s.colour()).isEqualTo("#009BBF");
            assertThat(s.stops()).isEqualTo(3);
        });
        assertThat(plan.transferStation()).isNull();
        assertThat(plan.walkToMeters()).isLessThan(50);
    }

    @Test
    void 이어지지_않으면_같이_서는_역에서_한_번_갈아타고_특급은_쓰지_않는다() {
        TransitPlan plan = guide.plan(35.0, 139.0, 34.980, 139.0242).orElseThrow();

        assertThat(plan.segments()).extracting(TransitPlan.Segment::line).containsExactly("東西線", "南北線");
        assertThat(plan.transferStation()).isEqualTo("C駅");   // 먼저 들어온 정차 지점 이름
        assertThat(plan.segments().get(0).toKo()).isEqualTo("C역");
        assertThat(plan.segments().get(1).stops()).isEqualTo(2);
    }

    @Test
    void 가까운_구간이나_근처에_역이_없으면_찾지_않는다() {
        assertThat(guide.plan(35.0, 139.0, 35.0, 139.004)).isEmpty();     // 약 360m: 걷는 구간
        assertThat(guide.plan(35.0, 139.0, 35.5, 139.5)).isEmpty();       // 도착 근처에 역 없음
        assertThat(new TransitGuide(TransitGraph.EMPTY).plan(35.0, 139.0, 35.0, 139.036)).isEmpty();
    }

    @Test
    void 특급과_신칸센_열차_이름은_시내_구간에_쓰지_않는다() {
        assertThat(TransitGuide.usable(new TransitGraph.Line("1", "train", null, "特急はるか", null, null, new int[]{0, 1}))).isFalse();
        assertThat(TransitGuide.usable(new TransitGraph.Line("2", "train", null, "のぞみ", null, null, new int[]{0, 1}))).isFalse();
        assertThat(TransitGuide.usable(new TransitGraph.Line("3", "train", null, "ソニック", null, null, new int[]{0, 1}))).isFalse();
        assertThat(TransitGuide.usable(new TransitGraph.Line("4", "subway", null, "福岡市地下鉄空港線", null, null, new int[]{0, 1}))).isTrue();
        assertThat(TransitGuide.usable(new TransitGraph.Line("5", "train", null, "JR鹿児島本線", null, null, new int[]{0, 1}))).isTrue();
    }

    @Test
    void 가까운_역이_없으면_넓혀_보되_다_걷는_것보다_빠를_때만() {
        // A 에서 서쪽으로 약 1.1km 떨어진 곳 → D: 800m 안에는 역이 없지만 A 까지 걸어서 타면 훨씬 빠르다
        TransitPlan plan = guide.plan(35.0, 138.988, 35.0, 139.036).orElseThrow();
        assertThat(plan.fromStation()).isEqualTo("A");
        assertThat(plan.walkToMeters()).isGreaterThan(800);

        // 역 사이 거리보다 걷는 거리가 더 긴 짧은 구간은 그냥 걷는다: A 서쪽 1.4km → A 남쪽 1.4km
        assertThat(guide.plan(35.0, 138.9846, 34.9874, 139.0)).isEmpty();
    }

    @Test
    void 응답_JSON에_갈아타는_역도_나간다() {
        TransitPlan plan = guide.plan(35.0, 139.0, 34.980, 139.0242).orElseThrow();
        String json = tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(plan);

        assertThat(json).contains("\"transferStation\":\"C駅\"").contains("\"segments\":[").contains("\"colour\":\"#009BBF\"");
    }

    @Test
    void 구간마다_지나는_역의_좌표를_순서대로_준다() {
        TransitPlan plan = guide.plan(35.0, 139.0, 34.980, 139.0242).orElseThrow();

        assertThat(plan.segments().get(0).path()).extracting(TransitPlan.Point::name).containsExactly("A", "B", "C駅");
        assertThat(plan.segments().get(1).path()).extracting(TransitPlan.Point::name).containsExactly("C駅", "E", "F");
        assertThat(plan.segments().get(1).path().get(2)).satisfies(p -> {
            assertThat(p.lat()).isEqualTo(34.98);
            assertThat(p.lng()).isEqualTo(139.0242);
        });
        assertThat(plan.segments().get(0).path()).hasSize(plan.segments().get(0).stops() + 1);
    }

    // ── 고르는 순서 (11-23 사용자 결정: 환승 적은 것 → 걷기 짧은 것 → 시간) ──

    private static TransitGuide.Candidate candidate(double cost, int walkTo, int walkFrom, boolean transfer) {
        TransitGraph.Stop stop = new TransitGraph.Stop(0, 0);
        return new TransitGuide.Candidate(cost, new int[]{0, walkTo}, new int[]{1, 1, walkFrom}, stop,
                transfer ? stop : null, transfer ? stop : null);
    }

    @Test
    void 갈아타기가_조금_빨라도_직통을_고른다() {
        var direct = candidate(25, 300, 200, false);
        var transfer = candidate(15, 100, 100, true);
        assertThat(TransitGuide.choose(direct, transfer)).isSameAs(direct);
    }

    @Test
    void 직통이_30분_넘게_오래_걸리면_갈아타기() {
        var direct = candidate(50, 300, 200, false);   // 멀리 도는 버스
        var transfer = candidate(15, 300, 200, true);
        assertThat(TransitGuide.choose(direct, transfer)).isSameAs(transfer);
    }

    @Test
    void 직통이_역까지_오래_걸어야_하면_덜_걷는_갈아타기() {
        var direct = candidate(30, 900, 800, false);    // 걷기 합 1.7km
        var transfer = candidate(35, 300, 300, true);
        assertThat(TransitGuide.choose(direct, transfer)).isSameAs(transfer);
        // 갈아타기도 그만큼 걸으면 직통
        assertThat(TransitGuide.choose(direct, candidate(35, 900, 900, true))).isSameAs(direct);
    }

    @Test
    void 같은_환승_수끼리는_걷기_짧은_것_다음에_시간() {
        var nearStation = candidate(20, 100, 50, false);     // 150m
        var farStation = candidate(12, 300, 150, false);     // 450m 지만 빠름
        assertThat(TransitGuide.better(nearStation, farStation)).isTrue();
        // 200m 단위가 같으면 빠른 쪽
        var similar = candidate(12, 120, 60, false);         // 180m
        assertThat(TransitGuide.better(similar, nearStation)).isTrue();
    }

    // ── 전철 우선·버스 우선 (11-29) ──

    private final TransitGraph withBus = new TransitGraph(STOPS, List.of(
            route("east", "subway", "東西線", "#009BBF", "a", "b", "c1", "d"),
            route("south", "subway", "南北線", "#00AC9B", "c2", "e", "f"),
            route("bus1", "bus", "市バス1系統", "#888888", "a", "e", "f")));
    private final TransitGuide busGuide = new TransitGuide(withBus);

    @Test
    void 상관없음이면_환승_없는_버스_전철_우선이면_갈아타는_전철() {
        var any = busGuide.plan(35.0, 139.0, 34.980, 139.0242,
                com.example.japantravelplanner.trip.entity.TransitPreference.ANY).orElseThrow();
        assertThat(any.segments()).extracting(TransitPlan.Segment::line).containsExactly("市バス1系統");

        var rail = busGuide.plan(35.0, 139.0, 34.980, 139.0242,
                com.example.japantravelplanner.trip.entity.TransitPreference.RAIL).orElseThrow();
        assertThat(rail.segments()).extracting(TransitPlan.Segment::line).containsExactly("東西線", "南北線");
    }

    @Test
    void 버스_우선이어도_버스가_없으면_전철() {
        var plan = busGuide.plan(35.0002, 139.0001, 35.0001, 139.0359,
                com.example.japantravelplanner.trip.entity.TransitPreference.BUS).orElseThrow();
        assertThat(plan.segments()).extracting(TransitPlan.Segment::line).containsExactly("東西線");
    }

    @Test
    void 응답용_찾기는_여행의_우선을_붙여_쓴다() {
        var lookup = busGuide.lookup().with(com.example.japantravelplanner.trip.entity.TransitPreference.RAIL);
        assertThat(lookup.plan(35.0, 139.0, 34.980, 139.0242).orElseThrow().segments()).hasSize(2);
        assertThat(busGuide.lookup().plan(35.0, 139.0, 34.980, 139.0242).orElseThrow().segments()).hasSize(1);
    }

    // ── 구간 경로 고르기 (11-29) ──

    @Test
    void 고를_경로는_추천을_맨_앞에_두고_다른_탈것_길을_같이_준다() {
        var options = busGuide.options(35.0, 139.0, 34.980, 139.0242,
                com.example.japantravelplanner.trip.entity.TransitPreference.ANY);

        assertThat(options).extracting(TransitGuide.RouteOption::kind).containsExactly(TransitGuide.RECOMMENDED, TransitGuide.RAIL_ONLY);
        assertThat(options.get(0).route()).isEqualTo(busGuide.plan(35.0, 139.0, 34.980, 139.0242).orElseThrow());
        assertThat(options.get(0).label()).isEqualTo("추천 · 직통");
        assertThat(options.get(1).label()).isEqualTo("전철만 · 1번 환승");
        assertThat(options.get(1).route().segments()).extracting(TransitPlan.Segment::line).containsExactly("東西線", "南北線");
    }

    @Test
    void 전철_우선이면_전철_길이_추천이고_버스_길이_두번째() {
        var options = busGuide.options(35.0, 139.0, 34.980, 139.0242,
                com.example.japantravelplanner.trip.entity.TransitPreference.RAIL);
        assertThat(options).extracting(TransitGuide.RouteOption::kind).containsExactly(TransitGuide.RECOMMENDED, TransitGuide.WITH_BUS);
        assertThat(options.get(1).route().segments()).extracting(TransitPlan.Segment::line).containsExactly("市バス1系統");
    }

    @Test
    void 길이_하나뿐이면_추천_하나만() {
        var options = guide.options(35.0002, 139.0001, 35.0001, 139.0359,
                com.example.japantravelplanner.trip.entity.TransitPreference.ANY);
        assertThat(options).singleElement().satisfies(o -> assertThat(o.kind()).isEqualTo(TransitGuide.RECOMMENDED));
    }

    @Test
    void 경로_키는_노선과_타고_내리는_역으로_정해진다() {
        TransitPlan plan = guide.plan(35.0002, 139.0001, 35.0001, 139.0359).orElseThrow();
        assertThat(plan.key()).isEqualTo("東西線:" + plan.fromStation() + ">" + plan.toStation());
        assertThat(guide.plan(35.0002, 139.0001, 35.0001, 139.0359).orElseThrow().key()).isEqualTo(plan.key());
    }

    @Test
    void 두_데이터에_겹친_같은_철도는_하나로_버스는_번호가_다르면_다른_길() {
        // 11-29: 난바 → 우메다가 "Osaka Metro御堂筋線"·"1号線(御堂筋線)" 두 길로 나왔다
        TransitGraph twin = new TransitGraph(List.of(
                new TransitGraph.StopRow("n1", "なんば", null, null, 35.0000, 139.0000),
                new TransitGraph.StopRow("n2", "難波", null, null, 35.0010, 139.0005),
                new TransitGraph.StopRow("u1", "梅田", null, null, 35.0300, 139.0000),
                new TransitGraph.StopRow("u2", "梅田", null, null, 35.0301, 139.0002)), List.of(
                route("osm", "subway", "Osaka Metro御堂筋線", "#E5171F", "n1", "u1"),
                route("mlit", "subway", "1号線(御堂筋線)", null, "n2", "u2")));
        var options = new TransitGuide(twin).options(34.9995, 139.0, 35.0305, 139.0,
                com.example.japantravelplanner.trip.entity.TransitPreference.ANY);
        assertThat(options).hasSize(1);

        TransitGraph buses = new TransitGraph(List.of(
                new TransitGraph.StopRow("k", "京都駅前", null, null, 35.0000, 139.0000),
                new TransitGraph.StopRow("g1", "金閣寺道", null, null, 35.0300, 139.0000),
                new TransitGraph.StopRow("g2", "わら天神前", null, null, 35.0290, 139.0020)), List.of(
                route("b205", "bus", "Bus 205", null, "k", "g1"),
                route("b48", "bus", "Bus 48S", null, "k", "g2")));
        var busOptions = new TransitGuide(buses).options(34.9995, 139.0, 35.0300, 139.0010,
                com.example.japantravelplanner.trip.entity.TransitPreference.ANY);
        assertThat(busOptions).hasSizeGreaterThanOrEqualTo(1);
        assertThat(TransitGuide.sameRoute(buses, candidateOn(buses, 0), candidateOn(buses, 1))).isFalse();
    }

    private static TransitGuide.Candidate candidateOn(TransitGraph g, int line) {
        int[] st = g.line(line).stations();
        return new TransitGuide.Candidate(10, new int[]{st[0], 100}, new int[]{1, st[1], 100},
                new TransitGraph.Stop(line, 0), null, null, 1, 1);
    }
}

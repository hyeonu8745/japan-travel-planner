package com.example.japantravelplanner.itinerary.transit;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 경로 안내의 역·노선 이름 맞추기 (12-02: "難波", "1号線(御堂筋線)"처럼 일본어·다른 모양이 섞여 나왔다) */
class TransitNamesTest {

    @Test
    void 로마자_역_이름을_한글로() {
        assertThat(RomajiHangul.of("Ebisucho")).isEqualTo("에비스초");
        assertThat(RomajiHangul.of("Ebisu-cho")).isEqualTo("에비스초");
        assertThat(RomajiHangul.of("Nippombashi")).isEqualTo("닛폰바시");
        assertThat(RomajiHangul.of("Kyōto")).isEqualTo("교토");
        assertThat(RomajiHangul.of("Shin-Ōsaka")).isEqualTo("신오사카");
        assertThat(RomajiHangul.of("Namba")).isEqualTo("난바");
        assertThat(RomajiHangul.of("Tottori")).isEqualTo("돗토리");
        assertThat(RomajiHangul.of("Shijō")).isEqualTo("시조");
        assertThat(RomajiHangul.of("Ukyo 2-chome")).isEqualTo("우쿄2초메");
        assertThat(RomajiHangul.of("Shokubutsuen Kitamon-mae (Botanical Gardens)")).isEqualTo("쇼쿠부쓰엔키타몬마에");
        assertThat(RomajiHangul.of("Tsuruhashi Station")).isEqualTo("쓰루하시");
    }

    @Test
    void 일본어로_읽을_수_없는_영어_이름은_한글로_만들지_않는다() {
        assertThat(RomajiHangul.of("New Chitose Airport")).isNull();
        assertThat(RomajiHangul.of("Universal City")).isNull();
        assertThat(RomajiHangul.of(null)).isNull();
        assertThat(RomajiHangul.of(" ")).isNull();
    }

    @Test
    void 국토수치정보_노선_이름을_OSM_노선과_같은_모양으로() {
        assertThat(TransitGraph.mlitLineName("m1", "1号線(御堂筋線)", "大阪市高速電気軌道")).isEqualTo("Osaka Metro御堂筋線");
        assertThat(TransitGraph.mlitLineName("m2", "9号線千代田線", "東京地下鉄")).isEqualTo("東京メトロ千代田線");
        assertThat(TransitGraph.mlitLineName("m3", "高山線", "東海旅客鉄道")).isEqualTo("JR高山線");
        assertThat(TransitGraph.mlitLineName("m4", "京阪本線", "京阪電気鉄道")).isEqualTo("京阪本線");   // 이미 붙어 있으면 그대로
        assertThat(TransitGraph.mlitLineName("m5", "名古屋線", "近畿日本鉄道")).isEqualTo("近鉄名古屋線");
        assertThat(TransitGraph.mlitLineName("m6", "宇品線 (広島港（宇品）~紙屋町西)", "広島電鉄")).isEqualTo("宇品線");
        // OSM 노선(id 가 숫자)은 건드리지 않는다: 広島電鉄2号線 은 원래 이름
        assertThat(TransitGraph.mlitLineName("1390151", "広島電鉄2号線", "広島電鉄")).isEqualTo("広島電鉄2号線");
    }

    @Test
    void 버스_노선_이름을_번호_중심으로_맞춘다() {
        assertThat(TransitGraph.busLineName("四条山科醍醐線312", "312")).isEqualTo("312번 버스 · 四条山科醍醐線");
        assertThat(TransitGraph.busLineName("Bus 29", "29")).isEqualTo("29번 버스");
        assertThat(TransitGraph.busLineName("バスN65", "N65")).isEqualTo("N65번 버스");
        assertThat(TransitGraph.busLineName("25", "25")).isEqualTo("25번 버스");
        assertThat(TransitGraph.busLineName("66：JR向日町・阪急東向日～勝山町～善峯寺", "66")).isEqualTo("66번 버스");
        assertThat(TransitGraph.busLineName("大原線", "17")).isEqualTo("17번 버스 · 大原線");
        assertThat(TransitGraph.busLineName("箱根町線", "H")).isEqualTo("箱根町線 H");
        assertThat(TransitGraph.busLineName("空港連絡バス", null)).isEqualTo("空港連絡バス");
        assertThat(TransitGraph.busLineName("Bus 快速立命館", "快速立命館")).isEqualTo("快速立命館 버스");        assertThat(TransitGraph.busLineName("Bus 202 (反時計回り)", "202")).isEqualTo("202번 버스 · 反時計回り");
        assertThat(TransitGraph.busLineName("18系統 京都駅前発", "18")).isEqualTo("18번 버스 · 京都駅前発");
    }

    @Test
    void 노선_이름_앞뒤의_영어와_번호를_다듬는다() {
        assertThat(TransitGraph.cleanLineName("Subway 神戸市営地下鉄海岸線")).isEqualTo("神戸市営地下鉄海岸線");
        assertThat(TransitGraph.cleanLineName("名古屋市営1号線東山線")).isEqualTo("名古屋市営東山線");
        assertThat(TransitGraph.cleanLineName("広島高速交通広島新交通1号線")).isEqualTo("広島高速交通広島新交通1号線");
        assertThat(TransitGraph.busLineName(TransitGraph.cleanLineName(
                "JR奈良駅西口 - 西大寺駅 (JR Nara Station West Entrance to Saidaiji Station)"), "12"))
                .isEqualTo("12번 버스 · JR奈良駅西口 - 西大寺駅");
        assertThat(TransitGraph.busLineName("飛騨高山周遊バス まちなみバス（右回り）", "まちなみバス"))
                .isEqualTo("飛騨高山周遊バス まちなみバス（右回り）");
    }

    @Test
    void 이름이_없는_대표_관광지_근처_역은_손으로_적은_이름을_쓴다() {
        assertThat(StationNamesKo.of("伏見稲荷")).isEqualTo("후시미이나리");
        assertThat(StationNamesKo.of("出町柳駅2番線")).isEqualTo("데마치야나기");
        assertThat(StationNamesKo.of("清水五条")).isEqualTo("기요미즈고조");
        assertThat(StationNamesKo.of("四天王寺前夕陽ヶ丘")).isEqualTo("시텐노지마에유히가오카");   // 영어 이름 오타
        assertThat(StationNamesKo.of("없는역")).isNull();
        assertThat(TransitGraph.display("出町柳駅2番線")).isEqualTo("出町柳");
    }

    @Test
    void 바로_옆_철도역을_두고_멀리_떨어진_역에서_내리는_길은_보여주지_않는다() {
        // 출발 S → 노선 L1 → F (도착에서 1km). 도착 바로 옆 R 역은 L3 만 서고, L1 → L2 → L3 두 번 갈아타야 간다 (USJ 와 朝潮橋)
        double toLat = 35.000, toLng = 139.100;
        List<TransitGraph.StopRow> stops = new java.util.ArrayList<>(List.of(
                new TransitGraph.StopRow("s", "S", null, null, 35.000, 139.000),
                new TransitGraph.StopRow("f", "F", null, null, 35.009, 139.100),          // 도착에서 약 1km
                new TransitGraph.StopRow("x", "X", null, null, 35.050, 139.000),
                new TransitGraph.StopRow("y", "Y", null, null, 35.050, 139.150),
                new TransitGraph.StopRow("r", "R", null, null, 35.0025, 139.100)));      // 도착에서 약 280m
        List<TransitGraph.RouteRow> routes = List.of(
                new TransitGraph.RouteRow("l1", "subway", null, "L1", "市", null, List.of("s", "x", "f")),
                new TransitGraph.RouteRow("l2", "subway", null, "L2", "市", null, List.of("x", "y")),
                new TransitGraph.RouteRow("l3", "train", null, "L3", "市", null, List.of("y", "r")));
        TransitGuide guide = new TransitGuide(new TransitGraph(stops, routes));

        assertThat(guide.plan(35.000, 139.000, toLat, toLng)).isEmpty();

        // 옆 역이 없으면 1km 걸어도 경로를 보여 준다 (넓게 찾기 그대로)
        stops.removeIf(st -> st.id().equals("r"));
        TransitGuide noRail = new TransitGuide(new TransitGraph(stops, routes.subList(0, 2)));
        assertThat(noRail.plan(35.000, 139.000, toLat, toLng)).hasValueSatisfying(p -> assertThat(p.toStation()).isEqualTo("F"));
    }

    @Test
    void 쾌속_구간의_지도_선은_같은_두_역을_지나는_보통열차_역으로_긋는다() {
        // 쾌속: A → C (서는 역 둘). 보통: A → B → C. 돌아가는 노선: A → X(멀리) → C 는 쓰지 않는다
        List<TransitGraph.StopRow> stops = List.of(
                new TransitGraph.StopRow("a", "A", null, null, 34.700, 135.500),
                new TransitGraph.StopRow("b", "B", null, null, 34.850, 135.620),
                new TransitGraph.StopRow("c", "C", null, null, 34.985, 135.758),
                new TransitGraph.StopRow("x", "X", null, null, 35.300, 135.300),
                new TransitGraph.StopRow("y", "Y", null, null, 35.300, 135.900));
        List<TransitGraph.RouteRow> routes = List.of(
                new TransitGraph.RouteRow("r", "train", null, "新快速", "JR", null, List.of("a", "c")),
                new TransitGraph.RouteRow("l", "train", null, "普通", "JR", null, List.of("a", "b", "c")),
                new TransitGraph.RouteRow("w", "train", null, "遠回り", "JR", null, List.of("a", "x", "y", "c")));
        TransitGuide guide = new TransitGuide(new TransitGraph(stops, routes));

        var plan = guide.plan(34.700, 135.500, 34.985, 135.758).orElseThrow();
        var seg = plan.segments().get(0);
        assertThat(seg.line()).contains("新快速");
        assertThat(seg.stops()).isEqualTo(1);                                          // 정거장 수는 탄 노선 그대로
        assertThat(seg.path()).extracting(TransitPlan.Point::name).containsExactly("A", "B", "C");
    }

    @Test
    void 추천이_버스면_조금_먼_역에서_걸어_오르는_전철_길도_고를_수_있다() {
        // 교토역 → 기요미즈데라: 추천은 버스(정류장 300m), 전철역(기요미즈고조)은 1.2km 떨어져 800m 안에서는 안 찾아졌다
        double toLat = 35.000, toLng = 135.800;
        List<TransitGraph.StopRow> stops = List.of(
                new TransitGraph.StopRow("r0", "R0", null, null, 35.000, 135.700),
                new TransitGraph.StopRow("b0", "B0", null, null, 35.0005, 135.700),
                new TransitGraph.StopRow("b1", "B1", null, null, 35.0027, 135.800),     // 도착에서 약 300m
                new TransitGraph.StopRow("r1", "R1", null, null, 35.000, 135.7868));    // 도착에서 약 1.2km
        List<TransitGraph.RouteRow> routes = List.of(
                new TransitGraph.RouteRow("bus", "bus", "100", "100", "市バス", null, List.of("b0", "b1")),
                new TransitGraph.RouteRow("rail", "train", null, "京阪本線", "京阪", null, List.of("r0", "r1")));
        TransitGuide guide = new TransitGuide(new TransitGraph(stops, routes));

        var options = guide.options(35.000, 135.700, toLat, toLng, null);

        assertThat(options).extracting(TransitGuide.RouteOption::kind).containsExactly(TransitGuide.RECOMMENDED, TransitGuide.RAIL_ONLY);
        assertThat(options.get(0).route().toStation()).isEqualTo("B1");
        assertThat(options.get(1).route().toStation()).isEqualTo("R1");
        assertThat(options.get(1).label()).isEqualTo("전철만 · 직통");
    }

    private static TransitGraph.StopRow st(String id, double lat, double lng) {
        return new TransitGraph.StopRow(id, id, null, null, lat, lng);
    }

    @Test
    void 순환선은_끊긴_자리를_넘어_짧은_쪽으로_간다() {
        // 순환선 A-B-C-D-E-F-A (데이터 첫 역 = 끝 역). B → F 는 A 를 넘으면 2정거장, 거꾸로 가면 4정거장 (도쿄 → 시부야)
        List<TransitGraph.StopRow> stops = List.of(st("A", 35.00, 139.00), st("B", 35.00, 139.03), st("C", 35.03, 139.06),
                st("D", 35.06, 139.03), st("E", 35.06, 138.97), st("F", 35.03, 138.94));
        List<TransitGraph.RouteRow> routes = List.of(
                new TransitGraph.RouteRow("loop", "train", null, "環状線", "JR", null, List.of("A", "B", "C", "D", "E", "F", "A")));
        TransitGuide guide = new TransitGuide(new TransitGraph(stops, routes));

        var seg = guide.plan(35.00, 139.03, 35.03, 138.94).orElseThrow().segments().get(0);

        assertThat(seg.stops()).isEqualTo(2);
        assertThat(seg.path()).extracting(TransitPlan.Point::name).containsExactly("B", "A", "F");
    }

    @Test
    void 탄_역으로_돌아오거나_걷는_게_대부분인_길은_보여주지_않는다() {
        // S → T → S 로 갔다 오는 노선만 있으면 경로 없음 (긴테쓰나라 → 신오미야 → 긴테쓰나라)
        List<TransitGraph.StopRow> stops = List.of(st("S", 35.000, 139.000), st("T", 35.000, 139.010), st("S2", 35.0005, 139.0003));
        List<TransitGraph.RouteRow> routes = List.of(
                new TransitGraph.RouteRow("a", "train", null, "A線", "X", null, List.of("S", "T")),
                new TransitGraph.RouteRow("b", "train", null, "B線", "X", null, List.of("T", "S2")));
        TransitGuide guide = new TransitGuide(new TransitGraph(stops, routes));

        assertThat(guide.plan(35.000, 139.000, 35.009, 139.000)).isEmpty();
        assertThat(TransitGuide.pointless(new TransitGraph(stops, routes), new int[]{0, 600}, new int[]{0, 1, 500}, 1000)).isTrue();
    }

    @Test
    void 십오분_넘게_빠르면_조금_더_걸어도_빠른_길() {
        // 둘 다 직통: 버스는 정류장 바로 앞(걷기 짧음)이지만 오래 걸리고, 전철은 300m 더 걷지만 훨씬 빠르다 (교토역 → 아라시야마)
        int[] near = {0, 100};
        TransitGuide.Candidate bus = new TransitGuide.Candidate(45, near, new int[]{0, 1, 300}, null, null, null, 1, 1);
        TransitGuide.Candidate rail = new TransitGuide.Candidate(25, near, new int[]{0, 1, 600}, null, null, null, 0, 1);
        TransitGuide.Candidate railFarWalk = new TransitGuide.Candidate(25, near, new int[]{0, 1, 900}, null, null, null, 0, 1);

        assertThat(TransitGuide.better(rail, bus)).isTrue();
        assertThat(TransitGuide.better(bus, rail)).isFalse();
        assertThat(TransitGuide.better(railFarWalk, bus)).isFalse();   // 600m 더 걸으면 걷기 우선 그대로
    }

    @Test
    void 급행_버스_구간의_지도_선은_같은_길_보통_버스_정류장으로_긋고_철도는_빌리지_않는다() {
        List<TransitGraph.StopRow> stops = List.of(st("A", 35.000, 135.000), st("B", 35.004, 135.010), st("C", 35.010, 135.020));
        List<TransitGraph.RouteRow> routes = List.of(
                new TransitGraph.RouteRow("ex", "bus", "EX100", "EX100", "市バス", null, List.of("A", "C")),
                new TransitGraph.RouteRow("206", "bus", "206", "206", "市バス", null, List.of("A", "B", "C")),
                new TransitGraph.RouteRow("rail", "train", null, "線", "JR", null, List.of("A", "B", "C")));
        TransitGraph g = new TransitGraph(stops, routes);
        TransitGuide guide = new TransitGuide(g);

        // EX100 만 쓰게 철도 노선은 빼고 시험: 버스 선은 206번 정류장 순서
        TransitGuide busOnly = new TransitGuide(new TransitGraph(stops, routes.subList(0, 2)));
        var seg = busOnly.plan(35.000, 135.000, 35.010, 135.020, com.example.japantravelplanner.trip.entity.TransitPreference.ANY)
                .orElseThrow().segments().get(0);
        assertThat(seg.path()).extracting(TransitPlan.Point::name).containsExactly("A", "B", "C");
        assertThat(guide.graph()).isSameAs(g);
    }

    @Test
    void 노선_모양이_있으면_두_역_사이를_잘라_실제_길을_따라_긋는다() {
        // 역 A(35.000,135.000) → B(35.000,135.020). 도로는 북쪽으로 꺾어 돈다 (모양 꼭짓점 4개)
        String shape = "35.00000,135.00000;35.00500,135.00500;35.00500,135.01500;35.00000,135.02000;35.00000,135.03000";
        List<TransitGraph.StopRow> stops = List.of(st("A", 35.000, 135.000), st("B", 35.000, 135.020));
        List<TransitGraph.RouteRow> routes = List.of(
                new TransitGraph.RouteRow("bus1", "bus", "5", "5", "市バス", null, List.of("A", "B"), shape));
        TransitGuide guide = new TransitGuide(new TransitGraph(stops, routes));

        var seg = guide.plan(35.000, 135.000, 35.000, 135.020).orElseThrow().segments().get(0);

        assertThat(seg.path()).hasSize(4);
        assertThat(seg.path().get(0).name()).isEqualTo("A");
        assertThat(seg.path().get(1).lat()).isEqualTo(35.005);   // 꺾인 도로
        assertThat(seg.path().get(1).name()).isNull();
        assertThat(seg.path().get(3).name()).isEqualTo("B");
        assertThat(seg.stops()).isEqualTo(1);
    }

    @Test
    void 꼭짓점이_드문_모양도_선분에_내린_발로_역을_맞춘다() {
        // 모양을 줄여 직선 구간은 꼭짓점이 2km 간격. 역 A·B 는 긴 선분 한가운데 (꼭짓점에서 1km), 선에서는 30m
        double[][] shape = {{35.000, 135.000}, {35.000, 135.022}, {35.010, 135.030}, {35.010, 135.060}};
        TransitGraph.Station a = new TransitGraph.Station(0, "A", null, null, 35.0003, 135.011);
        TransitGraph.Station b = new TransitGraph.Station(1, "B", null, null, 35.0097, 135.045);

        var path = TransitGuide.Candidate.shapePath(shape, a, b, 3500);

        assertThat(path).isNotNull();
        assertThat(path).extracting(TransitPlan.Point::lng).containsExactly(135.011, 135.022, 135.03, 135.045);
        // 거꾸로 가도 같은 길을 반대 순서로
        assertThat(TransitGuide.Candidate.shapePath(shape, b, a, 3500)).extracting(TransitPlan.Point::lng)
                .containsExactly(135.045, 135.03, 135.022, 135.011);
    }

    @Test
    void 노선_모양이_역에서_멀거나_길이가_안_맞으면_역을_잇는_선() {
        TransitGraph.Station a = new TransitGraph.Station(0, "A", null, null, 35.000, 135.000);
        TransitGraph.Station b = new TransitGraph.Station(1, "B", null, null, 35.000, 135.020);
        double straight = 1822;   // 두 역 사이 약 1.8km
        // 모양이 500m 떨어진 다른 길
        double[][] far = {{35.005, 135.0}, {35.005, 135.02}};
        assertThat(TransitGuide.Candidate.shapePath(far, a, b, straight)).isNull();
        // 같은 곳을 크게 돌아 4배 길이
        double[][] detour = {{35.0, 135.0}, {35.03, 135.0}, {35.03, 135.02}, {35.0, 135.02}};
        assertThat(TransitGuide.Candidate.shapePath(detour, a, b, straight)).isNull();
        assertThat(TransitGraph.parseShape("35.1,135.2;x,y;35.3,135.4")).hasDimensions(2, 2);
        assertThat(TransitGraph.parseShape("35.1,135.2")).isNull();
        assertThat(TransitGraph.parseShape(null)).isNull();
    }

    @Test
    void 같은_노선의_비슷한_거리_두_역은_둘_다_보고_덜_타는_역을_고른다() {
        // 목적지 근처에 버스 정류장 6곳이 먼저 차고, 같은 철도 노선의 역이 1.2km(한 정거장 더)·1.25km(덜 탐)에 있다
        double toLat = 35.000, toLng = 135.800;
        List<TransitGraph.StopRow> stops = new java.util.ArrayList<>(List.of(
                st("O", 35.000, 135.700), st("Q", 35.0005, 135.700),
                st("NEAR", 35.0108, 135.800),     // 약 1.2km, 탄 역에서 3정거장
                st("GOJO", 34.9888, 135.800)));   // 약 1.25km, 2정거장
        List<String> busStops = new java.util.ArrayList<>();
        for (int i = 0; i < 6; i++) {
            stops.add(st("b" + i, 35.000 + 0.0005 * (i + 1), 135.800));
            busStops.add("b" + i);
        }
        busStops.add(0, "Q");
        List<TransitGraph.RouteRow> routes = List.of(
                new TransitGraph.RouteRow("bus", "bus", "1", "1", "市バス", null, busStops),
                new TransitGraph.RouteRow("rail", "train", null, "京阪本線", "京阪", null, List.of("O", "X1", "GOJO", "NEAR")));
        stops.add(st("X1", 34.995, 135.750));
        TransitGuide guide = new TransitGuide(new TransitGraph(stops, routes));

        var rail = guide.options(35.000, 135.700, toLat, toLng, null).stream()
                .filter(o -> o.kind().equals(TransitGuide.RAIL_ONLY)).findFirst().orElseThrow();
        assertThat(rail.route().toStation()).isEqualTo("GOJO");
    }

    @Test
    void 기요미즈데라는_정문_쪽으로_길을_찾는다() {
        // 본당 좌표로 찾으면 남쪽 뒷길 정류장(池田町)이 나왔다 → 니오몬, 五条坂·清水道 쪽
        double[] gate = Entrances.of("清水寺").orElseThrow();
        assertThat(gate[0]).isGreaterThan(34.9944);   // 본당보다 북쪽
        assertThat(gate[1]).isLessThan(135.7845);     // 본당보다 서쪽(언덕 아래)
    }

    @Test
    void 한국어_이름이_없는_역은_같은_이름_역_로마자_가까운_같은_역에서_채운다() {
        List<TransitGraph.StopRow> stops = List.of(
                // 같은 이름 역 둘(2km 떨어짐, 하나만 한국어 이름) — 500m 밖이라 따로 묶인다
                new TransitGraph.StopRow("a1", "日本橋", "Nippombashi", "닛폰바시", 34.6660, 135.5060),
                new TransitGraph.StopRow("a2", "日本橋", null, null, 34.6840, 135.5060),
                // 로마자만
                new TransitGraph.StopRow("b", "恵美須町", "Ebisucho", null, 34.6560, 135.5060),
                // 국토수치정보 역: 한자 이름만, 80m 옆에 OSM 역
                new TransitGraph.StopRow("m1", "難波", null, null, 34.6668, 135.5005),
                new TransitGraph.StopRow("c", "なんば", "Namba", "난바", 34.6673, 135.4997),
                // 아무것도 없는 역은 그대로
                new TransitGraph.StopRow("z", "大場", null, null, 35.5000, 139.5000),
                new TransitGraph.StopRow("z2", "遠く", null, null, 35.5100, 139.5100));
        List<TransitGraph.RouteRow> routes = List.of(
                new TransitGraph.RouteRow("r1", "subway", null, "堺筋線", "市", null, List.of("a1", "a2", "b")),
                new TransitGraph.RouteRow("m9", "subway", null, "1号線(御堂筋線)", "大阪市高速電気軌道", null, List.of("m1", "c")),
                new TransitGraph.RouteRow("r3", "train", null, "線", "市", null, List.of("z", "z2")));

        TransitGraph g = new TransitGraph(stops, routes);

        assertThat(ko(g, "日本橋", 34.6840)).isEqualTo("닛폰바시");
        assertThat(ko(g, "恵美須町", 34.6560)).isEqualTo("에비스초");
        assertThat(ko(g, "難波", 34.6668)).isEqualTo("난바");
        assertThat(ko(g, "大場", 35.5)).isNull();
        assertThat(g.line(1).name()).isEqualTo("Osaka Metro御堂筋線");
    }

    private static String ko(TransitGraph g, String name, double lat) {
        for (int i = 0; i < g.stationCount(); i++) {
            var st = g.station(i);
            if (st.name().equals(name) && Math.abs(st.lat() - lat) < 0.0001) return st.nameKo();
        }
        throw new AssertionError(name + " 없음");
    }
}

package com.example.japantravelplanner.itinerary.planner;

import com.example.japantravelplanner.attraction.entity.Attraction;
import com.example.japantravelplanner.itinerary.candidate.DayZone;
import com.example.japantravelplanner.itinerary.candidate.ScoredAttraction;
import com.example.japantravelplanner.itinerary.meal.Meal;
import com.example.japantravelplanner.itinerary.meal.RestaurantCandidate;
import com.example.japantravelplanner.itinerary.travel.LegMode;
import com.example.japantravelplanner.itinerary.travel.TravelPoint;
import com.example.japantravelplanner.itinerary.travel.TravelProperties;
import com.example.japantravelplanner.itinerary.travel.TravelTimeService;
import com.example.japantravelplanner.itinerary.zone.TripZone;
import com.example.japantravelplanner.restaurant.entity.Restaurant;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DaySchedulerTest {

    private static final GeometryFactory GF = new GeometryFactory(new PrecisionModel(), 4326);
    private static final TravelPoint HOTEL = new TravelPoint("숙소", 35.6951, 139.7020);

    private final DayScheduler scheduler = new DayScheduler(new TravelTimeService(new TravelProperties(), null));
    private final TravelOptions transit = new TravelOptions(LegMode.TRANSIT, 20);

    // ── 테스트 자료 ──

    private static ScoredAttraction spot(long id, String name, String types, double lat, double lng, double score) {
        Attraction a = Attraction.builder().id(id).name(name).types(types)
                .location(GF.createPoint(new Coordinate(lng, lat))).build();
        return new ScoredAttraction(a, TripZone.SHINJUKU, score);
    }

    private static PlannedMeal meal(Meal type, String name, double lat, double lng) {
        Restaurant r = Restaurant.builder().id(type == Meal.LUNCH ? 100L : 200L).name(name).genre("ラーメン")
                .location(GF.createPoint(new Coordinate(lng, lat))).build();
        return new PlannedMeal(type, new TravelPoint("기준", lat, lng),
                new RestaurantCandidate(r, 100, 4.0, false), List.of(), false);
    }

    private static DayRoute route(List<ScoredAttraction> morning, List<ScoredAttraction> afternoon,
                                  ScoredAttraction night) {
        return route(morning, afternoon, night, List.of());
    }

    private static DayRoute route(List<ScoredAttraction> morning, List<ScoredAttraction> afternoon,
                                  ScoredAttraction night, List<ScoredAttraction> spares) {
        DayZone day = new DayZone(1, LocalDate.of(2026, 10, 20), TripZone.SHINJUKU, List.of());
        return new DayRoute(day, morning, afternoon, night, spares, List.of(), null, 0);
    }

    private static DayWindow window(String start, String end, boolean lunch, boolean dinner) {
        return new DayWindow(LocalTime.parse(start), LocalTime.parse(end), lunch, dinner);
    }

    private final PlannedMeal lunch = meal(Meal.LUNCH, "점심집", 35.6935, 139.7030);
    private final PlannedMeal dinner = meal(Meal.DINNER, "저녁집", 35.6900, 139.6960);

    // 같은 신주쿠 안의 가까운 곳들 (기타 종류 = 체류 40분)
    private final ScoredAttraction a1 = spot(1, "관광지1", "tourist_attraction", 35.6926, 139.7008, 4.8);
    private final ScoredAttraction a2 = spot(2, "관광지2", "tourist_attraction", 35.6938, 139.7046, 4.6);
    private final ScoredAttraction a3 = spot(3, "관광지3", "tourist_attraction", 35.6930, 139.6995, 4.4);
    private final ScoredAttraction a4 = spot(4, "관광지4", "tourist_attraction", 35.6941, 139.7048, 4.2);
    private final ScoredAttraction deck = spot(5, "전망대", "observation_deck", 35.6895, 139.6917, 4.9);

    private static List<String> names(ScheduledDay day) {
        return day.stops().stream().map(ScheduledStop::name).toList();
    }

    private static ScheduledStop find(ScheduledDay day, StopType type) {
        return day.stops().stream().filter(s -> s.type() == type).findFirst().orElseThrow();
    }

    // ── 보통의 하루 ──

    @Test
    void 보통의_하루는_순서대로_시각이_붙고_아무것도_빠지지_않는다() {
        ScheduledDay day = scheduler.schedule(route(List.of(a1, a2), List.of(a3, a4), deck),
                new DayMeals(lunch, dinner), window("09:30", "22:00", true, true),
                HOTEL, transit, 1.0);

        // 12-04 순서 다듬기: 동쪽 두 곳(2·4)과 서쪽 두 곳(1·3)을 묶는다 (받은 순서 1·2 | 3·4 는 동서를 오간다)
        assertThat(names(day)).containsExactly("관광지2", "관광지4", "점심집", "관광지1", "관광지3", "저녁집", "전망대");
        assertThat(day.dropped()).isEmpty();
        assertThat(day.warnings()).isEmpty();

        // 각 항목은 앞 항목이 끝난 뒤에 시작하고, 체류 시간만큼 머문다
        for (int i = 0; i < day.stops().size(); i++) {
            ScheduledStop s = day.stops().get(i);
            assertThat(s.departure()).isEqualTo(s.arrival().plusMinutes(s.stayMinutes()));
            if (i > 0) assertThat(s.arrival()).isAfter(day.stops().get(i - 1).departure());
        }
        assertThat(day.stops().get(0).arrival()).isAfter(LocalTime.of(9, 30));    // 숙소에서 이동 + 10분
        assertThat(find(day, StopType.LUNCH).arrival()).isBetween(LocalTime.of(11, 30), LocalTime.of(13, 30));
        assertThat(find(day, StopType.DINNER).arrival()).isBetween(LocalTime.of(18, 0), LocalTime.of(20, 0));
        assertThat(day.stops().get(day.stops().size() - 1).departure()).isBeforeOrEqualTo(LocalTime.of(22, 0));
    }

    // ── 식사 시간 맞추기 ──

    @Test
    void 점심_시간보다_일찍_도착하면_11시30분까지_기다린다() {
        ScheduledDay day = scheduler.schedule(route(List.of(a1), List.of(), null),
                new DayMeals(lunch, null), window("09:30", "21:00", true, false),
                HOTEL, transit, 1.0);

        ScheduledStop l = find(day, StopType.LUNCH);
        assertThat(l.arrival()).isEqualTo(LocalTime.of(11, 30));
        assertThat(l.waitMinutes()).isGreaterThan(0);
        assertThat(l.departure()).isEqualTo(LocalTime.of(12, 30));   // 점심 60분
    }

    @Test
    void 저녁도_18시_전에_도착하면_기다린다() {
        ScheduledDay day = scheduler.schedule(route(List.of(a1), List.of(a2), null),
                new DayMeals(lunch, dinner), window("09:30", "21:00", true, true),
                HOTEL, transit, 1.0);

        ScheduledStop d = find(day, StopType.DINNER);
        assertThat(d.arrival()).isEqualTo(LocalTime.of(18, 0));
        assertThat(d.waitMinutes()).isGreaterThan(0);
    }

    @Test
    void 점심이_늦어지면_점수_낮은_오전_관광지를_오후로_옮긴다() {
        // 박물관 3곳(각 90분)을 점심 전에 넣으면 점심이 14시를 넘긴다
        ScoredAttraction m1 = spot(11, "박물관1", "museum", 35.6926, 139.7008, 4.8);
        ScoredAttraction m2 = spot(12, "박물관2", "museum", 35.6938, 139.7046, 4.6);
        ScoredAttraction m3 = spot(13, "박물관3", "museum", 35.6930, 139.6995, 4.4);

        ScheduledDay day = scheduler.schedule(route(List.of(m1, m2, m3), List.of(), null),
                new DayMeals(lunch, null), window("09:30", "21:00", true, false),
                HOTEL, transit, 1.0);

        // 점수가 가장 낮은 박물관3이 점심 뒤로 이동, 아무것도 빠지지 않음.
        // 12-04 순서 다듬기로 가까운 박물관1·3이 점심 뒤에 같이 온다 (박물관2만 동쪽)
        assertThat(names(day)).containsExactly("박물관2", "점심집", "박물관1", "박물관3");
        assertThat(find(day, StopType.LUNCH).arrival()).isBeforeOrEqualTo(LocalTime.of(13, 30));
        assertThat(day.dropped()).isEmpty();
        assertThat(day.warnings()).isEmpty();
    }

    @Test
    void 오후에_멀리_떨어진_곳이_끼어_있으면_가까운_쪽으로_옮겨_왔다_갔다를_없앤다() {
        // 12-04 동선 점검 (오사카): 海遊館 → 점심 → 通天閣 → 天保山(다시 바다 쪽) → ハルカス
        ScoredAttraction bay = spot(61, "바다1", "aquarium", 35.6950, 139.6800, 4.8);
        ScoredAttraction town1 = spot(62, "시내1", "tourist_attraction", 35.6950, 139.7100, 4.6);
        ScoredAttraction bay2 = spot(63, "바다2", "tourist_attraction", 35.6955, 139.6810, 4.5);
        ScoredAttraction town2 = spot(64, "시내2", "tourist_attraction", 35.6960, 139.7120, 4.4);

        ScheduledDay day = scheduler.schedule(route(List.of(bay), List.of(town1, bay2, town2), null),
                new DayMeals(lunch, null), window("09:30", "21:00", true, false),
                HOTEL, transit, 1.0);

        List<String> order = names(day);
        assertThat(Math.abs(order.indexOf("바다1") - order.indexOf("바다2"))).isLessThanOrEqualTo(2);   // 점심을 끼고라도 붙어 있다
        assertThat(Math.abs(order.indexOf("시내1") - order.indexOf("시내2"))).isLessThanOrEqualTo(2);
        assertThat(find(day, StopType.LUNCH).arrival()).isBeforeOrEqualTo(LocalTime.of(13, 30));
        assertThat(day.dropped()).isEmpty();
    }

    @Test
    void 일찍_닫는_곳은_닫기_전에_가도록_순서를_바꾼다() {
        // 12-04 영업시간: 16:30 에 닫는 절을 맨 뒤에 두면 18시에 도착했다 (四天王寺)
        ScoredAttraction museum1 = spot(71, "박물관A", "museum", 35.6926, 139.7008, 4.8);
        ScoredAttraction museum2 = spot(72, "박물관B", "museum", 35.6938, 139.7046, 4.6);
        ScoredAttraction temple = spot(73, "일찍닫는절", "buddhist_temple", 35.6930, 139.6995, 4.4);
        temple.attraction().setOpeningHours("Mo-Su 09:00-12:00");

        ScheduledDay day = scheduler.schedule(route(List.of(museum1, museum2), List.of(temple), null),
                new DayMeals(lunch, null), window("09:30", "21:00", true, false),
                HOTEL, transit, 1.0);

        ScheduledStop t = day.stops().stream().filter(s -> s.name().equals("일찍닫는절")).findFirst().orElseThrow();
        assertThat(t.arrival()).isBeforeOrEqualTo(LocalTime.of(11, 30));
        assertThat(t.departure()).isBeforeOrEqualTo(LocalTime.of(12, 0));
        assertThat(day.dropped()).isEmpty();
    }

    @Test
    void 영업시간_안에_못_가는_곳은_이유를_붙여_뺀다() {
        ScoredAttraction early = spot(74, "아침만여는곳", "tourist_attraction", 35.6926, 139.7008, 4.0);
        early.attraction().setOpeningHours("Mo-Su 06:00-09:00");

        ScheduledDay day = scheduler.schedule(route(List.of(a1), List.of(early), null),
                new DayMeals(lunch, null), window("09:30", "21:00", true, false),
                HOTEL, transit, 1.0);

        assertThat(names(day)).doesNotContain("아침만여는곳");
        assertThat(day.dropped()).extracting(DroppedStop::reason).containsExactly(DropReason.CLOSED_HOURS);
    }

    // ── 시간이 모자랄 때 빼기 ──

    @Test
    void 마지막_날_16시에_끝나야_하면_오후의_점수_낮은_곳부터_뺀다() {
        ScoredAttraction m1 = spot(11, "박물관1", "museum", 35.6926, 139.7008, 4.8);
        ScoredAttraction m2 = spot(12, "박물관2", "museum", 35.6938, 139.7046, 4.6);
        ScoredAttraction m3 = spot(13, "박물관3", "museum", 35.6930, 139.6995, 4.4);
        ScoredAttraction m4 = spot(14, "박물관4", "museum", 35.6941, 139.7048, 4.2);

        ScheduledDay day = scheduler.schedule(route(List.of(m1, m2), List.of(m3, m4), null),
                new DayMeals(lunch, null), window("09:30", "16:00", true, false),
                HOTEL, transit, 1.0);

        // 오후 중 점수가 가장 낮은 박물관4가 먼저 빠진다
        assertThat(day.dropped()).extracting(DroppedStop::name).startsWith("박물관4");
        assertThat(day.dropped()).extracting(DroppedStop::reason).containsOnly(DropReason.TIME_SHORTAGE);
        assertThat(names(day)).doesNotContain("박물관4");
        assertThat(day.stops().get(day.stops().size() - 1).departure()).isBeforeOrEqualTo(LocalTime.of(16, 0));
        assertThat(day.warnings()).isEmpty();
    }

    @Test
    void 하루_도보_거리를_넘는_구간부터는_대중교통으로_간다() {
        // 10-10 여행 8 이동 조건 "하루 2km 이내 도보". 약 1.1km 간격(걸어서 17분, 도보 기준 30분 안)
        ScoredAttraction n1 = spot(41, "북쪽1", "tourist_attraction", 35.7050, 139.7020, 4.8);
        ScoredAttraction n2 = spot(42, "북쪽2", "tourist_attraction", 35.7150, 139.7020, 4.7);
        ScoredAttraction n3 = spot(43, "북쪽3", "tourist_attraction", 35.7250, 139.7020, 4.6);
        DayRoute route = route(List.of(n1, n2, n3), List.of(), null);
        DayWindow allDay = window("09:30", "21:00", false, false);

        ScheduledDay free = scheduler.schedule(route, new DayMeals(null, null), allDay, HOTEL,
                new TravelOptions(LegMode.TRANSIT, 30), 1.0);
        ScheduledDay limited = scheduler.schedule(route, new DayMeals(null, null), allDay, HOTEL,
                new TravelOptions(LegMode.TRANSIT, 30, false, 2000), 1.0);

        assertThat(free.stops()).extracting(s -> s.travelIn().mode()).containsOnly(LegMode.WALK);
        assertThat(limited.stops()).extracting(s -> s.travelIn().mode())
                .containsExactly(LegMode.WALK, LegMode.TRANSIT, LegMode.TRANSIT);
        int walked = limited.stops().stream().filter(s -> s.travelIn().mode() == LegMode.WALK)
                .mapToInt(s -> s.travelIn().distanceMeters()).sum();
        assertThat(walked).isLessThanOrEqualTo(2000);
    }

    @Test
    void 긴_곳을_빼다가_짧은_곳까지_빠지면_혼자_들어가는_곳은_되돌린다() {
        // 10-10 여행 8 v10 마지막 날(09:30~12:00, 숙소에서 30분 넘게 이동): 박물관 2곳과 40분짜리 平将門塚가 모두 빠져 하루가 비었다
        ScoredAttraction m1 = spot(21, "絶滅メディア博物館", "museum", 35.6984, 139.7731, 4.8);
        ScoredAttraction m2 = spot(22, "秋葉原の博物館", "museum", 35.7020, 139.7740, 4.6);
        ScoredAttraction shortStop = spot(23, "平将門塚", "tourist_attraction", 35.6868, 139.7627, 4.4);

        ScheduledDay day = scheduler.schedule(route(List.of(m1, m2, shortStop), List.of(), null),
                new DayMeals(null, null), window("09:30", "12:00", false, false),
                HOTEL, transit, 1.3);

        assertThat(names(day)).containsExactly("平将門塚");
        assertThat(day.dropped()).extracting(DroppedStop::name).containsExactlyInAnyOrder("絶滅メディア博物館", "秋葉原の博物館");
        assertThat(day.stops().get(0).departure()).isBeforeOrEqualTo(LocalTime.of(12, 0));
    }

    @Test
    void 첫날_16시_시작이면_저녁과_야경이_들어가도록_관광지를_뺀다() {
        ScheduledDay day = scheduler.schedule(route(List.of(a1, a2), List.of(a3, a4), deck),
                new DayMeals(null, dinner), window("16:00", "22:00", false, true),
                HOTEL, transit, 1.0);

        assertThat(find(day, StopType.DINNER).arrival()).isBetween(LocalTime.of(18, 0), LocalTime.of(20, 0));
        assertThat(day.stops().get(day.stops().size() - 1).name()).isEqualTo("전망대");   // 야경이 마지막
        assertThat(day.stops().get(day.stops().size() - 1).departure()).isBeforeOrEqualTo(LocalTime.of(22, 0));
        assertThat(day.dropped()).isNotEmpty();
        assertThat(day.dropped().get(0).name()).isEqualTo("관광지4");   // 점수 가장 낮은 곳
        assertThat(day.warnings()).isEmpty();
    }

    @Test
    void 관광지를_빼도_나아지지_않으면_야경을_뺀다() {
        // 저녁이 늦게 끝나는 하루: 야경 때문에 22시를 넘기지만 관광지는 이미 저녁 전에 끝나 있다
        ScheduledDay day = scheduler.schedule(route(List.of(a1), List.of(), deck),
                new DayMeals(null, dinner), window("09:30", "20:30", false, true),
                HOTEL, transit, 1.0);

        assertThat(names(day)).containsExactly("관광지1", "저녁집");
        assertThat(day.dropped()).extracting(DroppedStop::name).containsExactly("전망대");
    }

    // ── 끼니·시간대 예외 ──

    @Test
    void 저녁이_없으면_야경도_뺀다() {
        ScheduledDay day = scheduler.schedule(route(List.of(a1, a2), List.of(), deck),
                new DayMeals(lunch, null), window("09:30", "16:00", true, false),
                HOTEL, transit, 1.0);

        assertThat(names(day)).doesNotContain("전망대");
        assertThat(day.dropped()).extracting(DroppedStop::name).containsExactly("전망대");
        assertThat(day.dropped().get(0).reason()).isEqualTo(DropReason.NIGHT_WITHOUT_DINNER);
    }

    @Test
    void 식당_후보가_없으면_안내하고_그_끼니는_건너뛴다() {
        PlannedMeal none = PlannedMeal.notFound(Meal.LUNCH, new TravelPoint("기준", 35.69, 139.70));
        ScheduledDay day = scheduler.schedule(route(List.of(a1), List.of(a2), null),
                new DayMeals(none, null), window("09:30", "21:00", true, false),
                HOTEL, transit, 1.0);

        assertThat(names(day)).containsExactly("관광지1", "관광지2");
        assertThat(day.warnings()).hasSize(1);
        assertThat(day.warnings().get(0)).contains("점심");
    }

    @Test
    void 일정을_넣을_수_없는_날은_빈_일정과_안내() {
        ScheduledDay day = scheduler.schedule(route(List.of(a1), List.of(a2), null),
                new DayMeals(null, null), new DayWindow(null, null, false, false),
                HOTEL, transit, 1.0);

        assertThat(day.stops()).isEmpty();
        assertThat(day.warnings()).hasSize(1);
    }

    // ── 속도 배율 ──

    @Test
    void 여유로운_속도는_체류_시간이_길어진다() {
        ScheduledDay normal = scheduler.schedule(route(List.of(a1), List.of(), null),
                new DayMeals(null, null), window("09:30", "21:00", false, false), HOTEL, transit, 1.0);
        ScheduledDay relaxed = scheduler.schedule(route(List.of(a1), List.of(), null),
                new DayMeals(null, null), window("09:30", "21:00", false, false), HOTEL, transit, 1.3);

        assertThat(normal.stops().get(0).stayMinutes()).isEqualTo(40);
        assertThat(relaxed.stops().get(0).stayMinutes()).isEqualTo(50);   // 52 → 50
    }

    @Test
    void 첫_항목은_숙소에서의_이동이다() {
        ScheduledDay day = scheduler.schedule(route(List.of(a1), List.of(), null),
                new DayMeals(null, null), window("09:30", "21:00", false, false), HOTEL, transit, 1.0);

        ScheduledStop first = day.stops().get(0);
        assertThat(first.travelIn().mode()).isEqualTo(LegMode.WALK);
        // 도착 = 출발 시각 + 이동 + 10분 여유
        assertThat(first.arrival()).isEqualTo(LocalTime.of(9, 30).plusMinutes(first.travelIn().minutes() + 10));
    }

    // ── 예비 관광지로 채우기 ──

    private final ScoredAttraction spare1 = spot(21, "예비1", "tourist_attraction", 35.6945, 139.7040, 4.1);
    private final ScoredAttraction spare2 = spot(22, "예비2", "tourist_attraction", 35.6948, 139.7035, 4.0);

    @Test
    void 저녁_전에_한참_비면_예비_관광지를_끼워_넣는다() {
        // 관광지 4곳(각 40분)이 14시대에 끝나서 저녁(18시)까지 3시간 넘게 빈다
        DayMeals meals = new DayMeals(lunch, dinner);
        DayWindow window = window("09:30", "22:00", true, true);

        ScheduledDay without = scheduler.schedule(route(List.of(a1, a2), List.of(a3, a4), deck),
                meals, window, HOTEL, transit, 1.0);
        ScheduledDay filled = scheduler.schedule(route(List.of(a1, a2), List.of(a3, a4), deck, List.of(spare1, spare2)),
                meals, window, HOTEL, transit, 1.0);

        assertThat(names(without)).doesNotContain("예비1", "예비2");
        assertThat(names(filled)).contains("예비1", "예비2");
        assertThat(find(filled, StopType.DINNER).waitMinutes())
                .isLessThan(find(without, StopType.DINNER).waitMinutes());
        assertThat(find(filled, StopType.DINNER).arrival()).isBetween(LocalTime.of(18, 0), LocalTime.of(20, 0));
        assertThat(filled.dropped()).isEmpty();
        assertThat(filled.warnings()).isEmpty();
    }

    @Test
    void 대기가_예비_하나로_충분히_줄면_거기서_멈춘다() {
        // 오후 박물관 2곳이 16시쯤 끝나 저녁 대기가 1시간 40분 → 체류 120분짜리 예비 하나면 충분
        ScoredAttraction m3 = spot(13, "박물관3", "museum", 35.6930, 139.6995, 4.4);
        ScoredAttraction m4 = spot(14, "박물관4", "museum", 35.6941, 139.7048, 4.2);
        ScoredAttraction park = spot(23, "큰예비", "amusement_park", 35.6945, 139.7040, 4.1);

        ScheduledDay day = scheduler.schedule(
                route(List.of(a1, a2), List.of(m3, m4), null, List.of(park, spare2)),
                new DayMeals(lunch, dinner), window("09:30", "21:00", true, true),
                HOTEL, transit, 1.0);

        assertThat(names(day)).contains("큰예비");
        assertThat(find(day, StopType.DINNER).waitMinutes()).isLessThan(DayScheduler.FILL_IDLE_MINUTES);
        assertThat(find(day, StopType.DINNER).arrival()).isBeforeOrEqualTo(LocalTime.of(20, 0));
        assertThat(names(day)).doesNotContain("예비2");
    }

    @Test
    void 대기가_짧으면_예비를_쓰지_않는다() {
        // 박물관(각 90분)이라 오후가 17시 가까이 끝남 → 저녁 대기 1시간 미만
        ScoredAttraction m1 = spot(11, "박물관1", "museum", 35.6926, 139.7008, 4.8);
        ScoredAttraction m2 = spot(12, "박물관2", "museum", 35.6938, 139.7046, 4.6);
        ScoredAttraction m3 = spot(13, "박물관3", "museum", 35.6930, 139.6995, 4.4);
        ScoredAttraction m4 = spot(14, "박물관4", "museum", 35.6941, 139.7048, 4.2);

        ScheduledDay day = scheduler.schedule(route(List.of(m1, m2), List.of(m3, m4), null, List.of(spare1)),
                new DayMeals(lunch, dinner), window("09:30", "21:00", true, true),
                HOTEL, transit, 1.0);

        assertThat(find(day, StopType.DINNER).waitMinutes()).isLessThan(DayScheduler.FILL_IDLE_MINUTES);
        assertThat(names(day)).doesNotContain("예비1");
    }

    @Test
    void 시간이_모자라_뺀_날은_예비로_다시_채우지_않는다() {
        ScoredAttraction m1 = spot(11, "박물관1", "museum", 35.6926, 139.7008, 4.8);
        ScoredAttraction m2 = spot(12, "박물관2", "museum", 35.6938, 139.7046, 4.6);
        ScoredAttraction m3 = spot(13, "박물관3", "museum", 35.6930, 139.6995, 4.4);
        ScoredAttraction m4 = spot(14, "박물관4", "museum", 35.6941, 139.7048, 4.2);

        ScheduledDay day = scheduler.schedule(route(List.of(m1, m2), List.of(m3, m4), null, List.of(spare1)),
                new DayMeals(lunch, null), window("09:30", "16:00", true, false),
                HOTEL, transit, 1.0);

        assertThat(day.dropped()).isNotEmpty();
        assertThat(names(day)).doesNotContain("예비1");
    }

    @Test
    void 멀리_돌아가야_하는_예비는_채우지_않고_가까운_예비를_쓴다() {
        // 실제 DAY2: 점심 뒤에 롯폰기 쪽으로 되돌아가는 なだれ坂가 들어가 이동이 30분 넘게 늘었다
        // 숙소에서 서쪽으로 약 3km 떨어진 예비 (끼우면 오가는 데 20분 넘게 더 걸린다)
        ScoredAttraction far = spot(24, "먼예비", "tourist_attraction", 35.6951, 139.7380, 4.5);

        ScheduledDay day = scheduler.schedule(
                route(List.of(a1, a2), List.of(a3, a4), deck, List.of(far, spare1)),
                new DayMeals(lunch, dinner), window("09:30", "22:00", true, true),
                HOTEL, transit, 1.0);

        assertThat(names(day)).doesNotContain("먼예비");
        assertThat(names(day)).contains("예비1");   // 먼 예비를 건너뛰고 다음 예비를 본다
    }

    @Test
    void 가까운_예비는_이동_상한_안에서_채운다() {
        ScheduledDay noFill = scheduler.schedule(route(List.of(a1, a2), List.of(a3, a4), deck),
                new DayMeals(lunch, dinner), window("09:30", "22:00", true, true), HOTEL, transit, 1.0);
        ScheduledDay filled = scheduler.schedule(route(List.of(a1, a2), List.of(a3, a4), deck, List.of(spare1)),
                new DayMeals(lunch, dinner), window("09:30", "22:00", true, true), HOTEL, transit, 1.0);

        int before = noFill.stops().stream().mapToInt(s -> s.travelIn().minutes()).sum();
        int after = filled.stops().stream().mapToInt(s -> s.travelIn().minutes()).sum();

        assertThat(names(filled)).contains("예비1");
        assertThat(after - before).isLessThanOrEqualTo(DayScheduler.MAX_FILL_DETOUR_MINUTES);
    }


    // ── 꼭 가는 곳 우선 (11-29 지역 테스트) ──

    private static ScoredAttraction must(long id, String name, String types, double lat, double lng, double score) {
        Attraction a = Attraction.builder().id(id).name(name).types(types).mustSee(true)
                .location(GF.createPoint(new Coordinate(lng, lat))).build();
        return new ScoredAttraction(a, TripZone.SHINJUKU, score);
    }

    @Test
    void 시간이_모자라면_꼭_가는_곳은_남기고_약한_곳을_뺀다() {
        // 11-29 도쿄 마지막 날(09:30~13:30): 오후의 新宿御苑(꼭)이 빠지고 오전의 약한 두 곳이 남았다
        ScoredAttraction weak1 = spot(51, "전망실", "tourist_attraction", 35.6896, 139.6921, 4.9);
        ScoredAttraction weak2 = spot(52, "체험공방", "tourist_attraction", 35.6930, 139.7000, 5.0);
        ScoredAttraction gyoen = must(53, "新宿御苑", "park", 35.6852, 139.7100, 5.7);

        ScheduledDay day = scheduler.schedule(route(List.of(weak1, weak2), List.of(gyoen), null),
                new DayMeals(lunch, null), window("09:30", "13:30", true, false),
                HOTEL, transit, 1.0);

        assertThat(names(day)).contains("新宿御苑", "점심집");
        assertThat(day.dropped()).extracting(DroppedStop::name).doesNotContain("新宿御苑").isNotEmpty();
        assertThat(day.stops().get(day.stops().size() - 1).departure()).isBeforeOrEqualTo(LocalTime.of(13, 30));
    }

    @Test
    void 뺄_때는_오전_오후_상관없이_점수_낮은_곳부터() {
        ScoredAttraction low = spot(61, "약한곳", "museum", 35.6926, 139.7008, 4.0);
        ScoredAttraction m2 = spot(62, "박물관2", "museum", 35.6938, 139.7046, 4.9);
        ScoredAttraction m3 = spot(63, "박물관3", "museum", 35.6930, 139.6995, 4.8);
        ScoredAttraction m4 = spot(64, "박물관4", "museum", 35.6941, 139.7048, 4.7);

        ScheduledDay day = scheduler.schedule(route(List.of(low, m2), List.of(m3, m4), null),
                new DayMeals(lunch, null), window("09:30", "16:00", true, false),
                HOTEL, transit, 1.0);

        assertThat(day.dropped()).extracting(DroppedStop::name).first().isEqualTo("약한곳");
    }

    @Test
    void 점심_식당이_관광지에서_멀면_관광을_마치고_나와서_늦은_점심() {
        // 11-29 미야지마: 섬 근처에 식당이 없어 숙소 쪽 식당 → 섬 관광을 다 하고 나와서 먹는다
        ScoredAttraction shrine = spot(71, "섬 신사", "tourist_attraction", 35.7900, 139.7020, 5.4);
        ScoredAttraction view = spot(72, "섬 전망대", "tourist_attraction", 35.7920, 139.7040, 4.9);
        PlannedMeal hotelLunch = meal(Meal.LUNCH, "숙소 근처 점심", 35.6950, 139.7015);

        ScheduledDay day = scheduler.schedule(route(List.of(shrine), List.of(view), null),
                new DayMeals(hotelLunch, null), window("09:30", "21:00", true, false),
                HOTEL, transit, 1.0);

        assertThat(names(day)).containsExactly("섬 신사", "섬 전망대", "숙소 근처 점심");
        assertThat(find(day, StopType.LUNCH).arrival()).isBeforeOrEqualTo(LocalTime.of(16, 0));
        assertThat(day.warnings()).anyMatch(w -> w.contains("늦은 점심"));
        assertThat(day.dropped()).isEmpty();
    }

    @Test
    void 하나도_못_넣는_짧은_날은_머무는_시간을_줄여서라도_한_곳은_넣는다() {
        // 12-05 나고야 마지막 날: 체크아웃 뒤 09:30~11:30, 여유 속도라 박물관·정원이 모두 두 시간 가까이 걸려 하루가 비었다
        ScoredAttraction museum1 = spot(11, "박물관1", "museum", 35.6926, 139.7008, 4.8);
        ScoredAttraction museum2 = spot(12, "박물관2", "museum", 35.6938, 139.7046, 4.6);
        ScheduledDay day = scheduler.schedule(route(List.of(museum1), List.of(museum2), null),
                new DayMeals(null, null), window("09:30", "11:30", false, false), HOTEL, transit, 1.3);

        assertThat(names(day)).containsExactly("박물관1");
        assertThat(day.stops().get(0).stayMinutes()).isLessThan(117);
        assertThat(day.warnings()).anyMatch(w -> w.startsWith("시간이 짧아 박물관1은(는)"));
        assertThat(day.dropped()).extracting(DroppedStop::name).containsExactly("박물관2");
    }
}

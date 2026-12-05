package com.example.japantravelplanner.security;

import com.example.japantravelplanner.attraction.entity.Attraction;
import com.example.japantravelplanner.attraction.entity.AttractionKind;
import com.example.japantravelplanner.attraction.repository.AttractionRepository;
import com.example.japantravelplanner.chat.entity.ChatMessage;
import com.example.japantravelplanner.chat.entity.ChatRole;
import com.example.japantravelplanner.chat.repository.ChatMessageRepository;
import com.example.japantravelplanner.itinerary.entity.Itinerary;
import com.example.japantravelplanner.itinerary.entity.ItineraryDay;
import com.example.japantravelplanner.itinerary.entity.ItineraryStop;
import com.example.japantravelplanner.itinerary.planner.StopType;
import com.example.japantravelplanner.itinerary.repository.ItineraryRepository;
import com.example.japantravelplanner.itinerary.travel.LegMode;
import com.example.japantravelplanner.itinerary.zone.TripZone;
import com.example.japantravelplanner.poster.PosterPageKind;
import com.example.japantravelplanner.poster.TripPoster;
import com.example.japantravelplanner.poster.TripPosterPage;
import com.example.japantravelplanner.poster.TripPosterRepository;
import com.example.japantravelplanner.trip.entity.*;
import com.example.japantravelplanner.trip.region.City;
import com.example.japantravelplanner.trip.repository.TripRepository;
import com.example.japantravelplanner.user.entity.User;
import com.example.japantravelplanner.user.entity.UserRole;
import com.example.japantravelplanner.user.repository.UserRepository;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 보안 통합 테스트 (12-05): 여행 소유권 · 관리자 API · 로그아웃 뒤 토큰 갱신 차단 · 갱신 쿠키 속성.
 * 실제 서버를 띄우고(임의 포트) HTTP 로 부른다. 테스트 전용 DB(application-test.yaml, japan_travel_test)만 쓴다.
 * 평소 테스트에서는 건너뛰고 SECURITY_IT=1 일 때만 (테스트 DB 가 있어야 하므로):
 *   cmd: set SECURITY_IT=1  →  gradlew test --tests "*SecurityIntegrationTest*"
 * 비밀번호·토큰·쿠키 값은 출력하지 않는다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "SECURITY_IT", matches = "1")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SecurityIntegrationTest {

    @LocalServerPort int port;
    @Autowired UserRepository users;
    /** PC .env 에 COOKIE_SECURE=true 를 넣어 두면 테스트도 그 값을 읽는다 (12-05 PC 실행에서 확인) */
    @org.springframework.beans.factory.annotation.Value("${app.security.refresh.cookie-secure:false}") boolean cookieSecure;
    @Autowired TripRepository trips;
    @Autowired AttractionRepository attractions;
    @Autowired ItineraryRepository itineraries;
    @Autowired ChatMessageRepository chats;
    @Autowired TripPosterRepository posters;
    @Autowired org.springframework.transaction.PlatformTransactionManager txManager;
    @Autowired JsonMapper json;

    static final GeometryFactory GF = new GeometryFactory(new PrecisionModel(), 4326);
    static final String PASSWORD = "Test1234pw";   // 테스트 전용 계정 (테스트 DB 에만 있음)
    final HttpClient http = HttpClient.newHttpClient();

    record Session(Long userId, String access, String refresh) {
    }

    Session a, b, admin;
    Long tripA, tripB, tripA2, stopA, stopB, stopA2, posterB;

    // ===================== 준비 =====================

    @BeforeAll
    void setUp() throws Exception {
        String run = Long.toString(System.nanoTime(), 36);
        a = signupAndLogin("sec-a-" + run + "@example.com", "테스트A");
        b = signupAndLogin("sec-b-" + run + "@example.com", "테스트B");
        admin = signupAndLogin("sec-admin-" + run + "@example.com", "관리자");
        new TransactionTemplate(txManager).executeWithoutResult(st -> {
            User u = users.findById(admin.userId()).orElseThrow();
            u.setRole(UserRole.ADMIN);
        });
        tripA = tripWithItinerary(a.userId(), "A의 여행");
        tripB = tripWithItinerary(b.userId(), "B의 여행");
        tripA2 = tripWithItinerary(a.userId(), "A의 대조용 여행");   // 같은 주소가 실제로 있는지 대조 (본인이면 404 가 아니어야)
        stopA = firstStopId(tripA);
        stopB = firstStopId(tripB);
        stopA2 = firstStopId(tripA2);
        chats.save(ChatMessage.builder().trip(trips.findById(tripB).orElseThrow()).role(ChatRole.USER).content("B의 비밀 대화").build());
        posterB = new TransactionTemplate(txManager).execute(st -> {
            TripPoster p = TripPoster.start(trips.findById(tripB).orElseThrow(), 1, "test", java.time.LocalDateTime.now());
            p.addPage(TripPosterPage.of(1, PosterPageKind.values()[0], "1024x1536", "test"));
            return posters.save(p).getId();
        });
    }

    Session signupAndLogin(String email, String nickname) throws Exception {
        HttpResponse<String> s = send("POST", "/api/auth/signup", null, null,
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\",\"nickname\":\"" + nickname + "\"}");
        assertThat(s.statusCode()).as("가입").isEqualTo(201);
        return login(email);
    }

    Session login(String email) throws Exception {
        HttpResponse<String> r = send("POST", "/api/auth/login", null, null,
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(r.statusCode()).as("로그인").isEqualTo(200);
        JsonNode body = json.readTree(r.body());
        return new Session(body.get("userId").asLong(), body.get("accessToken").asString(), refreshValue(r));
    }

    Long tripWithItinerary(Long userId, String title) {
        return new TransactionTemplate(txManager).execute(st -> {
            Trip trip = trips.save(Trip.builder().user(users.getReferenceById(userId)).title(title)
                    .startDate(LocalDate.of(2027, 3, 1)).endDate(LocalDate.of(2027, 3, 2)).travelers(2).budget(1_000_000)
                    .travelPace(TravelPace.NORMAL).interests(new ArrayList<>()).transportMode(TransportMode.PUBLIC_TRANSIT)
                    .accommodationName("테스트 숙소").accommodationAddress("東京都台東区")
                    .accommodationLocation(GF.createPoint(new Coordinate(139.7770, 35.7128)))
                    .region(City.TOKYO.region()).baseCity(City.TOKYO).status(TripStatus.GENERATED)
                    .dayTripCities(new ArrayList<>()).stays(new ArrayList<>()).excludedRestaurantIds(new HashSet<>()).build());
            Attraction place = attractions.save(Attraction.builder().name("テスト寺 " + title).kind(AttractionKind.TEMPLE)
                    .city(City.TOKYO).location(GF.createPoint(new Coordinate(139.7967, 35.7148))).build());
            Attraction place2 = attractions.save(Attraction.builder().name("テスト公園 " + title).kind(AttractionKind.PARK)
                    .city(City.TOKYO).location(GF.createPoint(new Coordinate(139.7740, 35.7156))).build());
            Itinerary it = Itinerary.create(trip, 1, 9.0);
            ItineraryDay day = ItineraryDay.create(1, LocalDate.of(2027, 3, 1), TripZone.ASAKUSA_UENO,
                    LocalTime.of(9, 30), LocalTime.of(21, 0), null, List.of(), List.of());
            day.addStop(stop(1, place));
            day.addStop(stop(2, place2));
            it.addDay(day);
            itineraries.save(it);
            return trip.getId();
        });
    }

    static ItineraryStop stop(int order, Attraction a) {
        return ItineraryStop.builder().stopOrder(order).type(StopType.ATTRACTION).attraction(a)
                .arrivalTime(LocalTime.of(9 + order, 0)).departureTime(LocalTime.of(9 + order, 50)).stayMinutes(50)
                .travelMode(LegMode.WALK).travelMinutes(10).travelDistanceMeters(700).build();
    }

    Long firstStopId(Long tripId) {
        return new TransactionTemplate(txManager).execute(st ->
                itineraries.findFirstByTripIdOrderByVersionNoDesc(tripId).orElseThrow().getDays().get(0).getStops().get(0).getId());
    }

    // ===================== HTTP =====================

    HttpResponse<String> send(String method, String path, String access, String refresh, String body) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (access != null) req.header("Authorization", "Bearer " + access);
        if (refresh != null) req.header("Cookie", "refresh_token=" + refresh);
        if (body != null) req.header("Content-Type", "application/json");
        req.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return http.send(req.build(), HttpResponse.BodyHandlers.ofString());
    }

    static Optional<String> setCookie(HttpResponse<?> r) {
        return r.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith("refresh_token=")).findFirst();
    }

    static String refreshValue(HttpResponse<?> r) {
        String c = setCookie(r).orElseThrow();
        return c.substring("refresh_token=".length(), c.indexOf(';'));
    }

    int itineraryVersionOf(Long tripId) {
        return itineraries.findFirstByTripIdOrderByVersionNoDesc(tripId).orElseThrow().getVersionNo();
    }

    // ===================== 1. 여행 소유권 =====================

    @Test
    @Order(1)
    void 내_여행은_조회_수정되고_남의_여행은_목록에도_없고_조회_수정_삭제가_안_된다() throws Exception {
        // 내 여행 목록: A 의 것만
        HttpResponse<String> list = send("GET", "/api/trips", a.access(), null, null);
        assertThat(list.statusCode()).isEqualTo(200);
        List<Long> ids = new ArrayList<>();
        json.readTree(list.body()).forEach(n -> ids.add(n.get("id").asLong()));
        assertThat(ids).contains(tripA).doesNotContain(tripB);

        // 내 여행: 조회 200, 같은 값으로 수정 200
        assertThat(send("GET", "/api/trips/" + tripA, a.access(), null, null).statusCode()).isEqualTo(200);
        assertThat(send("PUT", "/api/trips/" + tripA, a.access(), null, tripBody(1_000_000)).statusCode()).isEqualTo(200);

        // 남의 여행: 조회·수정·삭제 모두 404 (있는지도 알려 주지 않는다), 데이터 그대로
        Trip before = trips.findById(tripB).orElseThrow();
        assertThat(send("GET", "/api/trips/" + tripB, a.access(), null, null).statusCode()).isEqualTo(404);
        assertThat(send("PUT", "/api/trips/" + tripB, a.access(), null, tripBody(9_999_999)).statusCode()).isEqualTo(404);
        assertThat(send("DELETE", "/api/trips/" + tripB, a.access(), null, null).statusCode()).isEqualTo(404);
        Trip after = trips.findById(tripB).orElseThrow();
        assertThat(after.getBudget()).isEqualTo(before.getBudget());
        assertThat(after.getTitle()).isEqualTo("B의 여행");
    }

    String tripBody(int budget) {
        return """
                {"startDate":"2027-03-01","endDate":"2027-03-02","travelers":2,"budget":%d,"travelPace":"NORMAL",
                 "interests":[],"transportMode":"PUBLIC_TRANSIT","accommodationName":"테스트 숙소","accommodationAddress":"東京都台東区",
                 "region":"KANTO","baseCity":"TOKYO"}""".formatted(budget);
    }

    @Test
    @Order(2)
    void 남의_여행의_일정_항목_채팅_포스터_이력_하위_기능은_모두_404이고_데이터가_그대로다() throws Exception {
        int versionB = itineraryVersionOf(tripB);
        long chatB = chats.findByTripIdOrderByIdAsc(tripB).size();
        List<String> wrong = new ArrayList<>();
        List<String> report = new ArrayList<>();
        for (String[] c : subCalls(tripB, stopB, versionB)) {
            int code = send(c[0], c[1], a.access(), null, c[2]).statusCode();
            report.add(c[0] + " " + c[1].replace("/api/trips/" + tripB, "/trips/{B}") + " → " + code);
            if (code != 404) wrong.add(report.get(report.size() - 1));
        }
        // 대조: 같은 주소를 본인 여행(A2)으로 부르면 404 가 아니어야 한다 (주소 오타로 404 가 난 것이 아님을 확인)
        int versionA2 = itineraryVersionOf(tripA2);
        List<String> missingRoute = new ArrayList<>();
        for (String[] c : subCalls(tripA2, stopA2, versionA2)) {
            if (c[1].contains("/posters/")) continue;   // 포스터는 본인 것도 아직 없어서 404 가 맞다
            if (c[1].endsWith("/places/from-link")) continue;   // 링크 확인은 Google 을 부른다 (테스트에서 부르지 않음)
            int code = send(c[0], c[1], a.access(), null, c[2]).statusCode();
            if (code == 404) missingRoute.add(c[0] + " " + c[1]);
        }
        System.out.println("[보안] 남의 여행 하위 기능\n  " + String.join("\n  ", report));
        assertThat(wrong).as("404 가 아닌 요청").isEmpty();
        assertThat(missingRoute).as("본인 여행인데 404 (주소 확인)").isEmpty();
        assertThat(itineraryVersionOf(tripB)).as("B 일정 버전 그대로").isEqualTo(versionB);
        assertThat(chats.findByTripIdOrderByIdAsc(tripB)).as("B 대화 그대로").hasSize((int) chatB);
        assertThat(posters.findById(posterB)).isPresent();
    }

    List<String[]> subCalls(Long trip, Long stop, int version) {
        String t = "/api/trips/" + trip;
        Long stopB = stop, tripB = trip;
        int versionB = version;
        return List.of(
                new String[]{"GET", t + "/itinerary", null},
                new String[]{"POST", t + "/itinerary/confirm", null},
                new String[]{"GET", t + "/itinerary/budget", null},
                new String[]{"GET", t + "/itinerary/versions", null},
                new String[]{"GET", t + "/itinerary/versions/1", null},
                new String[]{"POST", t + "/itinerary/versions/1/restore", null},
                new String[]{"GET", t + "/itinerary/days/1/rain-plan", null},
                new String[]{"PUT", t + "/itinerary/days/1/title", "{\"title\":\"남의 제목\",\"version\":" + versionB + "}"},
                new String[]{"POST", t + "/itinerary/days/1/optimize", "{\"version\":" + versionB + "}"},
                new String[]{"GET", t + "/itinerary/days/1/meal-suggestions?type=LUNCH&position=1", null},
                new String[]{"GET", t + "/itinerary/days/1/attraction-candidates?position=1", null},
                new String[]{"DELETE", t + "/itinerary/stops/" + stopB, null},
                new String[]{"PUT", t + "/itinerary/stops/" + stopB + "/stay", "{\"minutes\":120,\"version\":" + versionB + "}"},
                new String[]{"GET", t + "/itinerary/stops/" + stopB + "/attraction-candidates", null},
                new String[]{"GET", t + "/chat/messages", null},
                new String[]{"POST", t + "/chat/messages", "{\"content\":\"남의 여행에 보내는 말\"}"},
                new String[]{"GET", t + "/preferences", null},
                new String[]{"GET", t + "/posters/latest", null},
                new String[]{"POST", t + "/posters", "{}"},
                new String[]{"GET", t + "/posters/" + this.posterB + "/pages/1/image", null},
                new String[]{"GET", t + "/excluded-restaurants", null},
                new String[]{"GET", t + "/weather", null},
                new String[]{"GET", t + "/facilities/around-stays", null},
                new String[]{"GET", t + "/places/search?q=test", null},
                new String[]{"POST", t + "/places/from-link", "{\"url\":\"https://maps.app.goo.gl/test\"}"});
    }

    @Test
    @Order(3)
    void 내_여행_ID에_남의_항목_ID나_포스터_ID를_붙이면_404이고_양쪽_다_그대로다() throws Exception {
        int versionA = itineraryVersionOf(tripA), versionB = itineraryVersionOf(tripB);
        String t = "/api/trips/" + tripA;
        assertThat(send("DELETE", t + "/itinerary/stops/" + stopB, a.access(), null, null).statusCode()).isEqualTo(404);
        assertThat(send("PUT", t + "/itinerary/stops/" + stopB + "/stay", a.access(), null,
                "{\"minutes\":120,\"version\":" + versionA + "}").statusCode()).isEqualTo(404);
        assertThat(send("GET", t + "/itinerary/stops/" + stopB + "/attraction-candidates", a.access(), null, null).statusCode()).isEqualTo(404);
        assertThat(send("POST", t + "/itinerary/stops/" + stopB + "/move", a.access(), null,
                "{\"dayNumber\":1,\"position\":0,\"version\":" + versionA + "}").statusCode()).isEqualTo(404);
        assertThat(send("PUT", t + "/itinerary/days/1/order", a.access(), null,
                "{\"stopIds\":[" + stopB + "," + stopA + "],\"version\":" + versionA + "}").statusCode()).isIn(400, 404);
        assertThat(send("GET", t + "/posters/" + posterB + "/pages/1/image", a.access(), null, null).statusCode()).isEqualTo(404);
        assertThat(itineraryVersionOf(tripA)).isEqualTo(versionA);
        assertThat(itineraryVersionOf(tripB)).isEqualTo(versionB);

        // 내 항목은 정상 (머무는 시간 바꾸기 → 새 버전)
        HttpResponse<String> mine = send("PUT", t + "/itinerary/stops/" + stopA + "/stay", a.access(), null,
                "{\"minutes\":70,\"version\":" + versionA + "}");
        assertThat(mine.statusCode()).isEqualTo(200);
        assertThat(itineraryVersionOf(tripA)).isEqualTo(versionA + 1);
    }

    @Test
    @Order(4)
    void 로그인하지_않으면_여행_기능은_401() throws Exception {
        assertThat(send("GET", "/api/trips", null, null, null).statusCode()).isEqualTo(401);
        assertThat(send("GET", "/api/trips/" + tripA + "/itinerary", null, null, null).statusCode()).isEqualTo(401);
        assertThat(send("GET", "/api/trips/" + tripA + "/itinerary", "not-a-token", null, null).statusCode()).isEqualTo(401);
    }

    // ===================== 2. 관리자 API =====================

    @Test
    @Order(5)
    void 관리자_API는_비로그인_401_일반_사용자_403_관리자_200이고_거부된_변경은_정책을_바꾸지_않는다() throws Exception {
        String change = "{\"value\":99,\"apply\":true}";
        String limitPath = "/api/admin/policy/limits/ITINERARY_TRIP_DAILY";
        List<String[]> reads = List.of(new String[]{"GET", "/api/admin/me"}, new String[]{"GET", "/api/admin/usage/daily"},
                new String[]{"GET", "/api/admin/usage/users"}, new String[]{"GET", "/api/admin/policy"}, new String[]{"GET", "/api/admin/audit"});
        String policyBefore = send("GET", "/api/admin/policy", admin.access(), null, null).body();

        for (String[] r : reads) {
            assertThat(send(r[0], r[1], null, null, null).statusCode()).as("비로그인 " + r[1]).isEqualTo(401);
            assertThat(send(r[0], r[1], a.access(), null, null).statusCode()).as("일반 " + r[1]).isEqualTo(403);
            assertThat(send(r[0], r[1], admin.access(), null, null).statusCode()).as("관리자 " + r[1]).isEqualTo(200);
        }
        assertThat(send("PUT", limitPath, null, null, change).statusCode()).isEqualTo(401);
        assertThat(send("PUT", limitPath, a.access(), null, change).statusCode()).isEqualTo(403);
        assertThat(send("PUT", "/api/admin/attractions/1/must-see", a.access(), null, "{\"mustSee\":true}").statusCode()).isEqualTo(403);
        assertThat(send("GET", "/api/admin/policy", admin.access(), null, null).body()).as("거부된 뒤 정책 그대로").isEqualTo(policyBefore);

        // 관리자는 미리보기(apply=false)로 확인 — 정책은 바꾸지 않는다
        assertThat(send("PUT", limitPath, admin.access(), null, "{\"value\":6,\"apply\":false}").statusCode()).isEqualTo(200);
        assertThat(send("GET", "/api/admin/policy", admin.access(), null, null).body()).isEqualTo(policyBefore);
    }

    @Test
    @Order(6)
    void 관리자_권한을_빼면_같은_토큰이라도_바로_403() throws Exception {
        Session temp = signupAndLogin("sec-tmp-" + Long.toString(System.nanoTime(), 36) + "@example.com", "임시관리");
        new TransactionTemplate(txManager).executeWithoutResult(st -> users.findById(temp.userId()).orElseThrow().setRole(UserRole.ADMIN));
        assertThat(send("GET", "/api/admin/me", temp.access(), null, null).statusCode()).isEqualTo(200);
        new TransactionTemplate(txManager).executeWithoutResult(st -> users.findById(temp.userId()).orElseThrow().setRole(UserRole.USER));
        assertThat(send("GET", "/api/admin/me", temp.access(), null, null).statusCode()).isEqualTo(403);
    }

    // ===================== 3. 로그아웃 뒤 갱신 차단 =====================

    @Test
    @Order(7)
    void 로그인_갱신_로그아웃_뒤에는_갱신_토큰으로_새_접근_토큰을_받을_수_없다() throws Exception {
        Session s = login(users.findById(a.userId()).orElseThrow().getEmail());

        // 정상 갱신: 새 접근 토큰 + 새 갱신 쿠키(회전)
        HttpResponse<String> refreshed = send("POST", "/api/auth/refresh", null, s.refresh(), null);
        assertThat(refreshed.statusCode()).isEqualTo(200);
        assertThat(json.readTree(refreshed.body()).get("accessToken").asString()).isNotBlank();
        String rotated = refreshValue(refreshed);
        assertThat(rotated).isNotEqualTo(s.refresh());
        String newAccess = json.readTree(refreshed.body()).get("accessToken").asString();

        // 로그아웃: 204 + 쿠키 지우기(같은 이름·경로, Max-Age=0)
        HttpResponse<String> out = send("POST", "/api/auth/logout", null, rotated, null);
        assertThat(out.statusCode()).isEqualTo(204);
        String cleared = setCookie(out).orElseThrow();
        assertThat(cleared).startsWith("refresh_token=;").contains("Max-Age=0").contains("Path=/api/auth");

        // 서버 쪽 무효: 로그아웃 직전까지 유효했던 갱신 토큰 → 401, 그 전 토큰도 401, 쿠키 없이도 401
        HttpResponse<String> again = send("POST", "/api/auth/refresh", null, rotated, null);
        assertThat(again.statusCode()).isEqualTo(401);
        assertThat(again.body()).doesNotContain("accessToken");
        assertThat(send("POST", "/api/auth/refresh", null, s.refresh(), null).statusCode()).isEqualTo(401);
        assertThat(send("POST", "/api/auth/refresh", null, null, null).statusCode()).isEqualTo(401);

        // 이미 받은 접근 토큰: 서버에 상태가 없는 JWT 라 만료(1시간)까지는 유효하다 (현재 설계, 보고서에 기록)
        assertThat(send("GET", "/api/trips", newAccess, null, null).statusCode()).isEqualTo(200);
    }

    @Test
    @Order(8)
    void 로그아웃은_그_브라우저만_끝내고_다른_브라우저_로그인은_그대로다() throws Exception {
        String email = users.findById(a.userId()).orElseThrow().getEmail();
        Session pc = login(email), phone = login(email);
        assertThat(send("POST", "/api/auth/logout", null, pc.refresh(), null).statusCode()).isEqualTo(204);
        assertThat(send("POST", "/api/auth/refresh", null, pc.refresh(), null).statusCode()).isEqualTo(401);
        assertThat(send("POST", "/api/auth/refresh", null, phone.refresh(), null).statusCode()).isEqualTo(200);
    }

    // ===================== 4. 갱신 쿠키 속성 (Secure 는 COOKIE_SECURE 설정대로) =====================

    @Test
    @Order(9)
    void 갱신_쿠키는_HttpOnly_SameSite_Lax_Path_api_auth_7일이다() throws Exception {
        HttpResponse<String> r = send("POST", "/api/auth/login", null, null,
                "{\"email\":\"" + users.findById(b.userId()).orElseThrow().getEmail() + "\",\"password\":\"" + PASSWORD + "\"}");
        String cookie = setCookie(r).orElseThrow();
        assertThat(cookie).contains("HttpOnly").contains("SameSite=Lax").contains("Path=/api/auth").contains("Max-Age=604800");
        // Secure 는 설정(COOKIE_SECURE) 그대로 — 켜 두었으면 붙고, 끄면 없다
        if (cookieSecure) assertThat(cookie).contains("Secure");
        else assertThat(cookie).doesNotContain("Secure");
        assertThat(r.body()).doesNotContain("refresh");   // 갱신 토큰은 본문에 싣지 않는다 (쿠키로만)
    }
}

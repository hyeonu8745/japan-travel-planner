package com.example.japantravelplanner.place;

import com.example.japantravelplanner.attraction.policy.SensitivePlaces;
import com.example.japantravelplanner.global.exception.BadRequestException;
import com.example.japantravelplanner.trip.entity.Trip;
import com.example.japantravelplanner.trip.region.City;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 우리 데이터에서 장소 찾기 (11-26 사용자 결정: 검색은 우리 데이터만, 없으면 구글 지도 링크로).
 * 여행 권역의 도시 안에서 일본어·한국어·영어 이름으로 찾는다 (띄어쓰기 무시). 민감 장소·폐업한 곳은 뺀다.
 * Google 호출이 없어서 입력하는 동안 바로 불러도 된다.
 */
@Service
@RequiredArgsConstructor
public class PlaceSearchService {

    static final int MAX_LIMIT = 30;
    static final int MIN_QUERY = 1;

    private final NamedParameterJdbcTemplate jdbc;

    /**
     * @param type  ATTRACTION · RESTAURANT · CAFE · null(전부)
     * @param limit 최대 개수 (1~30)
     */
    public List<PlaceItem> search(Trip trip, String query, String type, int limit) {
        String q = alias(normalize(query));
        if (q.length() < MIN_QUERY) throw new BadRequestException("찾을 장소 이름을 입력해주세요.");
        if (q.length() > 50) throw new BadRequestException("검색어가 너무 길어요.");
        int n = Math.max(1, Math.min(MAX_LIMIT, limit));
        List<String> cities = cities(trip);
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("cities", cities)
                .addValue("like", "%" + escape(q) + "%")
                .addValue("likeNoSpace", "%" + escape(q.replace(" ", "")) + "%")
                .addValue("exact", q)
                .addValue("n", n * 2);   // 민감 장소를 빼고도 n 개가 남게
        List<PlaceItem> result = new ArrayList<>();
        if (type == null || type.equals(PlaceItem.ATTRACTION)) result.addAll(attractions(p));
        if (type == null || type.equals(PlaceItem.RESTAURANT) || type.equals(PlaceItem.CAFE)) {
            result.addAll(restaurants(p).stream()
                    .filter(r -> type == null || r.type().equals(type))
                    .toList());
        }
        return result.stream()
                .filter(r -> !SensitivePlaces.isExcluded(r.name()))
                .sorted(java.util.Comparator.comparingInt((PlaceItem r) -> exactness(r, q)))
                .limit(n)
                .toList();
    }

    /** 이 좌표 meters 안의 우리 데이터 (가까운 순, 링크로 찾은 장소가 우리 데이터에 있는지 볼 때) */
    public List<PlaceItem> near(double lat, double lng, double meters) {
        MapSqlParameterSource p = new MapSqlParameterSource().addValue("lat", lat).addValue("lng", lng).addValue("m", meters);
        String where = " WHERE location IS NOT NULL AND ST_DWithin(location::geography, "
                + "ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography, :m) ";
        String order = " ORDER BY ST_Distance(location::geography, ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography) LIMIT 10";
        List<PlaceItem> result = new ArrayList<>(jdbc.query(ATTRACTION_SELECT + where
                + " AND COALESCE(google_match_status, '') <> 'CLOSED'" + order, p, this::attraction));
        result.addAll(jdbc.query(RESTAURANT_SELECT + where.replace("location", "r.location")
                + order.replace("location", "r.location"), p, this::restaurant));
        return result;
    }

    /**
     * 이 좌표 meters 안의 관광지를 볼 만한 순서로 (12-05, 채팅 "그날은 산노미야 근처에서"): 꼭 가는 곳 → 인기도 → 가까운 순.
     * 도시를 가리지 않는다 (숙소 도시 밖 동네도). 민감 장소·폐업은 뺀다
     */
    public List<PlaceItem> attractionsNear(double lat, double lng, double meters, int limit) {
        MapSqlParameterSource p = new MapSqlParameterSource().addValue("lat", lat).addValue("lng", lng).addValue("m", meters)
                .addValue("n", Math.max(1, Math.min(MAX_LIMIT, limit)) * 2);
        String sql = ATTRACTION_SELECT + " WHERE location IS NOT NULL AND ST_DWithin(location::geography, "
                + "ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography, :m) AND COALESCE(google_match_status, '') <> 'CLOSED'"
                + " ORDER BY must_see DESC NULLS LAST, popularity DESC NULLS LAST,"
                + " ST_Distance(location::geography, ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography) LIMIT :n";
        return jdbc.query(sql, p, this::attraction).stream()
                .filter(r -> !SensitivePlaces.isExcluded(r.name()))
                .limit(limit)
                .toList();
    }

    /** 이 도시들의 꼭 가는 관광지 (취향 "다녀온 곳 빼기" 목록, 11-29). 도시 순서 → 인기 순 */
    public List<PlaceItem> mustSee(List<City> cities) {
        if (cities == null || cities.isEmpty()) return List.of();
        MapSqlParameterSource p = new MapSqlParameterSource().addValue("cities", cities.stream().map(City::name).toList());
        List<PlaceItem> found = jdbc.query(ATTRACTION_SELECT + """
                 WHERE must_see = true AND city IN (:cities) AND location IS NOT NULL
                  AND COALESCE(google_match_status, '') <> 'CLOSED'
                ORDER BY popularity DESC NULLS LAST, review_cnt DESC NULLS LAST, id
                """, p, this::attraction);
        List<String> order = cities.stream().map(City::name).toList();
        return found.stream()
                .filter(r -> !SensitivePlaces.isExcluded(r.name()))
                .sorted(java.util.Comparator.comparingInt((PlaceItem r) -> order.indexOf(r.city())))
                .toList();
    }

    /** 관광지 id 로 (다녀온 곳 이름 보여 주기, 최대 50곳) */
    public List<PlaceItem> attractionsByIds(java.util.Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        List<Long> limited = ids.stream().distinct().limit(50).toList();
        MapSqlParameterSource p = new MapSqlParameterSource().addValue("ids", limited);
        List<PlaceItem> found = jdbc.query(ATTRACTION_SELECT + " WHERE id IN (:ids)", p, this::attraction);
        return found.stream().sorted(java.util.Comparator.comparingInt((PlaceItem r) -> limited.indexOf(r.id()))).toList();
    }

    /** Google 장소 id 로 우리 데이터 찾기 */
    public java.util.Optional<PlaceItem> byPlaceId(String placeId) {
        MapSqlParameterSource p = new MapSqlParameterSource().addValue("pid", placeId);
        List<PlaceItem> found = new ArrayList<>(jdbc.query(ATTRACTION_SELECT + " WHERE place_id = :pid LIMIT 1", p, this::attraction));
        if (found.isEmpty()) found.addAll(jdbc.query(RESTAURANT_SELECT + " WHERE r.google_place_id = :pid LIMIT 1", p, this::restaurant));
        return found.stream().findFirst();
    }

    /** 자주 쓰는 줄임말·잘못 쓰는 표기 → 데이터의 이름 */
    static final java.util.Map<String, String> ALIASES = java.util.Map.of(
            "usj", "ユニバーサル・スタジオ・ジャパン",
            "유니버셜", "유니버설",
            "디즈니", "ディズニー");

    static String alias(String q) {
        String key = q.toLowerCase(Locale.ROOT);
        for (var e : ALIASES.entrySet()) {
            if (key.equals(e.getKey())) return e.getValue();
            if (key.contains(e.getKey()) && !e.getKey().matches("[a-z]+")) return q.replace(e.getKey(), e.getValue());
        }
        return q;
    }

    /** 여행 권역의 도시 (예전 여행은 기준 도시) */
    public static List<String> cities(Trip trip) {
        if (trip.hasManyStays()) {   // 숙소 여러 곳 (11-29): 숙소가 있는 권역 모두
            return trip.getStays().stream().map(s -> s.getCity().region()).distinct()
                    .flatMap(r -> City.inRegion(r).stream()).map(City::name).distinct().toList();
        }
        List<City> inRegion = trip.getRegion() == null ? List.of() : City.inRegion(trip.getRegion());
        if (inRegion.isEmpty()) return List.of((trip.getBaseCity() == null ? City.TOKYO : trip.getBaseCity()).name());
        return inRegion.stream().map(City::name).toList();
    }

    static final String ATTRACTION_SELECT = """
            SELECT id, name, name_ko, kind, must_see, rating, review_cnt, photo_thumb, city,
                   official_closed_days, opening_hours, place_id,
                   ST_Y(location::geometry) AS lat, ST_X(location::geometry) AS lng
            FROM public.attractions""";
    /** 체인점은 브랜드 한국어 이름을 쓴다 (체인점 식당에는 한국어 이름이 따로 없다) */
    static final String RESTAURANT_SELECT = """
            SELECT r.id, r.name, COALESCE(r.name_ko, b.name_ko) AS name_ko, COALESCE(r.genre, b.genre_ko) AS genre,
                   b.category AS brand_category, r.rating_val, r.review_cnt,
                   r.budget_lunch, r.budget_dinner, r.city, r.closed_days, r.nearest_station, r.google_place_id,
                   ST_Y(r.location::geometry) AS lat, ST_X(r.location::geometry) AS lng
            FROM public.restaurants r LEFT JOIN public.chain_brands b ON b.id = r.brand_id""";

    private List<PlaceItem> attractions(MapSqlParameterSource p) {
        return jdbc.query(ATTRACTION_SELECT + """
                 WHERE city IN (:cities) AND location IS NOT NULL
                  AND COALESCE(google_match_status, '') <> 'CLOSED'
                  AND (name ILIKE :like OR name_ko ILIKE :like OR name_en ILIKE :like
                       OR replace(name_ko, ' ', '') ILIKE :likeNoSpace)
                ORDER BY must_see DESC, popularity DESC NULLS LAST, review_cnt DESC NULLS LAST, id
                LIMIT :n
                """, p, this::attraction);
    }

    private List<PlaceItem> restaurants(MapSqlParameterSource p) {
        return jdbc.query(RESTAURANT_SELECT + """
                 WHERE r.city IN (:cities) AND r.location IS NOT NULL
                  AND (r.name ILIKE :like OR r.name_ko ILIKE :like OR replace(r.name_ko, ' ', '') ILIKE :likeNoSpace
                       OR b.name ILIKE :like OR b.name_ko ILIKE :like OR replace(b.name_ko, ' ', '') ILIKE :likeNoSpace)
                ORDER BY r.rating_val DESC NULLS LAST, r.review_cnt DESC NULLS LAST, r.id
                LIMIT :n
                """, p, this::restaurant);
    }

    private PlaceItem attraction(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        String closed = rs.getString("official_closed_days");
        if (closed != null && closed.strip().matches("무휴|없음|연중무휴|상시 개방")) closed = "연중무휴";
        if (closed == null || closed.isBlank()) {
            closed = koreanDays(com.example.japantravelplanner.itinerary.candidate.SeasonalClosures
                    .closedDaysOsmText(rs.getString("opening_hours")));
        }
        return new PlaceItem(PlaceItem.ATTRACTION, PlaceItem.OUR_DATA, rs.getLong("id"), rs.getString("place_id"),
                rs.getString("name"), rs.getString("name_ko"), rs.getString("city"), cityLabel(rs.getString("city")),
                rs.getString("kind"), (Double) rs.getObject("rating"), (Integer) rs.getObject("review_cnt"),
                null, null, closed, null, rs.getBoolean("must_see"), rs.getString("photo_thumb"), null,
                rs.getDouble("lat"), rs.getDouble("lng"));
    }

    private PlaceItem restaurant(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        String genre = rs.getString("genre");
        String type = isCafe(genre) || "CAFE".equals(rs.getString("brand_category")) ? PlaceItem.CAFE : PlaceItem.RESTAURANT;
        return new PlaceItem(type, PlaceItem.OUR_DATA, rs.getLong("id"), rs.getString("google_place_id"),
                rs.getString("name"), rs.getString("name_ko"), rs.getString("city"), cityLabel(rs.getString("city")),
                genre, (Double) rs.getObject("rating_val"), (Integer) rs.getObject("review_cnt"),
                rs.getString("budget_lunch"), rs.getString("budget_dinner"),
                koreanDays(rs.getString("closed_days")), shortStation(rs.getString("nearest_station")),
                false, null, null, rs.getDouble("lat"), rs.getDouble("lng"));
    }

    /** 0 = 이름이 검색어와 같음, 1 = 검색어로 시작, 2 = 그 밖 (같은 값끼리는 DB 순서: 꼭 가는 곳·인기·평점) */
    static int exactness(PlaceItem r, String q) {
        String lower = q.toLowerCase(Locale.ROOT).replace(" ", "");
        for (String name : new String[]{r.name(), r.nameKo()}) {
            if (name == null) continue;
            String n = normalize(name).toLowerCase(Locale.ROOT).replace(" ", "");
            if (n.equals(lower)) return 0;
        }
        for (String name : new String[]{r.name(), r.nameKo()}) {
            if (name == null) continue;
            String n = normalize(name).toLowerCase(Locale.ROOT).replace(" ", "");
            if (n.startsWith(lower)) return 1;
        }
        return 2;
    }

    public static boolean isCafe(String genre) {
        return genre != null && (genre.contains("カフェ") || genre.contains("喫茶") || genre.contains("コーヒー") || genre.contains("카페"));
    }

    /** NFKC, 앞뒤 공백, 공백 여러 개를 하나로 */
    static String normalize(String s) {
        if (s == null) return "";
        return Normalizer.normalize(s, Normalizer.Form.NFKC).strip().replaceAll("\\s+", " ");
    }

    /** LIKE 특수 문자 그대로 찾기 */
    static String escape(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static final List<String> EN = List.of("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN");
    private static final String KO = "월화수목금토일";

    /** "TUE,WED" → "화요일, 수요일" (없으면 null) */
    public static String koreanDays(String codes) {
        if (codes == null || codes.isBlank()) return null;
        List<String> out = new ArrayList<>();
        for (String c : codes.split(",")) {
            int i = EN.indexOf(c.strip().toUpperCase(Locale.ROOT));
            if (i >= 0) out.add(KO.charAt(i) + "요일");
        }
        return out.isEmpty() ? null : String.join(", ", out);
    }

    private static final Pattern STATION = Pattern.compile("([^\\s　「」]+駅)から([\\d,]+)m");

    /** 타베로그 "…別府駅から264m" → "別府駅 264m" (마지막 것) */
    public static String shortStation(String text) {
        if (text == null) return null;
        Matcher m = STATION.matcher(text);
        String last = null;
        while (m.find()) last = m.group(1) + " " + m.group(2) + "m";
        return last;
    }

    public static String cityLabel(String code) {
        return City.of(code).map(City::label).orElse(null);
    }
}

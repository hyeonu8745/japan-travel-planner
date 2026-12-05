package com.example.japantravelplanner.itinerary.planner;

import com.example.japantravelplanner.attraction.entity.Attraction;
import com.example.japantravelplanner.itinerary.candidate.FullDayParks;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 장소 종류별 체류 시간(분). Google type이 여러 개 붙어 있으면 아래 순서에서 먼저 맞는 것을 쓴다.
 * 전망대 > 놀이공원·동물원·수족관 > 박물관·미술관 > 사찰·신사 > 공원·정원 > 쇼핑·시장 > 기타
 * (도쿄타워에 shopping_mall이 같이 붙어 있어도 전망대로 보기 위해 순서를 이렇게 둠)
 * 시간은 속도 배율을 곱한 뒤 5분 단위로 반올림
 */
public final class StayTimes {

    public static final int OTHER = 40;
    /** 저녁 뒤 야경 장소(전망대가 아닌 곳: 해변·거리·조명 켠 절)는 야경만 보고 나온다. 낮처럼 공원 75분을 잡으면 22시를 넘긴다 */
    public static final int NIGHT_VIEW = 40;
    public static final int LUNCH = 60;
    public static final int DINNER = 90;

    /**
     * 종류로는 맞지 않는 곳의 체류 시간(분, 속도 배율 없음). 오가는 탈것·산길이 체류에 들어가는 곳.
     * 弥山: 모미지다니역 → 로프웨이 약 15분(갈아타기 포함) → 시시이와역에서 산꼭대기까지 걸어서 약 30분, 돌아올 때도 같음
     * + 꼭대기 경치 약 20분 → 약 2시간 (11-29, 로프웨이 안내 기준. 신사에서 로프웨이역까지 이동은 이동 시간으로 따로 계산)
     */
    static final Map<String, Integer> FIXED_MINUTES = Map.of("弥山山頂展望台", 120,
            // 12-04 테마 시설 보충: 해리포터 스튜디오 투어는 보통 3~4시간, 영화마을은 반나절
            "ワーナー ブラザース スタジオツアー東京 - メイキング・オブ・ハリー・ポッター", 240,
            "東映太秦映画村", 180);

    /**
     * 종류 기본값(절·신사 50분)으로는 모자라는 넓은 곳의 기본 체류 시간 (여행 속도 배율은 곱한다).
     * 12-05 사용자: 기요미즈데라는 본당·오토와 폭포·산넨자카까지 보느라 오래 걸리고, 후시미 이나리는 센본도리이 구경 90분 정도
     */
    static final Map<String, Integer> BASE_MINUTES = Map.of(
            "清水寺", 120,
            "伏見稲荷大社", 90);

    private static final Map<Set<String>, Integer> RULES = new LinkedHashMap<>();

    static {
        RULES.put(Set.of("observation_deck"), 60);
        RULES.put(Set.of("spa"), 90);   // 당일 온천 (11-29)
        RULES.put(Set.of("amusement_park", "zoo", "aquarium"), 120);
        RULES.put(Set.of("museum", "art_museum", "art_gallery"), 90);
        RULES.put(Set.of("buddhist_temple", "shinto_shrine", "hindu_temple", "place_of_worship",
                "mosque", "church"), 50);
        RULES.put(Set.of("park", "garden", "botanical_garden", "national_park", "state_park"), 75);
        RULES.put(Set.of("shopping_mall", "market", "department_store"), 90);
    }

    /** 정적 메서드만 쓴다 */
    private StayTimes() {
    }

    /**
     * 관광지 체류 시간 (종류별 기본 × 여행 속도 배율). 하루를 쓰는 테마파크(USJ 등)는 배율 없이 {@link FullDayParks#STAY_MINUTES}
     */
    public static int of(Attraction attraction, double multiplier) {
        if (FullDayParks.isFullDay(attraction)) return FullDayParks.STAY_MINUTES;
        Integer fixed = FIXED_MINUTES.get(attraction.getName());
        if (fixed != null) return fixed;
        Integer base = BASE_MINUTES.get(attraction.getName());
        if (base != null && "KYOTO".equals(String.valueOf(attraction.getCity()))) return scaled(base, multiplier);
        return scaled(baseOf(attraction.typesOrKind()), multiplier);
    }

    /** 관광지의 기본 체류 시간 (배율 적용 전) */
    public static int baseOf(String typesCsv) {
        if (typesCsv == null || typesCsv.isBlank()) return OTHER;
        Set<String> types = Set.copyOf(Arrays.stream(typesCsv.split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).toList());
        for (Map.Entry<Set<String>, Integer> rule : RULES.entrySet()) {
            if (!java.util.Collections.disjoint(types, rule.getKey())) return rule.getValue();
        }
        return OTHER;
    }

    /** 저녁 뒤 야경 장소의 기본 체류 시간 (전망대는 낮과 같고, 나머지는 NIGHT_VIEW) */
    public static int nightBaseOf(String typesCsv) {
        int base = baseOf(typesCsv);
        return base == RULES.get(Set.of("observation_deck")) ? base : NIGHT_VIEW;
    }

    /** 속도 배율을 곱하고 5분 단위로 반올림 (최소 5분) */
    public static int scaled(int baseMinutes, double multiplier) {
        int rounded = (int) (Math.round(baseMinutes * multiplier / 5.0) * 5);
        return Math.max(5, rounded);
    }
}
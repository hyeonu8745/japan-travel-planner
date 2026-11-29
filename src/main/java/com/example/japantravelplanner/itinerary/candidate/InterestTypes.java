package com.example.japantravelplanner.itinerary.candidate;

import com.example.japantravelplanner.attraction.entity.Attraction;
import com.example.japantravelplanner.trip.entity.Interest;

import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 관광지가 관심사와 맞는지 (점수 가산 AttractionScorer, 고른 이유 칩 StopReasons가 같이 쓴다)
 *  - 야경: 대표 야경 명소(NightSpots)만. observation_deck·landmark·bridge type 만으로는 맞다고 보지 않는다
 *    (작은 무료 전망 공간이 가산점을 받아 아침 첫 장소로 들어가지 않게)
 *  - 나머지: Google Places type
 */
public final class InterestTypes {

    /** 정적 메서드만 쓴다 */
    private InterestTypes() {
    }

    /** 11-29 새 관심사: Google type 또는 확장 데이터 종류 이름표 */
    private static final Map<Interest, Set<String>> NEW_TYPES = Map.of(
            Interest.NATURE, Set.of("park", "national_park", "garden", "botanical_garden", "hiking_area", "beach", "scenic_spot"),
            Interest.MUSEUM, Set.of("museum", "art_gallery", "art_museum", "history_museum"),
            Interest.THEME_PARK, Set.of("amusement_park", "zoo", "aquarium", "water_park", "wildlife_park"),
            Interest.ONSEN, Set.of("spa", "public_bath", "sauna"));

    /** 이름으로 보는 새 관심사 (종류 칸에 없는 동물원·수족관·온천·애니 성지) */
    private static final Map<Interest, java.util.regex.Pattern> NAMES = Map.of(
            Interest.NATURE, java.util.regex.Pattern.compile("庭園|御苑|植物園|渓谷|峡|滝|湖|海岸|岬|高原|自然|森林|花園|梅林"),
            Interest.MUSEUM, java.util.regex.Pattern.compile("博物館|美術館|資料館|記念館|ミュージアム|(?i:museum)"),
            Interest.THEME_PARK, java.util.regex.Pattern.compile("動物園|水族館|サファリ|アクアリウム|海遊館|美ら海|マリンワールド|シーパラダイス|アクアパーク|海響館|"
                    + "テーマパーク|遊園地|ユニバーサル|ディズニー|富士急|(?i:zoo|aquarium)"),
            Interest.ONSEN, java.util.regex.Pattern.compile("温泉|足湯|地獄|湯畑|体験|工房|(?i:onsen)"),
            Interest.SUBCULTURE, java.util.regex.Pattern.compile("ポケモン|ジブリ|アニメ|ガンダム|ワンピース|コナン|まんが|マンガ|漫画|サンリオ|"
                    + "キャラクター|アキバ|秋葉原|中野ブロードウェイ|ジャンプ|ドラゴンボール|ゲーム|太秦映画村|手塚治虫|藤子|鬼太郎|"
                    + "ハローキティ|スーパー・ニンテンドー|任天堂|チームラボ|(?i:pok[eé]mon|ghibli|anime|nintendo|teamlab)"));

    private static final Map<Interest, Set<String>> TYPES = Map.of(
            // 박물관·미술관은 넣지 않는다 (팀랩·건담 베이스 같은 곳까지 "관심사: 전통 명소"가 된다)
            Interest.TRADITIONAL, Set.of("buddhist_temple", "shinto_shrine", "place_of_worship",
                    "historical_landmark", "historical_place"),
            // store, clothing_store 같은 범용 태그는 모스크·박물관 기념품점에도 붙어서 제외
            Interest.SHOPPING, Set.of("shopping_mall", "market", "department_store"),
            // food_store는 식료품점 태그라 관광지 성격과 무관해서 제외
            Interest.FOOD, Set.of("market")
    );

    /** 이름에 이 말이 있으면 market이어도 먹거리 시장이 아니다 (주방용품 거리) */
    private static final java.util.List<String> NOT_FOOD_NAMES = java.util.List.of("道具", "かっぱ橋", "合羽橋");

    /** 관심사와 어울리는 type (야경은 type이 아니라 NightSpots 목록으로 판단해서 비어 있다) */
    public static Set<String> of(Interest interest) {
        return TYPES.getOrDefault(interest, Set.of());
    }

    /** 관광지가 관심사와 맞는지 (야경은 대표 야경 명소만, 나머지는 Google 종류) */
    public static boolean matches(Interest interest, Attraction attraction) {
        if (attraction == null) return false;
        if (interest == Interest.NIGHT_VIEW) return NightSpots.isRepresentative(attraction);
        if (NAMES.containsKey(interest) || NEW_TYPES.containsKey(interest)) return matchesNew(interest, attraction);
        if (attraction.typesOrKind() == null) return false;
        Set<String> types = Arrays.stream(attraction.typesOrKind().split(","))
                .map(String::trim).collect(Collectors.toSet());
        if (interest == Interest.FOOD && !isFoodMarket(attraction, types)) return false;
        return of(interest).stream().anyMatch(types::contains);
    }

    /** 새 관심사 (11-29): 종류 이름표 또는 이름. 자연은 건물 전망대·성은 빼고 본다 */
    private static boolean matchesNew(Interest interest, Attraction attraction) {
        String name = attraction.getName() == null ? "" : attraction.getName();
        var pattern = NAMES.get(interest);
        if (pattern != null && pattern.matcher(name).find()) return true;
        if (attraction.typesOrKind() == null) return false;
        Set<String> types = Arrays.stream(attraction.typesOrKind().split(","))
                .map(String::trim).collect(Collectors.toSet());
        if (interest == Interest.NATURE && (types.contains("observation_deck") || types.contains("historical_landmark"))) return false;
        return NEW_TYPES.getOrDefault(interest, Set.of()).stream().anyMatch(types::contains);
    }

    /**
     * market type 중 먹거리와 상관없는 곳은 '현지 음식'으로 보지 않는다.
     * 요약에 "관심사 '현지 음식'에 맞는 곳: アメ横商店街, かっぱ橋道具街"가 나왔다 — 갓파바시는 주방용품 거리다.
     * 할인점(ドン・キホーテ)도 market이 붙어 있어 뺀다
     */
    private static boolean isFoodMarket(Attraction attraction, Set<String> types) {
        String name = attraction.getName() == null ? "" : attraction.getName();
        if (NOT_FOOD_NAMES.stream().anyMatch(name::contains)) return false;
        return !types.contains("discount_store");
    }
}

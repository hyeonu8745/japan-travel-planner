package com.example.japantravelplanner.place;

import com.example.japantravelplanner.attraction.policy.SensitivePlaces;
import com.example.japantravelplanner.global.util.GeoUtils;
import com.example.japantravelplanner.trip.entity.Trip;
import com.example.japantravelplanner.trip.region.City;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 사용자가 넣으려는 장소 검사 (11-22·11-26 사용자 결정, 7·8단계 C). 막을 것은 넣지 않고 이유를, 경고는 넣되 안내를.
 *
 * 막기: 민감 장소(SensitivePlaces), 성인·유흥 시설(이름·종류), 장소가 아닌 곳(주소·도로·행정 구역),
 *       여행과 상관없는 시설(병원·학교·회사·관공서·주택), 폐업, 여행 권역 밖
 * 경고: 임시 휴업, 숙소에서 먼 곳 (20km 넘게)
 * 그날 휴무·예약은 날짜가 정해지는 넣기 단계에서 (VisitInfo·SeasonalClosures)
 *
 * @param allowed  넣을 수 있는지 (blocks 가 비어 있으면 true)
 * @param blocks   막는 이유
 * @param warnings 넣어도 되지만 알릴 것
 * @param kind     ATTRACTION · RESTAURANT · CAFE (Google 종류로 짐작)
 */
public record PlaceCheck(boolean allowed, List<String> blocks, List<String> warnings, String kind) {

    /** 성인·유흥 시설 이름 (SensitivePlaces 에 없는 업소 종류) */
    static final Pattern ADULT_NAME = Pattern.compile(String.join("|",
            "ソープ", "ヘルス", "風俗", "キャバクラ", "キャバレー", "ホストクラブ", "ガールズバー", "セクキャバ", "おっパブ",
            "ピンサロ", "デリヘル", "ストリップ", "アダルト", "成人", "ラブホ", "レンタルルーム", "出会い"));
    static final Set<String> ADULT_TYPES = Set.of("night_club", "casino", "adult_entertainment_store", "adult_entertainment_club");
    /** 여행지가 아닌 시설 */
    static final Set<String> NOT_FOR_TRIP = Set.of("hospital", "doctor", "dentist", "medical_clinic", "medical_lab", "pharmacy",
            "physiotherapist", "school", "primary_school", "secondary_school", "preschool", "corporate_office", "police",
            "local_government_office", "courthouse", "fire_station", "insurance_agency", "lawyer", "accounting",
            "real_estate_agency", "apartment_building", "apartment_complex", "housing_complex", "condominium_complex",
            "funeral_home", "storage", "moving_company", "car_repair");
    /** 주소·행정 구역 종류 (이것뿐이면 장소가 아니다) */
    static final Set<String> ADDRESS_TYPES = Set.of("street_address", "premise", "subpremise", "route", "postal_code",
            "plus_code", "geocode", "political", "locality", "sublocality", "sublocality_level_1", "sublocality_level_2",
            "sublocality_level_3", "sublocality_level_4", "sublocality_level_5", "administrative_area_level_1",
            "administrative_area_level_2", "administrative_area_level_3", "administrative_area_level_4",
            "administrative_area_level_5", "country", "postal_town", "intersection", "colloquial_area");
    static final Set<String> FOOD_TYPES = Set.of("restaurant", "meal_takeaway", "meal_delivery", "bar", "pub",
            "izakaya_restaurant", "ramen_restaurant", "sushi_restaurant", "japanese_restaurant", "fast_food_restaurant",
            "barbecue_restaurant", "steak_house", "yakiniku_restaurant");
    static final Set<String> CAFE_TYPES = Set.of("cafe", "coffee_shop", "tea_house", "cat_cafe", "dessert_shop", "bakery",
            "confectionery", "ice_cream_shop");

    /** 권역 도시 반경에서 이만큼 더 나가도 권역 안으로 본다 (지브리 파크 = 나고야 중심 약 16km, 11-29) */
    static final double REGION_MARGIN_KM = 40;
    /** 숙소에서 이보다 멀면 경고 */
    static final double FAR_FROM_HOTEL_KM = 20;

    /**
     * @param name           장소 이름 (일본어가 있으면 일본어)
     * @param types          Google 종류 (우리 데이터면 빈 목록)
     * @param businessStatus Google 영업 상태 (OPERATIONAL·CLOSED_TEMPORARILY·CLOSED_PERMANENTLY, 모르면 null)
     */
    public static PlaceCheck of(String name, List<String> types, String primaryType, String businessStatus,
                                double lat, double lng, Trip trip) {
        List<String> blocks = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<String> t = types == null ? List.of() : types;
        String n = name == null ? "" : Normalizer.normalize(name, Normalizer.Form.NFKC);

        if (SensitivePlaces.isExcluded(n)) blocks.add("추천하지 않는 장소라 일정에 넣을 수 없어요.");
        if (ADULT_NAME.matcher(n).find() || t.stream().anyMatch(ADULT_TYPES::contains)) {
            blocks.add("성인·유흥 시설은 일정에 넣을 수 없어요.");
        }
        if (!t.isEmpty() && t.stream().allMatch(ADDRESS_TYPES::contains)) {
            blocks.add("장소가 아니라 주소나 지역이에요. 가게나 관광지를 열어서 링크를 복사해 주세요.");
        } else if ((primaryType != null && NOT_FOR_TRIP.contains(primaryType))
                || (primaryType == null && !t.isEmpty() && NOT_FOR_TRIP.contains(t.get(0)))) {
            blocks.add("병원·학교·회사·주택처럼 여행지가 아닌 곳은 일정에 넣을 수 없어요.");
        }
        if ("CLOSED_PERMANENTLY".equals(businessStatus)) blocks.add("폐업한 곳이에요.");
        if ("CLOSED_TEMPORARILY".equals(businessStatus)) warnings.add("지금 임시 휴업 중이에요. 여행 날짜에 여는지 확인해 주세요.");

        if (!inRegion(lat, lng, trip)) {
            blocks.add("여행 권역(" + (trip.getRegion() == null ? "" : trip.getRegion().label()) + ") 밖이에요.");
        } else if (trip.getAccommodationLocation() != null) {
            double km = GeoUtils.distanceMeters(trip.getAccommodationLocation().getY(), trip.getAccommodationLocation().getX(), lat, lng) / 1000;
            if (km > FAR_FROM_HOTEL_KM) {
                int minutes = (int) Math.ceil(km * 1000 * 1.3 / 333) + 8;
                warnings.add("숙소에서 약 " + Math.round(km) + "km 떨어져 있어요 (대중교통 약 " + roundTen(minutes) + "분).");
            }
        }
        return new PlaceCheck(blocks.isEmpty(), List.copyOf(blocks), List.copyOf(warnings), kindOf(t, primaryType));
    }

    /** 여행 권역의 도시 중 하나의 반경 + 40km 안 */
    static boolean inRegion(double lat, double lng, Trip trip) {
        List<City> cities = trip.getRegion() == null ? List.of(trip.getBaseCity()) : City.inRegion(trip.getRegion());
        return cities.stream().anyMatch(c -> c != null
                && GeoUtils.distanceMeters(c.centerLat(), c.centerLng(), lat, lng) <= (c.radiusKm() + REGION_MARGIN_KM) * 1000);
    }

    /** Google 종류 → 관광지·식당·카페 */
    static String kindOf(List<String> types, String primaryType) {
        String p = primaryType == null ? "" : primaryType;
        if (CAFE_TYPES.contains(p)) return PlaceItem.CAFE;
        if (FOOD_TYPES.contains(p) || p.endsWith("_restaurant")) return PlaceItem.RESTAURANT;
        if (types.stream().anyMatch(CAFE_TYPES::contains) && types.stream().noneMatch(FOOD_TYPES::contains)) return PlaceItem.CAFE;
        if (types.stream().anyMatch(x -> FOOD_TYPES.contains(x) || x.endsWith("_restaurant"))) return PlaceItem.RESTAURANT;
        return PlaceItem.ATTRACTION;
    }

    private static int roundTen(int minutes) {
        return Math.max(10, Math.round(minutes / 10f) * 10);
    }
}

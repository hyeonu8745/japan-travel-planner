package com.example.japantravelplanner.facility.dto;

import com.example.japantravelplanner.facility.entity.Facility;
import com.example.japantravelplanner.facility.entity.FacilityType;
import com.example.japantravelplanner.global.util.GeoUtils;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * 편의 시설 한 곳 (OpenStreetMap, 화면에 "© OpenStreetMap contributors" 표시).
 *
 * @param name           이름 (없으면 null → 화면은 typeLabel 로)
 * @param distanceMeters 기준 위치(숙소·역)에서 직선 거리
 * @param openingHours   OSM 운영 시간 글자 그대로 (예: "04:50-24:30", "24/7")
 * @param paid           요금 (true 유료 · false 무료 · null 모름)
 * @param mapsUrl        구글 지도에서 그 위치 열기
 */
public record FacilityDto(Long id, FacilityType type, String typeLabel, String name, double lat, double lng,
                          int distanceMeters, String openingHours, Boolean paid, String operator, String level,
                          String bathType, String mapsUrl) {

    public static FacilityDto of(Facility f, double fromLat, double fromLng) {
        double lat = GeoUtils.lat(f.getLocation()), lng = GeoUtils.lng(f.getLocation());
        String name = koreanName(f.displayName());
        String query = lat + "," + lng;
        return new FacilityDto(f.getId(), f.getType(), f.getType().label(), name, lat, lng,
                (int) Math.round(GeoUtils.distanceMeters(fromLat, fromLng, lat, lng)), blankToNull(f.getOpeningHours()),
                paid(f.getFee()), blankToNull(f.getOperator()), blankToNull(f.getLevel()), blankToNull(f.getBathType()),
                "https://www.google.com/maps/search/?api=1&query=" + URLEncoder.encode(query, StandardCharsets.UTF_8));
    }

    /** 흔한 체인 이름은 한국어로, 종류 이름뿐인 이름("Geldautomat", "コインロッカー")은 비운다 */
    static String koreanName(String name) {
        if (name == null || name.isBlank()) return null;
        String n = name.trim();
        String key = n.replace("-", "").replace("・", "").replace(" ", "").toLowerCase();
        if (GENERIC.contains(key)) return null;
        return CHAINS.getOrDefault(key, n);
    }

    private static final java.util.Set<String> GENERIC = java.util.Set.of("geldautomat", "atm", "コインロッカー",
            "coinlocker", "coinlockers", "locker", "lockers", "toilet", "toilets", "トイレ", "公衆トイレ", "convenience",
            "exchange", "両替所");

    private static final java.util.Map<String, String> CHAINS = java.util.Map.ofEntries(
            java.util.Map.entry("セブンイレブン", "세븐일레븐"), java.util.Map.entry("7eleven", "세븐일레븐"),
            java.util.Map.entry("ファミリーマート", "패밀리마트"), java.util.Map.entry("familymart", "패밀리마트"),
            java.util.Map.entry("ローソン", "로손"), java.util.Map.entry("lawson", "로손"),
            java.util.Map.entry("ナチュラルローソン", "내추럴 로손"), java.util.Map.entry("ローソンストア100", "로손 스토어 100"),
            java.util.Map.entry("ミニストップ", "미니스톱"), java.util.Map.entry("デイリーヤマザキ", "데일리 야마자키"),
            java.util.Map.entry("セイコーマート", "세이코마트"), java.util.Map.entry("ニューデイズ", "뉴데이즈"),
            java.util.Map.entry("newdays", "뉴데이즈"),
            java.util.Map.entry("セブン銀行", "세븐은행 ATM"), java.util.Map.entry("ローソン銀行", "로손은행 ATM"),
            java.util.Map.entry("ゆうちょ銀行", "유초은행 ATM"), java.util.Map.entry("イーネット", "E-net ATM"));

    static Boolean paid(String fee) {
        if (fee == null || fee.isBlank()) return null;
        String v = fee.trim().toLowerCase();
        if (v.equals("no") || v.equals("free") || v.equals("0")) return false;
        return true;   // yes, 금액 글자
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}

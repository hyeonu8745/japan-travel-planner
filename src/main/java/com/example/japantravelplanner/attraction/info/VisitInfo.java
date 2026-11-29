package com.example.japantravelplanner.attraction.info;

import com.example.japantravelplanner.attraction.entity.Attraction;
import com.example.japantravelplanner.attraction.entity.NightInfo;
import com.example.japantravelplanner.attraction.entity.OfficialInfo;
import com.example.japantravelplanner.itinerary.candidate.SeasonalClosures;

import java.time.DayOfWeek;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 관광지 운영 정보 (11-29, 7·8단계 B): 공식 정보(공식 사이트에서 확인한 것)가 있으면 그것, 없으면 OSM 값.
 * 일정·상세 응답에 그대로 내려 보낸다. 모두 우리 데이터라 Google 호출이 없다.
 *
 * @param status       운영 상태 (운영·상시 개방·내부 관람 불가, 없으면 null)
 * @param hours        운영 시간 (공식 한국어, 없으면 OSM 영업시간을 한국어로 바꾼 것)
 * @param closedDays   휴관일 (공식 한국어, 없으면 OSM 요일 휴무 "월요일")
 * @param fee          입장료 (공식 한국어, 없으면 OSM 유료·무료)
 * @param reservation  예약 안내 원문 (예: "필수 (전화 예약만 가능, 1개월 전부터)")
 * @param reservationLevel REQUIRED 필수 · RECOMMENDED 권장 · SOMETIMES 평소 불필요(특별전·투어 등은 예약) · NONE 불필요 · null 모름
 * @param url          공식 사이트
 * @param night        야경 정보 (야경 명소만, 없으면 null)
 */
public record VisitInfo(String status, String hours, String closedDays, String fee, String reservation,
                        String reservationLevel, String url, Night night) {

    /** 야경 운영 정보 */
    public record Night(String kind, String hours, String fee, String closed, String url) {
    }

    public static final String REQUIRED = "REQUIRED";
    public static final String RECOMMENDED = "RECOMMENDED";
    public static final String SOMETIMES = "SOMETIMES";
    public static final String NONE = "NONE";

    /**
     * 공식 정보가 없어도 예약이 꼭 필요한 곳 (이름 → 안내). 데이터에 없는 유명한 곳만 직접 적는다
     */
    static final Map<String, String> KNOWN_RESERVATIONS = Map.of(
            "三鷹の森ジブリ美術館", "필수 (날짜·시간 지정 예매만 가능, 현장 판매 없음)",
            "桂離宮", "필수 (궁내청 사전 신청, 남은 자리는 당일 선착순)",
            "修学院離宮", "필수 (궁내청 사전 신청, 남은 자리는 당일 선착순)",
            "チームラボ プラネッツ", "권장 (날짜·시간 지정 예매, 매진이 잦음)",
            "teamLab Borderless Museum", "권장 (날짜·시간 지정 예매, 매진이 잦음)");

    /** 관광지 → 운영 정보 (아무 정보도 없으면 null) */
    public static VisitInfo of(Attraction a) {
        if (a == null) return null;
        OfficialInfo o = a.getOfficialInfo();
        String reservation = text(o == null ? null : o.getReservation());
        if (reservation == null) reservation = KNOWN_RESERVATIONS.get(a.getName());
        String hours = text(o == null ? null : o.getHours());
        if (hours == null) hours = koreanHours(a.getOpeningHours());
        String closed = text(o == null ? null : o.getClosedDays());
        if (closed == null) closed = koreanDays(SeasonalClosures.weeklyClosed(a));
        String fee = text(o == null ? null : o.getFee());
        if (fee == null) fee = "no".equalsIgnoreCase(a.getFee()) ? "무료" : "yes".equalsIgnoreCase(a.getFee()) ? "유료" : null;
        String url = text(o == null ? null : o.getUrl());
        if (url == null) url = text(a.getWebsite());
        Night night = null;
        NightInfo n = a.getNightInfo();
        if (a.isNightView() && n != null) {
            night = new Night(n.getKind(), n.getHours(), n.getFee(), n.getClosed(), n.getUrl());
        }
        String status = text(o == null ? null : o.getStatus());
        if (status == null && hours == null && closed == null && fee == null && reservation == null && url == null && night == null) {
            return null;
        }
        return new VisitInfo(status, hours, closed, fee, reservation, level(reservation), url, night);
    }

    /** 예약 안내 → 단계 */
    static String level(String reservation) {
        if (reservation == null) return null;
        String r = reservation.strip();
        if (r.startsWith("필수")) return REQUIRED;
        if (r.startsWith("권장")) return RECOMMENDED;
        if (r.contains("예약") || r.contains("예매")) return SOMETIMES;   // 평소 불필요, 특별전 예약 / 단, 참관 투어는 예약 필수
        if (r.startsWith("불필요")) return NONE;
        return null;
    }

    private static final List<String> OSM_DAYS = List.of("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su");
    private static final List<String> KO_DAYS = List.of("월", "화", "수", "목", "금", "토", "일");
    private static final List<String> MONTHS = List.of("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec");

    /** OSM "Mo off; Tu-Su 09:30-17:00" → "월 휴관; 화-일 09:30-17:00" (보여 주기용으로 글자만 바꾼다) */
    static String koreanHours(String osm) {
        if (osm == null || osm.isBlank()) return null;
        String s = osm.strip();
        for (int i = 0; i < 7; i++) s = s.replaceAll("\\b" + OSM_DAYS.get(i) + "\\b", KO_DAYS.get(i));
        for (int i = 0; i < 12; i++) s = s.replaceAll("\\b" + MONTHS.get(i) + "\\s?", (i + 1) + "월 ");
        return s.replaceAll("\\bPH\\b", "공휴일").replaceAll("\\b(off|closed)\\b", "휴관")
                .replace("24/7", "24시간").replaceAll("\\s+", " ");
    }

    /** {월, 화} → "월요일, 화요일" (없으면 null) */
    static String koreanDays(Set<DayOfWeek> days) {
        if (days == null || days.isEmpty()) return null;
        return days.stream().sorted().map(d -> KO_DAYS.get(d.getValue() - 1) + "요일").collect(Collectors.joining(", "));
    }

    private static String text(String v) {
        return v == null || v.isBlank() ? null : v.strip();
    }
}

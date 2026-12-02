package com.example.japantravelplanner.trip.region;

import java.util.Arrays;
import java.util.Optional;

/**
 * 숙소를 옮기는 날 전용 도시 간 이동 (11-26 사용자 결정, 11-29 값 확인). 당일치기 경로(DayTripRoute)에 없는 짝만 둔다.
 * 같은 권역 4개 + 이웃 권역 7개. 신칸센은 자유석 기준 (구글 지도 값은 지정석 + 성수기 200엔이라 조금 비싸다).
 * 하코네 ↔ 가와구치코는 대중교통으로 신주쿠를 거쳐 3시간 30분이 넘어 넣지 않는다 (11-29, 옮기는 날 관광이 거의 없어짐).
 * 값 출처: claude/도시별_교통비_조사.md 4-4장 (사용자 구글 지도 캡처 11-29 + 에키탄·안내 사이트).
 */
public enum MoveRoute {

    YOKOHAMA_HAKONE(City.YOKOHAMA, new DayTripRoute.Station("요코하마역", 35.4658, 139.6223),
            City.HAKONE, new DayTripRoute.Station("하코네유모토역", 35.2326, 139.1060), 70, 1400,
            "JR 도카이도선 + 하코네 등산철도 (오다와라 환승)", true),
    // 12-02 확인 (에키탄, 사용자 캡처): 한신 본선 420 + 긴테쓰 나라선 680 = 1,100엔, 쾌속급행 직통 갈아타기 없음 1시간 18분(+기다림 → 80분)
    KOBE_NARA(City.KOBE, new DayTripRoute.Station("고베산노미야역", 34.6923, 135.1955),
            City.NARA, new DayTripRoute.Station("긴테쓰나라역", 34.6843, 135.8279), 80, 1100,
            "한신·긴테쓰 쾌속급행 (직통)", true),
    NAGOYA_KANAZAWA(City.NAGOYA, new DayTripRoute.Station("나고야역", 35.1709, 136.8815),
            City.KANAZAWA, new DayTripRoute.Station("가나자와역", 36.5781, 136.6480), 211, 7680,
            "JR 특급 + 호쿠리쿠 신칸센 (쓰루가 환승)", true),
    KANAZAWA_TAKAYAMA(City.KANAZAWA, new DayTripRoute.Station("가나자와역 서쪽 출구", 36.5781, 136.6470),
            City.TAKAYAMA, new DayTripRoute.Station("다카야마 노히 버스센터", 36.1412, 137.2508), 135, 4400,
            "고속버스 (시라카와고 경유, 예약)", true),
    OSAKA_NAGOYA(City.OSAKA, new DayTripRoute.Station("신오사카역", 34.7334, 135.5002),
            City.NAGOYA, new DayTripRoute.Station("나고야역", 35.1709, 136.8815), 50, 5940, "도카이도 신칸센 (자유석)", true),
    KYOTO_NAGOYA(City.KYOTO, new DayTripRoute.Station("교토역", 34.9858, 135.7588),
            City.NAGOYA, new DayTripRoute.Station("나고야역", 35.1709, 136.8815), 35, 5170, "도카이도 신칸센 (자유석)", true),
    KYOTO_KANAZAWA(City.KYOTO, new DayTripRoute.Station("교토역", 34.9858, 135.7588),
            City.KANAZAWA, new DayTripRoute.Station("가나자와역", 36.5781, 136.6480), 120, 7720,
            "특급 선더버드 + 호쿠리쿠 신칸센 (쓰루가 환승, 지정석)", true),
    OSAKA_HIROSHIMA(City.OSAKA, new DayTripRoute.Station("신오사카역", 34.7334, 135.5002),
            City.HIROSHIMA, new DayTripRoute.Station("히로시마역", 34.3975, 132.4753), 83, 9890, "산요 신칸센 (자유석)", true),
    KOBE_HIROSHIMA(City.KOBE, new DayTripRoute.Station("신고베역", 34.7068, 135.1955),
            City.HIROSHIMA, new DayTripRoute.Station("히로시마역", 34.3975, 132.4753), 70, 9670, "산요 신칸센 (자유석)", true),
    HIROSHIMA_FUKUOKA(City.HIROSHIMA, new DayTripRoute.Station("히로시마역", 34.3975, 132.4753),
            City.FUKUOKA, new DayTripRoute.Station("하카타역", 33.5897, 130.4207), 62, 8570, "산요 신칸센 (자유석)", true),
    TOKYO_NAGOYA(City.TOKYO, new DayTripRoute.Station("도쿄역", 35.6812, 139.7671),
            City.NAGOYA, new DayTripRoute.Station("나고야역", 35.1709, 136.8815), 100, 10560, "도카이도 신칸센 (자유석)", true);

    private final City a;
    private final DayTripRoute.Station aStation;
    private final City b;
    private final DayTripRoute.Station bStation;
    private final int minutes;
    private final int fareYen;
    private final String label;
    private final boolean verified;

    MoveRoute(City a, DayTripRoute.Station aStation, City b, DayTripRoute.Station bStation, int minutes, int fareYen,
              String label, boolean verified) {
        this.a = a;
        this.aStation = aStation;
        this.b = b;
        this.bStation = bStation;
        this.minutes = minutes;
        this.fareYen = fareYen;
        this.label = label;
        this.verified = verified;
    }

    /**
     * 숙소를 옮길 수 있는 두 도시 사이 이동: 당일치기 경로가 있으면 그것, 없으면 이 표. 같은 도시면 empty (도시 안 이동)
     */
    public static Optional<Leg> between(City from, City to) {
        if (from == null || to == null || from == to) return Optional.empty();
        Optional<DayTripRoute> dayTrip = DayTripRoute.between(from, to);
        if (dayTrip.isPresent()) {
            DayTripRoute r = dayTrip.get();
            return Optional.of(new Leg(r.stationOf(from), r.stationOf(to), r.minutes(), r.fareYen(), r.label(), r.verified()));
        }
        return Arrays.stream(values()).filter(r -> (r.a == from && r.b == to) || (r.a == to && r.b == from)).findFirst()
                .map(r -> new Leg(r.stationOf(from), r.stationOf(to), r.minutes(), r.fareYen(), r.label(), r.verified()));
    }

    /** 지금 값 (관리자 화면에서 고쳤으면 그 값) */
    public int minutes() {
        RouteOverrides.Value o = RouteOverrides.of(this);
        return o != null ? o.minutes() : minutes;
    }

    public int fareYen() {
        RouteOverrides.Value o = RouteOverrides.of(this);
        return o != null ? o.fareYen() : fareYen;
    }

    public String label() {
        RouteOverrides.Value o = RouteOverrides.of(this);
        return o != null ? o.label() : label;
    }

    public boolean verified() {
        RouteOverrides.Value o = RouteOverrides.of(this);
        return o != null ? o.verified() : verified;
    }

    /** 코드에 적힌 값 (관리자 화면의 "원래 값") */
    public int baseMinutes() {
        return minutes;
    }

    public int baseFareYen() {
        return fareYen;
    }

    public String baseLabel() {
        return label;
    }

    public boolean baseVerified() {
        return verified;
    }

    public City cityA() {
        return a;
    }

    public City cityB() {
        return b;
    }

    public DayTripRoute.Station stationA() {
        return aStation;
    }

    public DayTripRoute.Station stationB() {
        return bStation;
    }

    private DayTripRoute.Station stationOf(City city) {
        return city == a ? aStation : bStation;
    }

    /**
     * 한 방향 이동 (출발역 → 도착역)
     * @param minutes 역 ↔ 역 편도(분), fareYen 편도 운임(엔, 1인)
     */
    public record Leg(DayTripRoute.Station from, DayTripRoute.Station to, int minutes, int fareYen, String label,
                      boolean verified) {
    }
}

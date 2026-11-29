package com.example.japantravelplanner.trip.region;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 관리자 화면에서 고친 당일치기·숙소 이동 경로 값 (11-29, route_overrides). 코드의 값 대신 쓴다.
 * 서버를 켤 때 admin.RouteOverrideStore 가 채우고, 고칠 때 같이 바꾼다 (경로 값은 계산 곳곳에서 읽어서 메모리에 둔다).
 */
public final class RouteOverrides {

    /** @param minutes 역 ↔ 역 편도 시간, fareYen 편도 운임(1인) */
    public record Value(int minutes, int fareYen, String label, boolean verified) {
    }

    private static final Map<String, Value> VALUES = new ConcurrentHashMap<>();

    private RouteOverrides() {
    }

    static Value of(DayTripRoute r) {
        return VALUES.get(key("DAY_TRIP", r.name()));
    }

    static Value of(MoveRoute r) {
        return VALUES.get(key("MOVE", r.name()));
    }

    public static void put(String kind, String code, Value value) {
        if (value == null) VALUES.remove(key(kind, code));
        else VALUES.put(key(kind, code), value);
    }

    public static void clear() {
        VALUES.clear();
    }

    private static String key(String kind, String code) {
        return kind + ":" + code;
    }
}

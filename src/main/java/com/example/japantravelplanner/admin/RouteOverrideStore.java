package com.example.japantravelplanner.admin;

import com.example.japantravelplanner.admin.AdminDto.*;
import com.example.japantravelplanner.global.exception.BadRequestException;
import com.example.japantravelplanner.global.exception.NotFoundException;
import com.example.japantravelplanner.trip.region.DayTripRoute;
import com.example.japantravelplanner.trip.region.MoveRoute;
import com.example.japantravelplanner.trip.region.RouteOverrides;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 당일치기·숙소 이동 경로의 시간·운임·확인 여부 고치기 (11-29, 관리자 페이지 3번 일부).
 * 고친 값은 route_overrides 에 두고 서버를 켤 때 RouteOverrides(메모리)로 올린다. 고친 뒤 새로 만드는 일정·교통비부터 반영된다.
 */
@Slf4j
@Service
public class RouteOverrideStore {

    static final String DAY_TRIP = "DAY_TRIP";
    static final String MOVE = "MOVE";

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final AuditLog audit;

    public RouteOverrideStore(JdbcTemplate jdbc, Clock clock, AuditLog audit) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.audit = audit;
        load();
    }

    private record Saved(int minutes, int fareYen, String label, boolean verified, String note, LocalDateTime updatedAt) {
    }

    void load() {
        try {
            RouteOverrides.clear();
            saved().forEach((key, v) -> {
                String[] p = key.split(":");
                if (exists(p[0], p[1])) RouteOverrides.put(p[0], p[1], new RouteOverrides.Value(v.minutes(), v.fareYen(), v.label(), v.verified()));
            });
        } catch (RuntimeException e) {
            log.warn("[Admin] 고친 경로 값을 읽지 못해 코드 값으로: {}", e.getClass().getSimpleName());
        }
    }

    private Map<String, Saved> saved() {
        Map<String, Saved> map = new HashMap<>();
        jdbc.query("SELECT route_kind, route_code, minutes, fare_yen, label, verified, note, updated_at FROM route_overrides",
                rs -> {
                    map.put(rs.getString(1) + ":" + rs.getString(2), new Saved(rs.getInt(3), rs.getInt(4), rs.getString(5),
                            rs.getBoolean(6), rs.getString(7), AdminTime.local(rs.getObject(8, LocalDateTime.class))));
                });
        return map;
    }

    private static boolean exists(String kind, String code) {
        try {
            if (DAY_TRIP.equals(kind)) DayTripRoute.valueOf(code);
            else if (MOVE.equals(kind)) MoveRoute.valueOf(code);
            else return false;
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    @Transactional(readOnly = true)
    public List<Route> list() {
        Map<String, Saved> saved = saved();
        List<Route> routes = new ArrayList<>();
        for (DayTripRoute r : DayTripRoute.values()) routes.add(of(r, saved.get(DAY_TRIP + ":" + r.name())));
        for (MoveRoute r : MoveRoute.values()) routes.add(of(r, saved.get(MOVE + ":" + r.name())));
        return routes;
    }

    private static Route of(DayTripRoute r, Saved s) {
        return new Route(DAY_TRIP, r.name(), r.cityA().name(), r.cityA().label(), r.stationOf(r.cityA()).name(),
                r.cityB().name(), r.cityB().label(), r.stationOf(r.cityB()).name(), r.minutes(), r.fareYen(), r.label(),
                r.verified(), r.baseMinutes(), r.baseFareYen(), r.baseLabel(), r.baseVerified(), s != null,
                s == null ? null : s.note(), s == null ? null : s.updatedAt());
    }

    private static Route of(MoveRoute r, Saved s) {
        return new Route(MOVE, r.name(), r.cityA().name(), r.cityA().label(), r.stationA().name(),
                r.cityB().name(), r.cityB().label(), r.stationB().name(), r.minutes(), r.fareYen(), r.label(),
                r.verified(), r.baseMinutes(), r.baseFareYen(), r.baseLabel(), r.baseVerified(), s != null,
                s == null ? null : s.note(), s == null ? null : s.updatedAt());
    }

    private Route find(String kind, String code) {
        return list().stream().filter(r -> r.kind().equals(kind) && r.code().equals(code)).findFirst()
                .orElseThrow(() -> new NotFoundException("경로를 찾을 수 없어요."));
    }

    /** 미리보기(apply=false) 또는 적용 */
    @Transactional
    public RouteChangeResult change(Long adminId, String kind, String code, RouteChange change) {
        Route before = find(kind, code);
        Route after;
        if (change.resetting()) {
            after = new Route(kind, code, before.cityA(), before.cityALabel(), before.stationA(), before.cityB(),
                    before.cityBLabel(), before.stationB(), before.baseMinutes(), before.baseFareYen(), before.baseLabel(),
                    before.baseVerified(), before.baseMinutes(), before.baseFareYen(), before.baseLabel(),
                    before.baseVerified(), false, null, null);
        } else {
            int minutes = change.minutes() == null ? before.minutes() : change.minutes();
            int fare = change.fareYen() == null ? before.fareYen() : change.fareYen();
            String label = change.label() == null || change.label().isBlank() ? before.label() : change.label().strip();
            boolean verified = change.verified() == null ? before.verified() : change.verified();
            if (minutes < 5 || minutes > 600) throw new BadRequestException("시간은 5분에서 600분 사이로 적어 주세요.");
            if (fare < 0 || fare > 50_000) throw new BadRequestException("운임은 0엔에서 50,000엔 사이로 적어 주세요.");
            if (label.length() > 100) throw new BadRequestException("이름은 100자까지예요.");
            String note = change.note() == null ? before.note() : change.note().strip();
            if (note != null && note.length() > 300) throw new BadRequestException("메모는 300자까지예요.");
            after = new Route(kind, code, before.cityA(), before.cityALabel(), before.stationA(), before.cityB(),
                    before.cityBLabel(), before.stationB(), minutes, fare, label, verified, before.baseMinutes(),
                    before.baseFareYen(), before.baseLabel(), before.baseVerified(), true, note,
                    AdminTime.local(LocalDateTime.now(clock)));
        }
        boolean noop = change.resetting() && !before.overridden();
        if (change.applying() && !noop) {
            if (change.resetting()) {
                jdbc.update("DELETE FROM route_overrides WHERE route_kind = ? AND route_code = ?", kind, code);
            } else {
                jdbc.update("DELETE FROM route_overrides WHERE route_kind = ? AND route_code = ?", kind, code);
                jdbc.update("INSERT INTO route_overrides (route_kind, route_code, minutes, fare_yen, label, verified, note, updated_by, updated_at) "
                                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", kind, code, after.minutes(), after.fareYen(), after.label(),
                        after.verified(), after.note(), adminId, LocalDateTime.now(clock));
            }
            audit.write(adminId, change.resetting() ? "ROUTE_RESET" : "ROUTE_CHANGE", kind + ":" + code, text(before), text(after));
            RouteOverrides.Value value = change.resetting() ? null
                    : new RouteOverrides.Value(after.minutes(), after.fareYen(), after.label(), after.verified());
            afterCommit(() -> RouteOverrides.put(kind, code, value));
        }
        return new RouteChangeResult(before, after, change.applying() && !noop);
    }

    private static String text(Route r) {
        return r.minutes() + "분 " + r.fareYen() + "엔 " + r.label() + (r.verified() ? "" : " (확인 필요)");
    }

    private static void afterCommit(Runnable work) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    work.run();
                }
            });
        } else {
            work.run();
        }
    }
}

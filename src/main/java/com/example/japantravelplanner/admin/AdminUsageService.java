package com.example.japantravelplanner.admin;

import com.example.japantravelplanner.admin.AdminDto.*;
import com.example.japantravelplanner.global.exception.BadRequestException;
import com.example.japantravelplanner.usage.DayBoundary;
import com.example.japantravelplanner.usage.LimitKey;
import com.example.japantravelplanner.usage.PolicySettings;
import com.example.japantravelplanner.usage.UsagePolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 관리자 사용량·비용·상한 (11-29, 관리자 페이지 1번). 사용량 기록 usage_events(UTC) 를 한국 날짜로 묶어 보여 준다.
 * 상한에 닿는 것은 위반이 아니다 (많이 쓰는 사용자) → 넘은 기록(버그)·상한 안에서 비용이 커지는 길·자주 닿는 상한을 본다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AdminUsageService {

    static final int MAX_DAYS = 92;
    static final double NEAR = 0.8;

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final UsagePolicy policy;
    private final PolicySettings settings;

    /** 기간: 비우면 오늘 하루 (한국 날짜) */
    record Range(LocalDate from, LocalDate to, LocalDateTime startUtc, LocalDateTime endUtc) {
    }

    Range range(LocalDate from, LocalDate to) {
        ZoneId zone = zone();
        LocalDate today = DayBoundary.today(clock, zone);
        // 둘 다 비우면 오늘, from 만 있으면 from ~ 오늘, to 만 있으면 그날 하루
        LocalDate f = from != null ? from : to != null ? to : today;
        LocalDate t = to != null ? to : f.isAfter(today) ? f : today;
        if (t.isBefore(f)) throw new BadRequestException("기간을 확인해 주세요. (from 이 to 보다 늦어요)");
        if (ChronoUnit.DAYS.between(f, t) + 1 > MAX_DAYS) throw new BadRequestException("기간은 " + MAX_DAYS + "일까지 볼 수 있어요.");
        ZoneId utc = clock.getZone();
        return new Range(f, t, f.atStartOfDay(zone).withZoneSameInstant(utc).toLocalDateTime(),
                t.plusDays(1).atStartOfDay(zone).withZoneSameInstant(utc).toLocalDateTime());
    }

    private ZoneId zone() {
        return ZoneId.of(policy.getZone());
    }

    /** created_at(UTC) → 한국 날짜 */
    private String localDate() {
        return "(created_at AT TIME ZONE 'UTC' AT TIME ZONE '" + zone().getId().replace("'", "") + "')::date";
    }

    // ===================== 날짜별 =====================

    public DailyUsage daily(LocalDate from, LocalDate to) {
        Range r = range(from, to);
        List<DailyRow> rows = jdbc.query("SELECT " + localDate() + " AS d, kind, count(*) AS calls, coalesce(sum(units),0) AS units, "
                        + "coalesce(sum(cost_usd),0) AS cost FROM usage_events WHERE created_at >= ? AND created_at < ? "
                        + "GROUP BY d, kind ORDER BY d, kind",
                (rs, i) -> new DailyRow(rs.getObject("d", LocalDate.class), rs.getString("kind"), rs.getLong("calls"),
                        rs.getLong("units"), rs.getBigDecimal("cost")), r.startUtc(), r.endUtc());
        Map<LocalDate, long[]> counts = new LinkedHashMap<>();
        Map<LocalDate, BigDecimal> costs = new LinkedHashMap<>();
        for (LocalDate d = r.from(); !d.isAfter(r.to()); d = d.plusDays(1)) {
            counts.put(d, new long[2]);
            costs.put(d, BigDecimal.ZERO);
        }
        BigDecimal total = BigDecimal.ZERO;
        for (DailyRow row : rows) {
            long[] c = counts.computeIfAbsent(row.date(), k -> new long[2]);
            if ("LIMIT_HIT".equals(row.kind())) c[1] += row.calls();
            else c[0] += row.calls();
            costs.merge(row.date(), row.costUsd(), BigDecimal::add);
            total = total.add(row.costUsd());
        }
        List<DayTotal> days = new ArrayList<>();
        counts.forEach((d, c) -> days.add(new DayTotal(d, c[0], costs.getOrDefault(d, BigDecimal.ZERO), c[1])));
        return new DailyUsage(r.from(), r.to(), total, days, rows);
    }

    // ===================== 기능별 =====================

    public List<FeatureRow> features(LocalDate from, LocalDate to) {
        Range r = range(from, to);
        return jdbc.query("SELECT coalesce(feature, '(서버 작업)') AS feature, kind, count(*) AS calls, coalesce(sum(cost_usd),0) AS cost "
                        + "FROM usage_events WHERE created_at >= ? AND created_at < ? AND kind <> 'LIMIT_HIT' "
                        + "GROUP BY 1, kind ORDER BY cost DESC, calls DESC",
                (rs, i) -> new FeatureRow(rs.getString("feature"), rs.getString("kind"), rs.getLong("calls"),
                        rs.getBigDecimal("cost")), r.startUtc(), r.endUtc());
    }

    // ===================== 사용자별 =====================

    public List<UserRow> users(LocalDate from, LocalDate to, int limit) {
        if (limit < 1 || limit > 200) throw new BadRequestException("개수는 1에서 200 사이로 정해 주세요.");
        Range r = range(from, to);
        return jdbc.query("""
                SELECT e.user_id, u.nickname, u.email,
                       (SELECT count(*) FROM trips t WHERE t.user_id = e.user_id) AS trips,
                       count(*) FILTER (WHERE e.kind <> 'LIMIT_HIT') AS calls,
                       coalesce(sum(e.cost_usd) FILTER (WHERE e.kind LIKE 'AI_%'), 0) AS ai,
                       coalesce(sum(e.cost_usd) FILTER (WHERE e.kind LIKE 'GOOGLE_%'), 0) AS google,
                       coalesce(sum(e.cost_usd), 0) AS cost,
                       count(*) FILTER (WHERE e.kind = 'LIMIT_HIT') AS hits
                FROM usage_events e LEFT JOIN users u ON u.id = e.user_id
                WHERE e.created_at >= ? AND e.created_at < ? AND e.user_id IS NOT NULL
                GROUP BY e.user_id, u.nickname, u.email
                ORDER BY cost DESC, calls DESC LIMIT ?
                """, (rs, i) -> new UserRow(rs.getLong("user_id"), rs.getString("nickname"), mask(rs.getString("email")),
                rs.getLong("trips"), rs.getLong("calls"), rs.getBigDecimal("ai"), rs.getBigDecimal("google"),
                rs.getBigDecimal("cost"), rs.getLong("hits")), r.startUtc(), r.endUtc(), limit);
    }

    /** ab***@gmail.com */
    static String mask(String email) {
        if (email == null) return null;
        int at = email.indexOf('@');
        if (at <= 0) return "***";
        String name = email.substring(0, at);
        return name.substring(0, Math.min(2, name.length())) + "***" + email.substring(at);
    }

    // ===================== 상한 =====================

    public LimitReport limits(LocalDate from, LocalDate to) {
        Range r = range(from, to);
        List<LimitHitCount> counts = jdbc.query("SELECT detail, count(*) AS hits, count(DISTINCT user_id) AS users FROM usage_events "
                        + "WHERE kind = 'LIMIT_HIT' AND created_at >= ? AND created_at < ? GROUP BY detail ORDER BY hits DESC",
                (rs, i) -> new LimitHitCount(rs.getString("detail"), labelOf(rs.getString("detail")), rs.getLong("hits"),
                        rs.getLong("users")), r.startUtc(), r.endUtc());
        List<LimitHit> recent = jdbc.query("""
                SELECT e.created_at, e.user_id, u.nickname, e.trip_id, e.feature, e.detail
                FROM usage_events e LEFT JOIN users u ON u.id = e.user_id
                WHERE e.kind = 'LIMIT_HIT' AND e.created_at >= ? AND e.created_at < ?
                ORDER BY e.id DESC LIMIT 100
                """, (rs, i) -> new LimitHit(AdminTime.local(rs.getObject("created_at", LocalDateTime.class)), (Long) rs.getObject("user_id"),
                rs.getString("nickname"), (Long) rs.getObject("trip_id"), rs.getString("feature"), rs.getString("detail")),
                r.startUtc(), r.endUtc());
        return new LimitReport(r.from(), r.to(), today(), counts, recent);
    }

    static String labelOf(String code) {
        try {
            return code == null ? null : LimitKey.valueOf(code).label();
        } catch (IllegalArgumentException e) {
            return code;   // 예전 기록 (문구)
        }
    }

    /** 오늘 상한 대비 사용: 넘은 곳(버그)·다 쓴 곳·80% 넘은 곳. 관리자는 상한이 없어서 뺀다 */
    List<LimitUse> today() {
        List<LimitUse> result = new ArrayList<>();
        LocalDateTime usageStart = DayBoundary.startOfToday(clock, zone(), clock.getZone());
        LocalDateTime entityStart = DayBoundary.startOfTodayForEntities(policy);
        perUser(result, LimitKey.GOOGLE_DETAILS_USER_DAILY, "GOOGLE_DETAILS", usageStart);
        perUser(result, LimitKey.GOOGLE_PHOTO_USER_DAILY, "GOOGLE_PHOTO", usageStart);
        perUser(result, LimitKey.LINK_USER_DAILY, "LINK_LOOKUP", usageStart);
        addRows(result, LimitKey.ITINERARY_TRIP_DAILY, "TRIP", """
                SELECT i.trip_id AS id, t.title AS name, count(*) AS used FROM itineraries i JOIN trips t ON t.id = i.trip_id
                JOIN users u ON u.id = t.user_id
                WHERE i.source = 'GENERATED' AND i.created_at >= ? AND u.role <> 'ADMIN' GROUP BY i.trip_id, t.title HAVING count(*) >= ?
                """, entityStart);
        addRows(result, LimitKey.POSTER_TRIP_DAILY, "TRIP", """
                SELECT p.trip_id AS id, t.title AS name, count(*) AS used FROM trip_posters p JOIN trips t ON t.id = p.trip_id
                JOIN users u ON u.id = t.user_id
                WHERE p.created_at >= ? AND p.status <> 'FAILED' AND u.role <> 'ADMIN' GROUP BY p.trip_id, t.title HAVING count(*) >= ?
                """, entityStart);
        addRows(result, LimitKey.CHAT_USER_HOURLY, "USER", """
                SELECT t.user_id AS id, u.nickname AS name, count(*) AS used FROM chat_messages c JOIN trips t ON t.id = c.trip_id
                JOIN users u ON u.id = t.user_id WHERE c.role = 'USER' AND c.created_at >= ? AND u.role <> 'ADMIN' GROUP BY t.user_id, u.nickname HAVING count(*) >= ?
                """, LocalDateTime.now().minusHours(1));
        result.sort((a, b) -> Integer.compare(rank(a.status()), rank(b.status())));
        return result;
    }

    private void perUser(List<LimitUse> result, LimitKey key, String kind, LocalDateTime start) {
        addRows(result, key, "USER", """
                SELECT e.user_id AS id, u.nickname AS name, count(*) AS used FROM usage_events e LEFT JOIN users u ON u.id = e.user_id
                WHERE e.kind = '""" + kind + "' AND e.created_at >= ? AND e.user_id IS NOT NULL AND coalesce(u.role, 'USER') <> 'ADMIN' GROUP BY e.user_id, u.nickname HAVING count(*) >= ?",
                start);
    }

    private void addRows(List<LimitUse> result, LimitKey key, String scope, String sql, LocalDateTime start) {
        int limit = settings.limit(key);
        if (limit <= 0) return;   // 꺼진 상한
        long near = (long) Math.ceil(limit * NEAR);
        jdbc.query(sql, rs -> {
            long used = rs.getLong("used");
            String status = used > limit ? "OVER" : used == limit ? "AT" : "NEAR";
            result.add(new LimitUse(key, key.label(), scope, rs.getLong("id"), rs.getString("name"), used, limit, status));
        }, start, near);
    }

    private static int rank(String status) {
        return switch (status) {
            case "OVER" -> 0;
            case "AT" -> 1;
            default -> 2;
        };
    }
}

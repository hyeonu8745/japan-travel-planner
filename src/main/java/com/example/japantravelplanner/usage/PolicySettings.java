package com.example.japantravelplanner.usage;

import com.example.japantravelplanner.poster.PosterProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 지금 쓰는 상한 = 관리자가 바꾼 값(admin_settings) → 없으면 application.yaml 값 (11-29).
 * 바꾼 값은 메모리에 두고 읽는다 (서버를 켤 때 한 번 읽고, 바꿀 때 같이 고친다). 서버가 여러 대가 되면 읽기 주기를 넣을 것
 */
@Slf4j
@Component
public class PolicySettings {

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final Map<LimitKey, Integer> defaults = new EnumMap<>(LimitKey.class);
    private final Map<LimitKey, Integer> overrides = new java.util.concurrent.ConcurrentHashMap<>();

    public PolicySettings(JdbcTemplate jdbc, Clock clock, UsagePolicy policy, PosterProperties poster,
                          @Value("${app.itinerary.daily-generation-limit:5}") int generation,
                          @Value("${app.places.link-daily-limit:30}") int link,
                          @Value("${app.security.login.max-failures:5}") int loginFailures) {
        this.jdbc = jdbc;
        this.clock = clock;
        defaults.put(LimitKey.ITINERARY_TRIP_DAILY, generation);
        defaults.put(LimitKey.POSTER_TRIP_DAILY, poster.getDailyLimit());
        defaults.put(LimitKey.LINK_USER_DAILY, link);
        defaults.put(LimitKey.GOOGLE_DETAILS_USER_DAILY, policy.getGoogleDetailsDailyLimit());
        defaults.put(LimitKey.GOOGLE_PHOTO_USER_DAILY, policy.getGooglePhotoDailyLimit());
        defaults.put(LimitKey.CHAT_USER_HOURLY, policy.getChatHourlyLimit());
        defaults.put(LimitKey.LOGIN_LOCK, loginFailures);
        load();
    }

    /** 서버를 켤 때 바꾼 값 읽기 (표가 아직 없으면 기본값만) */
    void load() {
        try {
            jdbc.query("SELECT setting_key, value FROM admin_settings", rs -> {
                try {
                    LimitKey key = LimitKey.valueOf(rs.getString(1));
                    if (key.editable()) overrides.put(key, Integer.parseInt(rs.getString(2)));
                } catch (IllegalArgumentException e) {
                    log.warn("[Policy] 모르는 설정 {}", rs.getString(1));
                }
            });
        } catch (RuntimeException e) {
            log.warn("[Policy] 바꾼 상한을 읽지 못해 기본값으로: {}", e.getClass().getSimpleName());
        }
    }

    /** 지금 상한 */
    public int limit(LimitKey key) {
        Integer v = overrides.get(key);
        return v != null ? v : defaults.getOrDefault(key, 0);
    }

    public int defaultOf(LimitKey key) {
        return defaults.getOrDefault(key, 0);
    }

    public boolean overridden(LimitKey key) {
        return overrides.containsKey(key);
    }

    /** 모든 상한 (화면용 순서) */
    public Map<LimitKey, Integer> all() {
        Map<LimitKey, Integer> result = new LinkedHashMap<>();
        for (LimitKey k : LimitKey.values()) result.put(k, limit(k));
        return result;
    }

    /** 바꾸기 (null 이면 기본값으로 되돌리기). 부르는 쪽 트랜잭션 안에서 저장, 메모리는 저장이 끝난 뒤 바꾼다 */
    public void set(LimitKey key, Integer value, Long adminId) {
        if (value == null) {
            jdbc.update("DELETE FROM admin_settings WHERE setting_key = ?", key.name());
        } else {
            int n = jdbc.update("UPDATE admin_settings SET value = ?, updated_by = ?, updated_at = ? WHERE setting_key = ?",
                    String.valueOf(value), adminId, LocalDateTime.now(clock), key.name());
            if (n == 0) {
                jdbc.update("INSERT INTO admin_settings (setting_key, value, updated_by, updated_at) VALUES (?, ?, ?, ?)",
                        key.name(), String.valueOf(value), adminId, LocalDateTime.now(clock));
            }
        }
        afterCommit(() -> {
            if (value == null) overrides.remove(key);
            else overrides.put(key, value);
        });
    }

    private static void afterCommit(Runnable work) {
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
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

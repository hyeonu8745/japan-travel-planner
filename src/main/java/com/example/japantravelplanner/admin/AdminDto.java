package com.example.japantravelplanner.admin;

import com.example.japantravelplanner.usage.LimitKey;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** 관리자 API 응답·요청 (11-29) */
public final class AdminDto {

    private AdminDto() {
    }

    public record Me(Long userId, String nickname, boolean admin) {
    }

    // ===================== 사용량·비용 =====================

    /** 하루·종류별 (날짜는 한국 시간) */
    public record DailyRow(LocalDate date, String kind, long calls, long units, BigDecimal costUsd) {
    }

    /** 기간 요약: 하루별 합계 + 하루·종류별 */
    public record DailyUsage(LocalDate from, LocalDate to, BigDecimal totalCostUsd, List<DayTotal> days,
                             List<DailyRow> rows) {
    }

    public record DayTotal(LocalDate date, long calls, BigDecimal costUsd, long limitHits) {
    }

    /** 기능(컨트롤러.메서드)·종류별 */
    public record FeatureRow(String feature, String kind, long calls, BigDecimal costUsd) {
    }

    /**
     * 사용자별 (비용 많은 순). 이메일은 가려서 (ab***@gmail.com)
     * @param trips 그 사용자의 여행 수 (여행마다 세는 상한을 여행 여러 개로 늘리는지 보기)
     */
    public record UserRow(Long userId, String nickname, String email, long trips, long calls, BigDecimal aiCostUsd,
                          BigDecimal googleCostUsd, BigDecimal costUsd, long limitHits) {
    }

    // ===================== 상한 =====================

    /**
     * 오늘(또는 지난 1시간) 상한 대비 사용
     * @param scope  USER · TRIP
     * @param status OVER 넘음(버그) · AT 다 씀 · NEAR 80% 넘음
     */
    public record LimitUse(LimitKey key, String label, String scope, Long id, String name, long used, int limit,
                           String status) {
    }

    /** 고친 기록 하나 (시각은 한국 시간) */
    public record AuditRow(Long id, Long adminId, String adminName, String action, String target, String before,
                           String after, LocalDateTime createdAt) {
    }

    /** 상한 걸림 하나 (시각은 한국 시간) */
    public record LimitHit(LocalDateTime at, Long userId, String nickname, Long tripId, String feature, String key) {
    }

    /** 상한별 걸린 횟수와 걸린 사람 수 */
    public record LimitHitCount(String key, String label, long hits, long users) {
    }

    public record LimitReport(LocalDate from, LocalDate to, List<LimitUse> today, List<LimitHitCount> counts,
                              List<LimitHit> recent) {
    }

    // ===================== 정책 =====================

    public record LimitSetting(LimitKey key, String label, int value, int defaultValue, boolean overridden,
                               boolean editable, int min, int max) {
    }

    public record Policy(String zone, List<LimitSetting> limits, java.util.Map<String, Double> prices,
                         java.util.Map<String, double[]> aiPrices) {
    }

    /** @param value null 이면 기본값으로 되돌리기, apply 가 true 가 아니면 미리보기만 */
    public record LimitChange(Integer value, Boolean apply) {
        public boolean applying() {
            return Boolean.TRUE.equals(apply);
        }
    }

    /**
     * 바꾸기 미리보기·결과
     * @param affectedToday 새 값이면 오늘 이미 다 쓴(막히는) 사용자·여행 수
     */
    public record LimitChangeResult(LimitKey key, int before, int after, long affectedToday, boolean applied) {
    }

    // ===================== 교통 경로 =====================

    /**
     * @param kind DAY_TRIP 당일치기 · MOVE 숙소 이동 (당일치기 경로는 숙소 이동에도 쓰인다)
     */
    public record Route(String kind, String code, String cityA, String cityALabel, String stationA, String cityB,
                        String cityBLabel, String stationB, int minutes, int fareYen, String label, boolean verified,
                        int baseMinutes, int baseFareYen, String baseLabel, boolean baseVerified, boolean overridden,
                        String note, LocalDateTime updatedAt) {
    }

    /** @param reset true 면 코드 값으로 되돌리기 (나머지 무시) */
    public record RouteChange(Integer minutes, Integer fareYen, String label, Boolean verified, String note,
                              Boolean reset, Boolean apply) {
        public boolean resetting() {
            return Boolean.TRUE.equals(reset);
        }

        public boolean applying() {
            return Boolean.TRUE.equals(apply);
        }
    }

    public record RouteChangeResult(Route before, Route after, boolean applied) {
    }

    // ===================== 꼭 가는 곳 =====================

    public record AttractionRow(Long id, String name, String nameKo, String city, String cityLabel, String kind,
                                boolean mustSee, Integer popularity, Double rating, Integer reviewCount, String photo) {
    }

    public record MustSeeChange(Boolean mustSee, Boolean apply) {
        public boolean applying() {
            return Boolean.TRUE.equals(apply);
        }
    }

    /** @param cityMustSeeBefore·After 그 도시의 꼭 가는 곳 수 */
    public record MustSeeChangeResult(AttractionRow attraction, boolean before, boolean after, long cityMustSeeBefore,
                                      long cityMustSeeAfter, boolean applied) {
    }
}

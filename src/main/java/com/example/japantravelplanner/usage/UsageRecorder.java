package com.example.japantravelplanner.usage;

import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collection;

/**
 * 사용량 기록 (usage_events, V15). 기능이 실패해도(되돌려져도) 이미 쓴 비용은 남게 따로 트랜잭션.
 * 기록이 실패해도 기능은 그대로 간다 (로그만).
 */
@Slf4j
@Component
public class UsageRecorder {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate own;
    private final UsagePolicy policy;
    private final Clock clock;

    public UsageRecorder(JdbcTemplate jdbc, PlatformTransactionManager transactionManager, UsagePolicy policy, Clock clock) {
        this.jdbc = jdbc;
        this.own = new TransactionTemplate(transactionManager);
        this.own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.policy = policy;
        this.clock = clock;
    }

    /** AI 글 호출 (토큰으로 비용) */
    public void ai(String model, Integer inputTokens, Integer outputTokens) {
        insert(UsageKind.AI_TEXT, model, 1, inputTokens, outputTokens, policy.aiCost(model, inputTokens, outputTokens));
    }

    /** 1건 단가 호출 */
    public void call(UsageKind kind) {
        call(kind, null);
    }

    public void call(UsageKind kind, String detail) {
        call(kind, detail, 1);
    }

    /** units 건 (Routes 행렬 칸 수 등) */
    public void call(UsageKind kind, String detail, int units) {
        insert(kind, detail, units, null, null, policy.price(kind) * units);
    }

    /** 정해진 사용자로 0원짜리 표시 남기기 (링크 찾기 횟수 등) */
    public void markFor(Long userId, UsageKind kind) {
        UsageContext c = UsageContext.current();
        UsageContext.with(new UsageContext(userId, c.tripId(), c.feature()), () -> {
            insert(kind, null, 1, null, null, 0);
            return null;
        });
    }

    /** 상한에 걸림 (429). detail = 상한 이름 (LimitKey), 없으면 문구 */
    public void limitHit(String code) {
        insert(UsageKind.LIMIT_HIT, cut(code, 60), 1, null, null, 0);
    }

    /** 이 사용자가 오늘(정책 시간대) 이 종류를 몇 번 썼는지 */
    public long countToday(Long userId, Collection<UsageKind> kinds) {
        if (userId == null || kinds.isEmpty()) return 0;
        LocalDateTime start = DayBoundary.startOfToday(clock, ZoneId.of(policy.getZone()), clock.getZone());
        String in = String.join(",", kinds.stream().map(k -> "'" + k.name() + "'").toList());
        Long n = jdbc.queryForObject("SELECT count(*) FROM usage_events WHERE user_id = ? AND kind IN (" + in
                + ") AND created_at >= ?", Long.class, userId, start);
        return n == null ? 0 : n;
    }

    private void insert(UsageKind kind, String detail, int units, Integer in, Integer out, double cost) {
        if (!policy.isRecordUsage()) return;
        UsageContext c = UsageContext.current();
        try {
            own.executeWithoutResult(s -> jdbc.update("""
                    INSERT INTO usage_events (user_id, trip_id, feature, kind, detail, units, input_tokens, output_tokens, cost_usd, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, c.userId(), c.tripId(), cut(c.feature(), 80), kind.name(), cut(detail, 60), units, in, out, cost,
                    LocalDateTime.now(clock)));
        } catch (RuntimeException e) {
            log.warn("[Usage] 기록 실패 kind={} : {}", kind, e.getClass().getSimpleName());
        }
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }
}

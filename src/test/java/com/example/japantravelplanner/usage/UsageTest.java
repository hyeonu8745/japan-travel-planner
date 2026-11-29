package com.example.japantravelplanner.usage;

import com.example.japantravelplanner.global.exception.TooManyRequestsException;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.web.servlet.HandlerMapping;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 사용량 기록·비용·하루 상한 (11-29 비용 정책) */
class UsageTest {

    // 2026-11-29 16:30 UTC = 11-30 01:30 서울 → 서울 기준 오늘은 11-30 00:00 (= 11-29 15:00 UTC) 부터
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-29T16:30:00Z"), ZoneOffset.UTC);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
    private final UsagePolicy policy = policy();
    private final UsageRecorder recorder;

    UsageTest() {
        when(tx.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        recorder = new UsageRecorder(jdbc, tx, policy, clock);
    }

    private static UsagePolicy policy() {
        UsagePolicy p = new UsagePolicy();
        UsagePolicy.TokenPrice mini = new UsagePolicy.TokenPrice();
        mini.setInput(0.15);
        mini.setOutput(0.60);
        p.getAiPrices().put("gpt-4o-mini", mini);
        p.getPrices().put("GOOGLE_DETAILS", 0.025);
        p.getPrices().put("GOOGLE_ROUTES", 0.005);
        p.setGoogleDetailsDailyLimit(2);
        return p;
    }

    @AfterEach
    void clear() {
        UsageContext.clear();
    }

    @Test
    void 비용은_AI는_토큰으로_나머지는_건수로() {
        assertThat(policy.aiCost("gpt-4o-mini", 1_000_000, 500_000)).isEqualTo(0.45);
        assertThat(policy.aiCost("모르는-모델", 1000, 1000)).isZero();
        assertThat(policy.price(UsageKind.GOOGLE_DETAILS)).isEqualTo(0.025);
        assertThat(policy.price(UsageKind.GOOGLE_PHOTO)).isZero();
    }

    @Test
    void 지금_요청의_사용자_여행_기능으로_기록한다() {
        UsageContext.set(new UsageContext(7L, 5L, "RestaurantController.details"));

        recorder.call(UsageKind.GOOGLE_ROUTES, "WALK", 6);

        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(contains("INSERT INTO usage_events"), args.capture());
        assertThat(args.getValue()).containsExactly(7L, 5L, "RestaurantController.details", "GOOGLE_ROUTES", "WALK", 6,
                null, null, 0.03, LocalDateTime.of(2026, 11, 29, 16, 30));
    }

    @Test
    void 기록이_실패해도_기능은_그대로_간다() {
        when(jdbc.update(anyString(), any(Object[].class))).thenThrow(new RuntimeException("db"));
        recorder.ai("gpt-4o-mini", 100, 50);   // 예외가 나지 않는다
        policy.setRecordUsage(false);
        recorder.call(UsageKind.GOOGLE_PHOTO);
        verify(jdbc, times(1)).update(anyString(), any(Object[].class));
    }

    @Test
    void 다른_스레드로_넘겨도_같은_사용자로_기록된다() throws Exception {
        UsageContext.set(new UsageContext(7L, null, "f"));
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Long seen = pool.submit(UsageContext.callable(() -> UsageContext.current().userId())).get();
            Long bare = pool.submit(() -> UsageContext.current().userId()).get();
            assertThat(seen).isEqualTo(7L);
            assertThat(bare).isNull();
        }
    }

    @Test
    void 오늘은_정책_시간대_자정부터_센다() {
        when(jdbc.queryForObject(anyString(), eq(Long.class), any(), any())).thenReturn(3L);

        assertThat(recorder.countToday(7L, List.of(UsageKind.GOOGLE_DETAILS))).isEqualTo(3);

        verify(jdbc).queryForObject(contains("kind IN ('GOOGLE_DETAILS')"), eq(Long.class), eq(7L),
                eq(LocalDateTime.of(2026, 11, 29, 15, 0)));
        assertThat(recorder.countToday(null, List.of(UsageKind.GOOGLE_DETAILS))).isZero();
    }

    @Test
    void 하루_상한을_넘으면_429_로그인_안_했거나_0이면_세지_않는다() {
        UsageLimits limits = new UsageLimits(recorder, policy);
        when(jdbc.queryForObject(anyString(), eq(Long.class), any(), any())).thenReturn(1L, 2L);
        UsageContext.set(new UsageContext(7L, null, "f"));

        limits.checkGoogleDetails();   // 1 < 2
        assertThatThrownBy(limits::checkGoogleDetails).isInstanceOf(TooManyRequestsException.class)
                .hasMessageContaining("장소 상세");

        UsageContext.set(new UsageContext(null, null, "f"));
        limits.checkGoogleDetails();
        policy.setGoogleDetailsDailyLimit(0);
        UsageContext.set(new UsageContext(7L, null, "f"));
        limits.checkGoogleDetails();
        verify(jdbc, times(2)).queryForObject(anyString(), eq(Long.class), any(), any());
    }

    @Test
    void 주소의_여행_id를_읽는다() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE)).thenReturn(Map.of("tripId", "12"));
        assertThat(UsageInterceptor.tripId(request)).isEqualTo(12L);
        when(request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE)).thenReturn(Map.of("tripId", "x"));
        assertThat(UsageInterceptor.tripId(request)).isNull();
    }

    @Test
    void 하루_시작은_한국_자정이고_저장_시간대로_바꿔_준다() {
        // 11-29 16:30 UTC = 11-30 01:30 서울
        assertThat(DayBoundary.startOfToday(clock, DayBoundary.DEFAULT_ZONE, ZoneOffset.UTC))
                .isEqualTo(LocalDateTime.of(2026, 11, 29, 15, 0));
        assertThat(DayBoundary.startOfToday(clock, DayBoundary.DEFAULT_ZONE, DayBoundary.DEFAULT_ZONE))
                .isEqualTo(LocalDateTime.of(2026, 11, 30, 0, 0));
        assertThat(DayBoundary.today(clock, DayBoundary.DEFAULT_ZONE)).isEqualTo(java.time.LocalDate.of(2026, 11, 30));
    }

    @Test
    void 링크_상한은_사용량_기록으로_센다() {
        var quota = new com.example.japantravelplanner.place.LinkQuota(2, clock);
        quota.setRecorder(recorder);
        when(jdbc.queryForObject(anyString(), eq(Long.class), any(), any())).thenReturn(1L, 2L);

        quota.use(7L);   // 1 < 2 → 쓰고 표시
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(contains("INSERT INTO usage_events"), args.capture());
        assertThat(args.getValue()[0]).isEqualTo(7L);
        assertThat(args.getValue()[3]).isEqualTo("LINK_LOOKUP");

        assertThatThrownBy(() -> quota.use(7L)).isInstanceOf(TooManyRequestsException.class).hasMessageContaining("2번");
    }

    @Test
    void 기록이_없으면_링크_상한은_메모리로_한국_날짜마다() {
        var quota = new com.example.japantravelplanner.place.LinkQuota(1, clock);
        quota.use(7L);
        quota.use(8L);   // 사용자마다 따로
        assertThatThrownBy(() -> quota.use(7L)).isInstanceOf(TooManyRequestsException.class);
    }
}

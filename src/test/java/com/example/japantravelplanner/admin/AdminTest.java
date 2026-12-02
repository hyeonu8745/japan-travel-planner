package com.example.japantravelplanner.admin;

import com.example.japantravelplanner.admin.AdminDto.*;
import com.example.japantravelplanner.global.exception.BadRequestException;
import com.example.japantravelplanner.poster.PosterProperties;
import com.example.japantravelplanner.trip.region.City;
import com.example.japantravelplanner.trip.region.DayTripRoute;
import com.example.japantravelplanner.trip.region.MoveRoute;
import com.example.japantravelplanner.trip.region.RouteOverrides;
import com.example.japantravelplanner.usage.LimitKey;
import com.example.japantravelplanner.usage.PolicySettings;
import com.example.japantravelplanner.usage.UsagePolicy;
import com.example.japantravelplanner.user.entity.User;
import com.example.japantravelplanner.user.entity.UserRole;
import com.example.japantravelplanner.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 관리자 페이지 (11-29): 권한, 상한 바꾸기, 경로 값 덮어쓰기, 기간 */
class AdminTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-11-29T16:30:00Z"), ZoneOffset.UTC);   // 서울 11-30 01:30
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

    @AfterEach
    void clear() {
        RouteOverrides.clear();
    }

    private PolicySettings settings() {
        UsagePolicy policy = new UsagePolicy();
        PosterProperties poster = new PosterProperties();
        return new PolicySettings(jdbc, clock, policy, poster, 5, 30, 5);
    }

    @Test
    void 관리자만_통과하고_권한은_요청마다_DB에서_본다() {
        UserRepository users = mock(UserRepository.class);
        User admin = User.builder().id(1L).email("a@x.com").password("p").nickname("관리자").role(UserRole.ADMIN).build();
        User user = User.builder().id(2L).email("b@x.com").password("p").nickname("손님").build();
        when(users.findById(1L)).thenReturn(Optional.of(admin));
        when(users.findById(2L)).thenReturn(Optional.of(user));
        AdminAccess access = new AdminAccess(users);

        assertThat(access.isAdmin(new UsernamePasswordAuthenticationToken(1L, null, List.of()))).isTrue();
        assertThat(access.isAdmin(new UsernamePasswordAuthenticationToken(2L, null, List.of()))).isFalse();
        assertThat(access.isAdmin(null)).isFalse();
        assertThat(user.getRole()).isEqualTo(UserRole.USER);   // 가입 기본값
    }

    @Test
    void 상한은_바꾼_값이_있으면_그것_없으면_설정값() {
        doAnswer(inv -> {
            RowCallbackHandler h = inv.getArgument(1);
            java.sql.ResultSet rs = mock(java.sql.ResultSet.class);
            when(rs.getString(1)).thenReturn("ITINERARY_TRIP_DAILY");
            when(rs.getString(2)).thenReturn("8");
            h.processRow(rs);
            return null;
        }).when(jdbc).query(startsWith("SELECT setting_key"), any(RowCallbackHandler.class));
        PolicySettings s = settings();

        assertThat(s.limit(LimitKey.ITINERARY_TRIP_DAILY)).isEqualTo(8);
        assertThat(s.overridden(LimitKey.ITINERARY_TRIP_DAILY)).isTrue();
        assertThat(s.defaultOf(LimitKey.ITINERARY_TRIP_DAILY)).isEqualTo(5);
        assertThat(s.limit(LimitKey.GOOGLE_DETAILS_USER_DAILY)).isEqualTo(60);
        assertThat(s.limit(LimitKey.POSTER_TRIP_DAILY)).isEqualTo(new PosterProperties().getDailyLimit());

        s.set(LimitKey.ITINERARY_TRIP_DAILY, null, 1L);   // 트랜잭션 밖이면 바로 메모리에
        assertThat(s.limit(LimitKey.ITINERARY_TRIP_DAILY)).isEqualTo(5);
        verify(jdbc).update(startsWith("DELETE FROM admin_settings"), eq("ITINERARY_TRIP_DAILY"));
    }

    @Test
    void 상한_바꾸기는_미리보기에서는_저장하지_않고_적용하면_기록을_남긴다() {
        PolicySettings s = settings();
        AdminUsageService usage = mock(AdminUsageService.class);
        when(usage.today()).thenReturn(List.of(
                new LimitUse(LimitKey.GOOGLE_DETAILS_USER_DAILY, "", "USER", 7L, "a", 45, 60, "NEAR"),
                new LimitUse(LimitKey.GOOGLE_DETAILS_USER_DAILY, "", "USER", 8L, "b", 30, 60, "NEAR")));
        AuditLog audit = mock(AuditLog.class);
        AdminPolicyService service = new AdminPolicyService(s, new UsagePolicy(), usage, audit);

        LimitChangeResult preview = service.change(1L, LimitKey.GOOGLE_DETAILS_USER_DAILY, new LimitChange(40, false));
        assertThat(preview.before()).isEqualTo(60);
        assertThat(preview.after()).isEqualTo(40);
        assertThat(preview.affectedToday()).isEqualTo(1);   // 45번 쓴 사람은 바로 막힌다
        assertThat(preview.applied()).isFalse();
        verifyNoInteractions(audit);
        assertThat(s.limit(LimitKey.GOOGLE_DETAILS_USER_DAILY)).isEqualTo(60);

        LimitChangeResult applied = service.change(1L, LimitKey.GOOGLE_DETAILS_USER_DAILY, new LimitChange(40, true));
        assertThat(applied.applied()).isTrue();
        assertThat(s.limit(LimitKey.GOOGLE_DETAILS_USER_DAILY)).isEqualTo(40);
        verify(audit).write(1L, "LIMIT_CHANGE", "GOOGLE_DETAILS_USER_DAILY", "60", "40");

        assertThatThrownBy(() -> service.change(1L, LimitKey.ITINERARY_TRIP_DAILY, new LimitChange(0, true)))
                .isInstanceOf(BadRequestException.class);   // 일정 생성은 끌 수 없다
        assertThatThrownBy(() -> service.change(1L, LimitKey.LOGIN_LOCK, new LimitChange(9, true)))
                .hasMessageContaining("바꿀 수 없어요");
    }

    @Test
    void 고친_경로_값은_계산_곳곳에서_바로_쓰이고_되돌리면_코드_값() {
        assertThat(DayTripRoute.OSAKA_KYOTO.minutes()).isEqualTo(28);
        RouteOverrides.put("DAY_TRIP", "OSAKA_KYOTO", new RouteOverrides.Value(30, 600, "JR 신쾌속", true));
        RouteOverrides.put("MOVE", "KOBE_NARA", new RouteOverrides.Value(75, 1100, "한신·긴테쓰 쾌속급행", true));

        assertThat(DayTripRoute.OSAKA_KYOTO.minutes()).isEqualTo(30);
        assertThat(DayTripRoute.OSAKA_KYOTO.fareYen()).isEqualTo(600);
        assertThat(DayTripRoute.OSAKA_KYOTO.baseMinutes()).isEqualTo(28);
        assertThat(MoveRoute.between(City.OSAKA, City.KYOTO).orElseThrow().fareYen()).isEqualTo(600);   // 숙소 이동도 같은 값
        MoveRoute.Leg kobeNara = MoveRoute.between(City.KOBE, City.NARA).orElseThrow();
        assertThat(kobeNara.minutes()).isEqualTo(75);
        assertThat(kobeNara.verified()).isTrue();

        RouteOverrides.put("DAY_TRIP", "OSAKA_KYOTO", null);
        assertThat(DayTripRoute.OSAKA_KYOTO.fareYen()).isEqualTo(580);
    }

    @Test
    void 경로_고치기는_범위를_검사하고_미리보기는_저장하지_않는다() {
        // 저장된 고친 값 없음 (가짜 jdbc 는 아무 줄도 돌려주지 않는다)
        AuditLog audit = mock(AuditLog.class);
        RouteOverrideStore store = new RouteOverrideStore(jdbc, clock, audit);

        RouteChangeResult preview = store.change(1L, "MOVE", "KOBE_NARA",
                new RouteChange(75, 1100, null, true, "에키탄 확인", false, false));
        assertThat(preview.before().verified()).isTrue();   // 12-02 코드 값도 확인됨 (1,100엔)
        assertThat(preview.before().fareYen()).isEqualTo(1100);
        assertThat(preview.after().verified()).isTrue();
        assertThat(preview.after().minutes()).isEqualTo(75);
        assertThat(preview.after().label()).isEqualTo(preview.before().label());
        assertThat(preview.applied()).isFalse();
        verify(jdbc, never()).update(startsWith("INSERT INTO route_overrides"), any(Object[].class));
        assertThat(MoveRoute.between(City.KOBE, City.NARA).orElseThrow().minutes()).isEqualTo(80);

        store.change(1L, "MOVE", "KOBE_NARA", new RouteChange(75, 1100, null, true, "에키탄 확인", false, true));
        verify(jdbc).update(startsWith("INSERT INTO route_overrides"), any(Object[].class));
        verify(audit).write(eq(1L), eq("ROUTE_CHANGE"), eq("MOVE:KOBE_NARA"), anyString(), anyString());
        assertThat(MoveRoute.between(City.KOBE, City.NARA).orElseThrow().minutes()).isEqualTo(75);

        assertThatThrownBy(() -> store.change(1L, "MOVE", "KOBE_NARA", new RouteChange(1, null, null, null, null, false, false)))
                .hasMessageContaining("5분에서 600분");
        assertThatThrownBy(() -> store.change(1L, "MOVE", "NOPE", new RouteChange(null, null, null, null, null, true, false)))
                .hasMessageContaining("찾을 수 없어요");
    }

    @Test
    void 기간은_한국_날짜이고_92일까지() {
        UsagePolicy policy = new UsagePolicy();
        AdminUsageService service = new AdminUsageService(jdbc, clock, policy, settings());

        AdminUsageService.Range today = service.range(null, null);
        assertThat(today.from()).isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(today.startUtc()).isEqualTo(LocalDateTime.of(2026, 11, 29, 15, 0));
        assertThat(today.endUtc()).isEqualTo(LocalDateTime.of(2026, 11, 30, 15, 0));
        assertThat(service.range(LocalDate.of(2026, 11, 1), null).to()).isEqualTo(LocalDate.of(2026, 11, 30));
        assertThatThrownBy(() -> service.range(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 11, 30))).hasMessageContaining("92일");
        assertThatThrownBy(() -> service.range(LocalDate.of(2026, 11, 30), LocalDate.of(2026, 11, 1))).hasMessageContaining("기간");
        assertThat(AdminUsageService.mask("qodlz@gmail.com")).isEqualTo("qo***@gmail.com");
        assertThat(AdminUsageService.labelOf("LINK_USER_DAILY")).startsWith("링크");
        assertThat(AdminUsageService.labelOf("예전 문구")).isEqualTo("예전 문구");
    }

    @Test
    void 관리자는_상한을_받지_않고_권한은_1분_기억한다() {
        UserRepository users = mock(UserRepository.class);
        User admin = User.builder().id(1L).email("a@x.com").password("p").nickname("관리자").role(UserRole.ADMIN).build();
        when(users.findById(1L)).thenReturn(Optional.of(admin));
        when(users.findById(2L)).thenReturn(Optional.empty());
        var exemption = new com.example.japantravelplanner.usage.LimitExemption(users, clock);

        assertThat(exemption.isExempt(1L)).isTrue();
        assertThat(exemption.isExempt(1L)).isTrue();
        assertThat(exemption.isExempt(2L)).isFalse();
        assertThat(exemption.isExempt(null)).isFalse();
        verify(users, times(1)).findById(1L);

        var quota = new com.example.japantravelplanner.place.LinkQuota(1, clock);
        quota.setExemption(exemption);
        quota.use(1L);
        quota.use(1L);   // 상한 1 이어도 관리자는 계속
        quota.use(2L);
        assertThatThrownBy(() -> quota.use(2L)).isInstanceOf(com.example.japantravelplanner.global.exception.TooManyRequestsException.class);
    }
}

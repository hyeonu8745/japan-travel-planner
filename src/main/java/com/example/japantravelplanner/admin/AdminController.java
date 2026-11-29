package com.example.japantravelplanner.admin;

import com.example.japantravelplanner.admin.AdminDto.*;
import com.example.japantravelplanner.global.exception.BadRequestException;
import com.example.japantravelplanner.usage.LimitKey;
import com.example.japantravelplanner.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

/**
 * 관리자 페이지 API (11-29). /api/admin/** 는 관리자만 (SecurityConfig·AdminAccess, 아니면 403).
 * 날짜(from·to)는 한국 날짜 yyyy-MM-dd, 비우면 오늘.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/admin")
public class AdminController {

    private final UserRepository userRepository;
    private final AdminUsageService usage;
    private final AdminPolicyService policy;
    private final RouteOverrideStore routes;
    private final AdminAttractionService attractions;
    private final AuditLog audit;

    /** 관리자인지 확인 (화면에서 관리자 메뉴 보이기 전에, 아니면 403) */
    @GetMapping("/me")
    public Me me(@AuthenticationPrincipal Long userId) {
        return userRepository.findById(userId).map(u -> new Me(u.getId(), u.getNickname(), u.isAdmin()))
                .orElseThrow(() -> new BadRequestException("회원을 찾을 수 없어요."));
    }

    // ===================== 1. 사용량·비용 =====================

    @GetMapping("/usage/daily")
    public DailyUsage daily(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return usage.daily(from, to);
    }

    @GetMapping("/usage/features")
    public List<FeatureRow> features(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                     @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return usage.features(from, to);
    }

    @GetMapping("/usage/users")
    public List<UserRow> users(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                               @RequestParam(defaultValue = "30") int limit) {
        return usage.users(from, to, limit);
    }

    /** 상한: 오늘 상한 대비 사용(넘음·다 씀·80%), 기간 동안 상한별 걸린 횟수, 최근 걸림 100개 */
    @GetMapping("/usage/limits")
    public LimitReport limits(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                              @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return usage.limits(from, to);
    }

    // ===================== 비용 정책 =====================

    @GetMapping("/policy")
    public Policy policy() {
        return policy.policy();
    }

    /** 상한 바꾸기: apply=false 미리보기, true 적용. value=null 이면 기본값으로 */
    @PutMapping("/policy/limits/{key}")
    public LimitChangeResult changeLimit(@AuthenticationPrincipal Long adminId, @PathVariable String key,
                                         @RequestBody LimitChange change) {
        LimitKey k;
        try {
            k = LimitKey.valueOf(key.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("상한 이름을 확인해 주세요.");
        }
        return policy.change(adminId, k, change);
    }

    // ===================== 3. 데이터: 교통 경로 =====================

    @GetMapping("/routes")
    public List<Route> routes() {
        return routes.list();
    }

    /** 경로 값 고치기 (kind = DAY_TRIP · MOVE): apply=false 미리보기, reset=true 코드 값으로 */
    @PutMapping("/routes/{kind}/{code}")
    public RouteChangeResult changeRoute(@AuthenticationPrincipal Long adminId, @PathVariable String kind,
                                         @PathVariable String code, @RequestBody RouteChange change) {
        return routes.change(adminId, kind.toUpperCase(Locale.ROOT), code.toUpperCase(Locale.ROOT), change);
    }

    // ===================== 3. 데이터: 꼭 가는 곳 =====================

    @GetMapping("/attractions")
    public List<AttractionRow> attractions(@RequestParam(required = false) String city,
                                           @RequestParam(required = false) String q,
                                           @RequestParam(required = false) Boolean mustSee,
                                           @RequestParam(defaultValue = "50") int limit) {
        return attractions.search(city, q, mustSee, limit);
    }

    @PutMapping("/attractions/{id}/must-see")
    public MustSeeChangeResult mustSee(@AuthenticationPrincipal Long adminId, @PathVariable Long id,
                                       @RequestBody MustSeeChange change) {
        return attractions.mustSee(adminId, id, change);
    }

    // ===================== 고친 기록 =====================

    @GetMapping("/audit")
    public List<AuditRow> audit(@RequestParam(defaultValue = "50") int limit) {
        if (limit < 1 || limit > 500) throw new BadRequestException("개수는 1에서 500 사이로 정해 주세요.");
        return audit.recent(limit);
    }
}

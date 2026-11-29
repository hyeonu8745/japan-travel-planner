package com.example.japantravelplanner.admin;

import com.example.japantravelplanner.admin.AdminDto.*;
import com.example.japantravelplanner.global.exception.BadRequestException;
import com.example.japantravelplanner.usage.LimitKey;
import com.example.japantravelplanner.usage.PolicySettings;
import com.example.japantravelplanner.usage.UsagePolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 비용 정책 상한 보기·바꾸기 (11-29). 바꾸기는 미리보기(apply=false) → 적용(apply=true), 고친 기록을 남긴다 */
@Service
@RequiredArgsConstructor
public class AdminPolicyService {

    private final PolicySettings settings;
    private final UsagePolicy policy;
    private final AdminUsageService usage;
    private final AuditLog audit;

    @Transactional(readOnly = true)
    public Policy policy() {
        List<LimitSetting> limits = new ArrayList<>();
        for (LimitKey k : LimitKey.values()) {
            limits.add(new LimitSetting(k, k.label(), settings.limit(k), settings.defaultOf(k), settings.overridden(k),
                    k.editable(), Math.max(0, k.min()), LimitKey.MAX));
        }
        Map<String, double[]> ai = new LinkedHashMap<>();
        policy.getAiPrices().forEach((model, p) -> ai.put(model, new double[]{p.getInput(), p.getOutput()}));
        return new Policy(policy.getZone(), limits, Map.copyOf(policy.getPrices()), ai);
    }

    @Transactional
    public LimitChangeResult change(Long adminId, LimitKey key, LimitChange change) {
        if (!key.editable()) throw new BadRequestException("이 상한은 화면에서 바꿀 수 없어요.");
        Integer value = change.value();
        if (value != null && (value < key.min() || value > LimitKey.MAX)) {
            throw new BadRequestException("값은 " + key.min() + "에서 " + LimitKey.MAX + " 사이로 정해 주세요.");
        }
        int before = settings.limit(key);
        int after = value == null ? settings.defaultOf(key) : value;
        // 새 값이면 오늘 이미 다 써서 막히는 곳 (오늘 사용이 새 값 이상)
        long affected = after <= 0 ? 0 : usage.today().stream()
                .filter(u -> u.key() == key && u.used() >= after).count();
        boolean changes = value == null ? settings.overridden(key) : !(settings.overridden(key) && before == after);
        if (change.applying() && changes) {
            settings.set(key, value, adminId);
            audit.write(adminId, "LIMIT_CHANGE", key.name(), String.valueOf(before),
                    value == null ? after + " (기본값)" : String.valueOf(after));
        }
        return new LimitChangeResult(key, before, after, affected, change.applying() && changes);
    }
}

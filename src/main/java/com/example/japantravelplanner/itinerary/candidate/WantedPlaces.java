package com.example.japantravelplanner.itinerary.candidate;

import com.example.japantravelplanner.attraction.entity.Attraction;
import com.example.japantravelplanner.trip.entity.ConstraintCategory;
import com.example.japantravelplanner.trip.entity.PreferenceConstraint;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 취향 대화에서 이름으로 말한 "가고 싶은 곳" (12-05).
 * 예전에는 말한 곳의 지역만 먼저 골라서(DayZonePlanner.requestedZones), 같은 지역의 점수 높은 다른 곳(니조성)이 들어가고
 * 말한 곳(후시미 이나리)은 빠졌고, 지역 반경 밖 곳(지브리 파크)은 후보조차 아니었다.
 * 저장된 조건 문장(음식 조건 제외)에 관광지 이름(한국어·원래 이름, 띄어쓰기 무시)이 들어 있으면 가고 싶은 곳으로 본다.
 * 이름 바로 뒤에 "말고·빼·안 가·싫" 같은 말이 오면 가고 싶은 곳이 아니다.
 */
public record WantedPlaces(List<String> texts) {

    public static final WantedPlaces NONE = new WantedPlaces(List.of());

    /** 가고 싶은 곳에 더하는 점수 — 꼭 가는 곳 가산(0.5)·관심사보다 훨씬 커서 그 지역에서 먼저, 그 지역이 그날로 뽑힌다 */
    public static final double BONUS = 3.0;

    /** 지역 반경 밖이어도 그 도시의 가장 가까운 지역에 붙이는 거리 (나고야역 → 지브리 파크 약 15km) */
    public static final double OUTSIDE_ZONE_METERS = 30_000;

    /** 이름 뒤의 이 말은 가고 싶지 않다는 뜻 */
    private static final Pattern NOT_WANTED = Pattern.compile("^.{0,6}(말고|빼|제외|안가|안갈|싫|별로|패스|가봤|다녀왔)");

    /** 이름 끝의 이 말은 떼고도 맞춰 본다 ("후시미 이나리 다이샤" ↔ "후시미 이나리 신사", 12-05 PC 이름) */
    private static final Pattern SHRINE_SUFFIX = Pattern.compile("(신사|대사|다이샤|신궁|진구|진자|텐만구|사원)$");

    public static WantedPlaces from(List<PreferenceConstraint> constraints) {
        if (constraints == null || constraints.isEmpty()) return NONE;
        List<String> texts = new ArrayList<>();
        for (PreferenceConstraint c : constraints) {
            if (c.getDescription() == null) continue;
            if (c.getCategory() == ConstraintCategory.FOOD_PREFER || c.getCategory() == ConstraintCategory.FOOD_AVOID) continue;
            texts.add(squeeze(c.getDescription()));
        }
        return texts.isEmpty() ? NONE : new WantedPlaces(List.copyOf(texts));
    }

    public boolean isEmpty() {
        return texts.isEmpty();
    }

    /** 이 관광지를 이름으로 말했는지 */
    public boolean wants(Attraction a) {
        if (a == null || texts.isEmpty()) return false;
        for (String raw : new String[]{a.getNameKo(), a.getName()}) {
            if (raw == null) continue;
            String name = squeeze(raw);
            if (name.length() >= 3 && mentioned(name)) return true;
            String core = SHRINE_SUFFIX.matcher(name).replaceFirst("");
            if (!core.equals(name) && core.length() >= 3 && mentioned(core)) return true;
        }
        return false;
    }

    /**
     * 이름이 같은 곳이 여러 도시에 있으면 가장 유명한 곳만 (12-05: 오사카의 작은 절 清水寺 가 "기요미즈데라"로 맞아
     * 오사카 첫날에 들어가고, 같은 이름이라 교토의 기요미즈데라가 빠졌다). 반환 = 가고 싶은 곳 id
     */
    public java.util.Set<Long> pick(java.util.Collection<Attraction> attractions) {
        java.util.Map<String, Attraction> best = new java.util.HashMap<>();
        if (texts.isEmpty()) return java.util.Set.of();
        for (Attraction a : attractions) {
            if (a.getId() == null || a.getName() == null || !wants(a)) continue;
            best.merge(squeeze(a.getName()), a, (x, y) -> fame(y) > fame(x) ? y : x);
        }
        java.util.Set<Long> ids = new java.util.HashSet<>();
        best.values().forEach(a -> ids.add(a.getId()));
        return ids;
    }

    private static double fame(Attraction a) {
        return (a.isMustSee() ? 1_000_000 : 0) + (a.getPopularity() == null ? 0 : a.getPopularity()) * 1000
                + (a.getReviewCnt() == null ? 0 : a.getReviewCnt() / 1000.0);
    }

    private boolean mentioned(String name) {
        for (String text : texts) {
            for (int i = text.indexOf(name); i >= 0; i = text.indexOf(name, i + 1)) {
                if (!NOT_WANTED.matcher(text.substring(i + name.length())).find()) return true;
            }
        }
        return false;
    }

    static String squeeze(String s) {
        return s.replaceAll("[\\s·・]+", "").toLowerCase();
    }
}

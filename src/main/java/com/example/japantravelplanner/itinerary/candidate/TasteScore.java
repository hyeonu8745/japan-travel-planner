package com.example.japantravelplanner.itinerary.candidate;

import com.example.japantravelplanner.attraction.entity.Attraction;
import com.example.japantravelplanner.attraction.entity.AttractionKind;
import com.example.japantravelplanner.trip.entity.Avoid;
import com.example.japantravelplanner.trip.entity.Companion;
import com.example.japantravelplanner.trip.entity.Interest;
import com.example.japantravelplanner.trip.entity.TravelStyle;
import com.example.japantravelplanner.trip.entity.TripTaste;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 취향 점수 (11-26 사용자 결정, 11-29). 관광지를 빼지 않고 점수만 바꾼다. 합은 ±{@link #CAP} 안.
 * 꼭 가는 곳 가산(+0.5)보다 작게 두어 대표 명소가 취향 때문에 통째로 빠지지 않게 한다.
 *
 * - 동행: 아이 동반 = 동물원·수족관·테마파크·과학관·체험 +0.3, 능·묘·사적 −0.2 / 부모님 = 정원·절·신사·성 +0.2, 놀이공원·애니 −0.2 /
 *         연인 = 대표 야경 명소·전망대 +0.2
 * - 피하고 싶은 것: 계단·오르막 = 산·산 위 신사·석단·산 전망대 −0.4 / 오래 걷기 = 넓은 공원·성터·산책로 −0.3 /
 *         비싼 입장료 = 입장료 2,000엔 넘음 −0.3
 * - 스타일: 대표 명소 = 꼭 가는 곳·인기 30 이상 +0.2 / 덜 알려진 곳 = 꼭 가는 곳이 아닌 인기 50 이상 −0.3, 인기 10 미만인데 평점 4.3 이상 +0.2
 */
public final class TasteScore {

    static final double CAP = 0.6;
    public static final int PRICEY_YEN = 2000;

    private TasteScore() {
    }

    static final Pattern STAIRS = Pattern.compile("山頂|登山|石段|山上|弥山|伏見稲荷|愛宕|峠|ハイキング|展望台|展望所|天狗|奥の院|山$");
    static final Pattern LONG_WALK = Pattern.compile("散策|ハイキング|遊歩道|自然歩道|城跡|城址");
    static final Pattern KIDS = Pattern.compile("科学|サイエンス|こども|子ども|キッズ|体験|レゴ|アンパンマン|ポケモン|ジブリ");
    static final Pattern MINOR = Pattern.compile("陵|墓|碑|塚|供養|跡");
    static final Pattern YEN = Pattern.compile("([0-9][0-9,]{2,})\\s*(엔|円|yen|JPY)", Pattern.CASE_INSENSITIVE);

    /** 이 관광지의 취향 점수 (−0.6 ~ +0.6) */
    public static double of(Attraction a, TripTaste taste) {
        if (a == null || taste == null || taste.isEmpty()) return 0;
        double score = companion(a, taste.getCompanion()) + avoid(a, taste) + style(a, taste.styleOrBalanced());
        return Math.max(-CAP, Math.min(CAP, score));
    }

    public static double companion(Attraction a, Companion companion) {
        if (companion == null) return 0;
        String name = nameOf(a);
        return switch (companion) {
            case KIDS -> (InterestTypes.matches(Interest.THEME_PARK, a) || KIDS.matcher(name).find() ? 0.3 : 0)
                    - (MINOR.matcher(name).find() || a.getKind() == AttractionKind.HISTORIC || a.getKind() == AttractionKind.WORSHIP ? 0.2 : 0);
            case PARENTS -> (InterestTypes.matches(Interest.NATURE, a) || a.getKind() == AttractionKind.TEMPLE
                    || a.getKind() == AttractionKind.SHRINE || a.getKind() == AttractionKind.CASTLE ? 0.2 : 0)
                    - (has(a, "amusement_park") || InterestTypes.matches(Interest.SUBCULTURE, a) ? 0.2 : 0);
            case COUPLE -> NightSpots.isRepresentative(a) || has(a, "observation_deck") ? 0.2 : 0;
            case SOLO, FRIENDS -> 0;
        };
    }

    static double avoid(Attraction a, TripTaste taste) {
        double score = 0;
        String name = nameOf(a);
        if (taste.avoids(Avoid.STAIRS) && isStairs(a, name)) score -= 0.4;
        if (taste.avoids(Avoid.LONG_WALK) && (a.getKind() == AttractionKind.PARK || a.getKind() == AttractionKind.CASTLE
                || has(a, "park") || LONG_WALK.matcher(name).find())) score -= 0.3;
        if (taste.avoids(Avoid.PRICEY_FEE) && feeYen(a) > PRICEY_YEN) score -= 0.3;
        return score;
    }

    static double style(Attraction a, TravelStyle style) {
        int popularity = a.getPopularity() == null ? 0 : a.getPopularity();
        return switch (style) {
            case FAMOUS -> a.isMustSee() || popularity >= 30 ? 0.2 : 0;
            case HIDDEN -> (!a.isMustSee() && popularity >= 50 ? -0.3 : 0)
                    + (popularity < 10 && a.getRating() != null && a.getRating() >= 4.3 ? 0.2 : 0);
            case BALANCED -> 0;
        };
    }

    /** 계단·오르막 많은 곳: 이름(산·석단·산 위 신사) 또는 건물 전망대가 아닌 경치 보는 곳 */
    public static boolean isStairs(Attraction a, String name) {
        if (has(a, "observation_deck")) return false;   // 건물 전망대는 엘리베이터
        return STAIRS.matcher(name).find() || a.getKind() == AttractionKind.VIEW;
    }

    /** 입장료(엔) 중 가장 큰 값 (어른 요금). 모르면 0 */
    public static int feeYen(Attraction a) {
        String fee = a.getOfficialInfo() != null && a.getOfficialInfo().getFee() != null ? a.getOfficialInfo().getFee() : a.getFee();
        if (fee == null) return 0;
        int max = 0;
        Matcher m = YEN.matcher(fee);
        while (m.find()) {
            try {
                max = Math.max(max, Integer.parseInt(m.group(1).replace(",", "")));
            } catch (NumberFormatException ignored) {
                // 건너뛴다
            }
        }
        return max;
    }

    private static boolean has(Attraction a, String type) {
        String types = a.typesOrKind();
        if (types == null) return false;
        for (String t : types.split(",")) if (t.trim().equals(type)) return true;
        return false;
    }

    private static String nameOf(Attraction a) {
        return a.getName() == null ? "" : a.getName();
    }
}

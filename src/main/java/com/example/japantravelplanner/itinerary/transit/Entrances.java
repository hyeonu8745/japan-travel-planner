package com.example.japantravelplanner.itinerary.transit;

import java.util.Map;
import java.util.Optional;

/**
 * 넓은 곳의 입구 좌표 (11-22). 관광지 좌표가 넓은 부지의 가운데·한쪽이라 가까운 역이 실제로 내리는 역과 다를 때,
 * 구간 경로·길찾기 링크는 입구 좌표로 찾는다 (일정 시간 계산은 그대로).
 *
 * - USJ: 좌표가 파크 서쪽이라 사쿠라지마역이 더 가깝게 나온다 → 정문(유니버설시티역 쪽)
 * - 清水寺 (12-02): 좌표가 본당이라 남쪽 뒷길 정류장(池田町·上馬町)이 뽑혔다 → 니오몬(정문). 보통 가는 길은
 *   五条坂·清水道 정류장에서 기요미즈자카를 걸어 오르는 길이다. 게이한 清水五条역은 1.5km 떨어져 있다
 * - 奈良公園 (12-02): 좌표가 공원 동쪽 끝(가스가타이샤 쪽)이라 버스로 春日大社本殿에 내려 900m 걸었다
 *   → 공원 서쪽 입구(고후쿠지 앞 登大路, 긴테쓰나라역에서 걸어서)
 * - 皇居 (12-02): 좌표가 궁전 한가운데라 유라쿠초까지 걸어가 한 정거장 타고 또 700m 걸었다 → 히가시교엔 오테몬(도쿄역·오테마치 쪽)
 */
public final class Entrances {

    private Entrances() {
    }

    /** 관광지 이름 → 입구 [위도, 경도] */
    static final Map<String, double[]> BY_NAME = Map.of(
            "ユニバーサル・スタジオ・ジャパン", new double[]{34.6662, 135.4367},
            "清水寺", new double[]{34.9963, 135.7826},
            "奈良公園", new double[]{34.6850, 135.8345},
            "皇居", new double[]{35.6860, 139.7597});

    public static Optional<double[]> of(String attractionName) {
        return Optional.ofNullable(attractionName == null ? null : BY_NAME.get(attractionName));
    }
}

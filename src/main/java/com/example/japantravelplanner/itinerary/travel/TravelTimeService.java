package com.example.japantravelplanner.itinerary.travel;

import com.example.japantravelplanner.global.exception.ExternalApiException;
import com.example.japantravelplanner.global.google.GoogleRoutesClient;
import com.example.japantravelplanner.global.google.GoogleRoutesClient.RouteElement;
import com.example.japantravelplanner.global.util.GeoUtils;
import com.example.japantravelplanner.itinerary.transit.TransitGuide;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 장소 목록의 이동 시간 표를 만든다.
 *
 * 기본은 자체 계산 (Google Routes는 일본 대중교통을 제공하지 않고, 이동 시간 캐시는 약관상 허용되지 않음)
 *  - 도보 시간이 기준 이내면 도보 (렌트카 여행도 같다. 가까운 곳까지 차를 빼고 주차하지는 않는다)
 *  - 넘으면 기본 이동수단(대중교통 또는 운전) 모델과 비교해 빠른 쪽
 * use-google-routes를 켜면 도보 시간만 Google에서 실시간으로 받는다 (저장하지 않음)
 *  - 12-02: 1.5km 안인데 탈 대중교통 노선이 없으면(우리 노선 데이터로 못 찾으면) 도보. 나고야성 → 근처 카페처럼
 *    "대중교통 16분"이라고 해 놓고 지도에는 경로 없이 곡선만 나오던 것
 */
@Slf4j
@Service
public class TravelTimeService {

    /** 이 거리 안의 대중교통 구간은 탈 노선이 있는지 확인한다 */
    static final double CHECK_TRANSIT_METERS = 1500;

    private final TravelProperties props;
    private final GoogleRoutesClient routesClient;
    private final TransitGuide transitGuide;

    /** 노선 확인 없이 (테스트) */
    public TravelTimeService(TravelProperties props, GoogleRoutesClient routesClient) {
        this(props, routesClient, null);
    }

    @Autowired
    public TravelTimeService(TravelProperties props, GoogleRoutesClient routesClient, TransitGuide transitGuide) {
        this.props = props;
        this.routesClient = routesClient;
        this.transitGuide = transitGuide;
    }

    /**
     * @param baseMode 여행의 이동수단 (TRANSIT 또는 DRIVE)
     * @param walkThresholdMinutes 이 시간 이내는 걸어감 (여유 속도·이동 제약이면 더 짧게)
     */
    public TravelMatrix buildMatrix(List<TravelPoint> points, LegMode baseMode, int walkThresholdMinutes) {
        int n = points.size();
        TravelLeg[][] legs = new TravelLeg[n][n];

        Map<String, RouteElement> googleWalk = props.isUseGoogleRoutes()
                ? fetchGoogleWalk(points)
                : Map.of();

        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                if (i == j) continue;
                double straight = straightDistance(points.get(i), points.get(j));

                TravelLeg walk = walkLeg(straight, googleWalk.get(i + ">" + j));
                if (walk.minutes() <= walkThresholdMinutes) {
                    legs[i][j] = walk;
                } else {
                    // 렌터카여도 걷는 게 빠르면 걷는다 (아주 가까운 곳까지 "차로 6분"(주차 포함)이 되지 않게)
                    TravelLeg ride = baseMode == LegMode.DRIVE ? driveLeg(straight) : transitLeg(straight);
                    boolean noLine = ride.mode() == LegMode.TRANSIT && straight <= CHECK_TRANSIT_METERS
                            && !hasTransit(points.get(i), points.get(j));
                    // 대중교통도 정류장까지 걷는다 — 몇 분 아끼려고 타면 오히려 번거롭다 (렌터카는 그대로)
                    int saving = ride.mode() == LegMode.TRANSIT ? props.getTransitMinSavingMinutes() : 1;
                    legs[i][j] = ride.minutes() + saving <= walk.minutes() && !noLine ? ride : walk;
                }
            }
        }
        return new TravelMatrix(points, legs);
    }

    /** Google 도보 경로를 실시간으로 (저장하지 않음). 실패하면 빈 Map → 자체 계산 */
    private Map<String, RouteElement> fetchGoogleWalk(List<TravelPoint> points) {
        try {
            Map<String, RouteElement> result = new HashMap<>();
            for (RouteElement e : routesClient.computeMatrix(points, points, LegMode.WALK)) {
                result.put(e.originIndex() + ">" + e.destinationIndex(), e);
            }
            return result;
        } catch (ExternalApiException e) {
            log.warn("[Travel] Google 도보 경로 실패, 자체 계산으로 대체합니다");
            return Map.of();
        }
    }

    /** 도보 구간 (Google 값이 있으면 그것, 없으면 직선 × 우회 비율 ÷ 걷는 속도) */
    private TravelLeg walkLeg(double straight, RouteElement google) {
        if (google != null) {
            int minutes = Math.max(1, (int) Math.ceil(google.seconds() / 60.0));
            return new TravelLeg(minutes, google.distanceMeters(), LegMode.WALK, false);
        }
        double distance = straight * props.getWalkDetour();
        int minutes = Math.max(1, (int) Math.ceil(distance / props.getWalkMetersPerMinute()));
        return new TravelLeg(minutes, (int) distance, LegMode.WALK, false);
    }

    /** 대중교통 구간 (직선 × 우회 비율 ÷ 속도 + 타고 내리는 시간) */
    private TravelLeg transitLeg(double straight) {
        double distance = straight * props.getTransitDetour();
        // 먼 구간(도시 사이)은 쾌속 열차라 더 빠르다 (12-05: 난바 → 산노미야 36km 가 118분으로 나오던 것)
        double near = Math.min(distance, props.getTransitLongMeters());
        double far = Math.max(0, distance - props.getTransitLongMeters());
        int minutes = (int) Math.ceil(near / props.getTransitMetersPerMinute() + far / props.getTransitLongMetersPerMinute())
                + props.getTransitOverheadMinutes();
        return new TravelLeg(minutes, (int) distance, LegMode.TRANSIT, false);
    }

    /** 렌터카 구간 (직선 × 우회 비율 ÷ 속도 + 주차 시간) */
    private TravelLeg driveLeg(double straight) {
        double distance = straight * props.getTransitDetour();
        int minutes = (int) Math.ceil(distance / props.getDriveMetersPerMinute()) + props.getDriveOverheadMinutes();
        return new TravelLeg(minutes, (int) distance, LegMode.DRIVE, false);
    }

    /** 우리 노선 데이터로 탈 길이 있는지 (노선 데이터가 없으면 있다고 본다 — 예전과 같게) */
    private boolean hasTransit(TravelPoint a, TravelPoint b) {
        if (transitGuide == null || !transitGuide.loaded()) return true;
        return transitGuide.plan(a.lat(), a.lng(), b.lat(), b.lng()).isPresent();
    }

    /** 두 장소의 직선 거리(m) */
    static double straightDistance(TravelPoint a, TravelPoint b) {
        return GeoUtils.distanceMeters(a.lat(), a.lng(), b.lat(), b.lng());
    }
}
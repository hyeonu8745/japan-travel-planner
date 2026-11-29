package com.example.japantravelplanner.itinerary.entity;

import com.example.japantravelplanner.attraction.entity.Attraction;
import com.example.japantravelplanner.itinerary.planner.StopType;
import com.example.japantravelplanner.itinerary.travel.LegMode;
import com.example.japantravelplanner.restaurant.entity.Restaurant;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.BatchSize;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 하루 안의 항목 하나 (관광지, 점심, 저녁, 카페).
 * 장소 정보는 복사하지 않고 관광지·식당 테이블을 참조한다. 종류에 따라 둘 중 하나만 채워진다.
 * 우리 데이터에 없는 곳을 구글 지도 링크로 넣으면(11-29) 둘 다 비우고 Google 장소 칸(placeId·표시 이름·좌표)을 채운다.
 */
@Entity
@Table(name = "itinerary_stops",
        indexes = @Index(name = "idx_itinerary_stops_day", columnList = "day_id, stop_order"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ItineraryStop {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "day_id", nullable = false)
    private ItineraryDay day;

    // 하루 안에서의 순서 (1부터)
    @Column(name = "stop_order", nullable = false)
    private int stopOrder;

    @Enumerated(EnumType.STRING)
    @Column(name = "stop_type", nullable = false, length = 20)
    private StopType type;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "attraction_id")
    private Attraction attraction;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "restaurant_id")
    private Restaurant restaurant;

    // 식사는 대기가 끝나고 식사를 시작하는 시각
    @Column(name = "arrival_time", nullable = false)
    private LocalTime arrivalTime;

    @Column(name = "departure_time", nullable = false)
    private LocalTime departureTime;

    @Column(name = "stay_minutes", nullable = false)
    private int stayMinutes;

    // 식사 시간대를 기다린 시간 ("여유 시간")
    @Column(name = "wait_minutes", nullable = false)
    private int waitMinutes;

    // 앞 장소에서 여기까지 오는 이동 (첫 항목은 숙소에서)
    @Enumerated(EnumType.STRING)
    @Column(name = "travel_mode", nullable = false, length = 10)
    private LegMode travelMode;

    @Column(name = "travel_minutes", nullable = false)
    private int travelMinutes;

    @Column(name = "travel_distance_meters", nullable = false)
    private int travelDistanceMeters;

    // true면 외부 조회 실패로 대신 계산한 값 (화면에 "예상치" 배지)
    @Column(name = "travel_estimated", nullable = false)
    private boolean travelEstimated;

    // 식당 전용: 예산 안에서 못 찾아 상한을 올려서 찾았는지, 앞 끼니와 같은 음식을 피하지 못했는지
    @Column(name = "budget_relaxed", nullable = false)
    private boolean budgetRelaxed;

    @Column(name = "genre_repeated", nullable = false)
    private boolean genreRepeated;

    // 식당 전용: 고른 식당 다음 후보의 id (점수 높은 순). 폐업 교체와 "이걸로 바꾸기"의 선택지로 쓴다
    // 식당 정보는 복사하지 않고 id만 저장한다
    @ElementCollection
    @CollectionTable(name = "itinerary_stop_alternatives", joinColumns = @JoinColumn(name = "stop_id"))
    @OrderColumn(name = "alt_order")
    @Column(name = "restaurant_id", nullable = false)
    @BatchSize(size = 50)
    private List<Long> alternativeRestaurantIds = new ArrayList<>();

    /**
     * 사용자가 고른 대중교통 경로 (앞 장소 → 이 장소, TransitPlan.key, 11-29). 없으면 추천 경로를 보여 준다.
     * 보여 주기만 하고 시각 계산에는 쓰지 않으며, 고른 경로가 다시 찾은 후보에 없으면(앞 장소가 바뀜 등) 추천으로
     */
    @Column(name = "transit_choice", length = 500)
    private String transitChoice;

    /**
     * 구글 지도 링크로 넣은 장소 (11-29, 7·8단계). Google 약관: 장소 id 는 계속 저장해도 되고, 이름은 사용자가 넣은 표시 이름,
     * 좌표는 30일까지만 저장 가능 → placeCachedAt 으로 날짜를 남기고 30일이 지나면 다시 받는다.
     */
    @Column(name = "place_id", length = 300)
    private String placeId;

    @Column(name = "place_name", length = 200)
    private String placeName;

    @Column(name = "place_name_ko", length = 200)
    private String placeNameKo;

    @Column(name = "place_category", length = 60)
    private String placeCategory;

    @Column(name = "place_lat")
    private Double placeLat;

    @Column(name = "place_lng")
    private Double placeLng;

    @Column(name = "place_cached_at")
    private java.time.LocalDate placeCachedAt;

    /** 빌더로만 만든다 (모든 칸) */
    @Builder
    private ItineraryStop(int stopOrder, StopType type, Attraction attraction, Restaurant restaurant,
                          LocalTime arrivalTime, LocalTime departureTime, int stayMinutes, int waitMinutes,
                          LegMode travelMode, int travelMinutes, int travelDistanceMeters, boolean travelEstimated,
                          boolean budgetRelaxed, boolean genreRepeated, List<Long> alternativeRestaurantIds,
                          String transitChoice, String placeId, String placeName, String placeNameKo,
                          String placeCategory, Double placeLat, Double placeLng, java.time.LocalDate placeCachedAt) {
        this.stopOrder = stopOrder;
        this.type = type;
        this.attraction = attraction;
        this.restaurant = restaurant;
        this.arrivalTime = arrivalTime;
        this.departureTime = departureTime;
        this.stayMinutes = stayMinutes;
        this.waitMinutes = waitMinutes;
        this.travelMode = travelMode;
        this.travelMinutes = travelMinutes;
        this.travelDistanceMeters = travelDistanceMeters;
        this.travelEstimated = travelEstimated;
        this.budgetRelaxed = budgetRelaxed;
        this.genreRepeated = genreRepeated;
        this.alternativeRestaurantIds = alternativeRestaurantIds == null
                ? new ArrayList<>() : new ArrayList<>(alternativeRestaurantIds);
        this.transitChoice = transitChoice;
        this.placeId = placeId;
        this.placeName = placeName;
        this.placeNameKo = placeNameKo;
        this.placeCategory = placeCategory;
        this.placeLat = placeLat;
        this.placeLng = placeLng;
        this.placeCachedAt = placeCachedAt;
    }

    /** 구글 지도 링크로 넣은 장소인지 (우리 데이터 관광지·식당이 없다) */
    public boolean isGooglePlace() {
        return attraction == null && restaurant == null && placeId != null;
    }

    /** 장소 이름 (관광지·식당·Google 장소) */
    public String placeDisplayName() {
        if (attraction != null) return attraction.getName();
        if (restaurant != null) return restaurant.getName();
        return placeName;
    }

    /** 한국어 이름 (없으면 null) */
    public String placeDisplayNameKo() {
        if (attraction != null) return attraction.getNameKo();
        if (restaurant != null) return restaurant.getNameKo();
        return placeNameKo;
    }

    private static final org.locationtech.jts.geom.GeometryFactory GF =
            new org.locationtech.jts.geom.GeometryFactory(new org.locationtech.jts.geom.PrecisionModel(), 4326);

    /** 장소 좌표 (없으면 null) */
    public org.locationtech.jts.geom.Point placeLocation() {
        if (attraction != null) return attraction.getLocation();
        if (restaurant != null) return restaurant.getLocation();
        if (placeLat == null || placeLng == null) return null;
        return GF.createPoint(new org.locationtech.jts.geom.Coordinate(placeLng, placeLat));
    }

    /**
     * 대중교통 경로 고르기 (11-29 사용자 결정: 시각이 바뀌지 않아 새 버전을 만들지 않고 지금 버전에 바로 저장).
     * @param key TransitPlan.key, null 이면 추천으로 되돌림
     */
    public void chooseTransit(String key) {
        this.transitChoice = key;
    }

    // 같은 패키지의 ItineraryDay.addStop에서만 호출
    void assignTo(ItineraryDay day) {
        this.day = day;
    }
}
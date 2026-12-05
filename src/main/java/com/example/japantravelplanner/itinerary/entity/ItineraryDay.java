package com.example.japantravelplanner.itinerary.entity;

import com.example.japantravelplanner.itinerary.zone.TripZone;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.BatchSize;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/** 일정의 하루. 지역, 가능한 시간대, 하루 설명, 항목 목록, 빠진 장소와 안내 문장을 가진다 */
@Entity
@Table(name = "itinerary_days",
        indexes = @Index(name = "idx_itinerary_days_itinerary", columnList = "itinerary_id, day_number"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ItineraryDay {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "itinerary_id", nullable = false)
    private Itinerary itinerary;

    @Column(name = "day_number", nullable = false)
    private int dayNumber;

    @Column(name = "day_date", nullable = false)
    private LocalDate date;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private TripZone zone;

    // 이 날 일정을 넣을 수 있었던 시간대 (도착·출발 시각을 반영). 일정을 넣을 수 없는 날은 null
    @Column(name = "window_start")
    private LocalTime windowStart;

    @Column(name = "window_end")
    private LocalTime windowEnd;

    // 사용자가 정한 날 제목 (11-30, 최대 30자). 비어 있으면 지역 이름. 일정을 새로 만들면 비워진다
    @Column(length = 40)
    private String title;

    // 당일치기 날 숙소 → 출발역(go) · 역 → 숙소(back) 구간에서 고른 대중교통 경로 키 (12-02). 비면 추천
    @Column(name = "go_transit_choice", length = 500)
    private String goTransitChoice;

    @Column(name = "back_transit_choice", length = 500)
    private String backTransitChoice;

    // 짐을 숙소가 아닌 곳에 맡긴 날 (12-05, 마지막 날 "산노미야역 코인로커에 짐 맡기고 공항으로"). 비면 숙소
    @Column(name = "luggage_name", length = 100)
    private String luggageName;

    @Column(name = "luggage_lat")
    private Double luggageLat;

    @Column(name = "luggage_lng")
    private Double luggageLng;

    @Column(name = "luggage_airport_minutes")
    private Integer luggageAirportMinutes;

    // AI가 쓴 하루 설명. 생성에 실패했거나 규칙을 어겨서 버려졌으면 null
    @Column(length = 1000)
    private String description;

    @OneToMany(mappedBy = "day", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("stopOrder ASC")
    @BatchSize(size = 50)
    private List<ItineraryStop> stops = new ArrayList<>();

    @ElementCollection
    @CollectionTable(name = "itinerary_day_dropped", joinColumns = @JoinColumn(name = "day_id"))
    @BatchSize(size = 50)
    private List<DroppedPlace> dropped = new ArrayList<>();

    @ElementCollection
    @CollectionTable(name = "itinerary_day_warnings", joinColumns = @JoinColumn(name = "day_id"))
    @Column(name = "warning", length = 300)
    @BatchSize(size = 50)
    private List<String> warnings = new ArrayList<>();

    /** 새 하루 (항목은 addStop 으로 붙인다) */
    public static ItineraryDay create(int dayNumber, LocalDate date, TripZone zone,
                                      LocalTime windowStart, LocalTime windowEnd, String description,
                                      List<DroppedPlace> dropped, List<String> warnings) {
        ItineraryDay day = new ItineraryDay();
        day.dayNumber = dayNumber;
        day.date = date;
        day.zone = zone;
        day.windowStart = windowStart;
        day.windowEnd = windowEnd;
        day.description = description;
        day.dropped.addAll(dropped);
        day.warnings.addAll(warnings);
        return day;
    }

    /** 날 제목 정하기 (null 이면 지역 이름으로 되돌림) */
    public void rename(String title) {
        this.title = title == null || title.isBlank() ? null : title.strip();
    }

    /** 짐 맡긴 곳 (null 이면 숙소). airportMinutes = 그곳 → 출발 공항 이동 분 (12-05) */
    public void keepLuggageAt(String name, Double lat, Double lng, Integer airportMinutes) {
        this.luggageName = name == null || name.isBlank() ? null : name.strip();
        this.luggageLat = this.luggageName == null ? null : lat;
        this.luggageLng = this.luggageName == null ? null : lng;
        this.luggageAirportMinutes = this.luggageName == null ? null : airportMinutes;
    }

    /** 그날 끝 시각 바꾸기 (짐을 맡긴 곳에서 공항으로 바로 가는 마지막 날) */
    public void changeWindowEnd(LocalTime end) {
        if (end != null && windowEnd != null) this.windowEnd = end;
    }

    /** 그날 출발 시각 바꾸기 (12-05 채팅 "그날 다시 짜기": "10시에 체크아웃", "늦잠 자고 11시 출발") */
    public void changeWindowStart(LocalTime start) {
        if (start != null && windowStart != null) this.windowStart = start;
    }

    /** 당일치기 숙소 ↔ 역 구간 경로 고르기 (go = 숙소 → 역). key 가 비면 추천으로 */
    public void chooseTransfer(boolean go, String key) {
        String k = key == null || key.isBlank() ? null : key.strip();
        if (go) goTransitChoice = k;
        else backTransitChoice = k;
    }

    /** 항목을 이 날에 붙인다 */
    public void addStop(ItineraryStop stop) {
        stops.add(stop);
        stop.assignTo(this);
    }

    // 같은 패키지의 Itinerary.addDay에서만 호출
    void assignTo(Itinerary itinerary) {
        this.itinerary = itinerary;
    }
}
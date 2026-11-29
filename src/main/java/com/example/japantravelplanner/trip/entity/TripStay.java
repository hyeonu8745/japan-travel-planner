package com.example.japantravelplanner.trip.entity;

import com.example.japantravelplanner.trip.region.City;
import com.example.japantravelplanner.trip.region.RegionConverters;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Embeddable;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.locationtech.jts.geom.Point;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 숙소 하나 (11-26 사용자 결정 "숙소 여러 곳", 11-29 구현). 여행에 2~3곳일 때만 쓴다 (한 곳이면 예전처럼 Trip 의 숙소 칸).
 * 체크인 날 밤부터 체크아웃 날 아침까지 묵는다. 옮기는 날 = 앞 숙소 체크아웃 = 다음 숙소 체크인.
 *
 * @param dayTripCities 이 숙소에 묵는 동안 다녀올 당일치기 도시 (숙소마다 고르기, 11-29 사용자 결정)
 */
@Embeddable
@Getter
@Setter
@Builder
@EqualsAndHashCode(exclude = "location")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class TripStay {

    @Column(name = "name", length = 255)
    private String name;

    @Column(name = "address", length = 500)
    private String address;

    @Convert(converter = RegionConverters.CityConverter.class)
    @Column(name = "city", length = 20)
    private City city;

    @Column(name = "check_in")
    private LocalDate checkIn;

    @Column(name = "check_out")
    private LocalDate checkOut;

    @Convert(converter = RegionConverters.CityListConverter.class)
    @Column(name = "day_trip_cities", length = 200)
    @Builder.Default
    private List<City> dayTripCities = new ArrayList<>();

    /** 일정을 만들 때 주소로 찾은 좌표 (없으면 null) */
    @Column(name = "location", columnDefinition = "geometry(Point,4326)")
    private Point location;

    /** 묵는 밤 수 */
    public long nights() {
        return checkIn == null || checkOut == null ? 0 : java.time.temporal.ChronoUnit.DAYS.between(checkIn, checkOut);
    }

    /** 이 날 밤을 이 숙소에서 보내는지 */
    public boolean coversNight(LocalDate date) {
        return date != null && !date.isBefore(checkIn) && date.isBefore(checkOut);
    }
}

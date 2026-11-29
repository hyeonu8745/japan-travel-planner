package com.example.japantravelplanner.facility.dto;

import com.example.japantravelplanner.facility.entity.FacilityType;

import java.time.LocalDate;
import java.util.List;

/**
 * 숙소 주변 편의 시설과 짐 안내 (11-29, 8단계 E).
 *
 * @param stays       숙소마다 주변 요약 (숙소 하나 여행이면 1개)
 * @param luggage     짐 안내가 필요한 날 (첫날·마지막 날·숙소 옮기는 날)
 * @param attribution 화면에 꼭 표시할 출처
 */
public record StaySurroundingsDto(List<StayDto> stays, List<LuggageDayDto> luggage, String attribution) {

    /** @param from·to 이 숙소에 묵는 날 (숙소 하나 여행이면 여행 시작·끝) */
    public record StayDto(String name, String city, String cityLabel, LocalDate from, LocalDate to,
                          Double lat, Double lng, List<GroupDto> groups) {
    }

    /**
     * @param count   반경(500m) 안 개수
     * @param nearest 가까운 곳 최대 3 (1km 안)
     */
    public record GroupDto(FacilityType type, String label, long count, List<FacilityDto> nearest) {
    }

    /**
     * @param kind          ARRIVAL 첫날 · DEPARTURE 마지막 날 · MOVE 숙소 옮기는 날
     * @param note          안내 한 줄
     * @param lockers       숙소 근처 코인로커 (1km 안, 최대 3)
     * @param station       옮기는 날 타는 역 (MOVE 만)
     * @param stationLockers 그 역 근처 코인로커 (500m 안, 최대 3)
     */
    public record LuggageDayDto(int dayNumber, LocalDate date, String kind, String note, List<FacilityDto> lockers,
                                StationDto station, List<FacilityDto> stationLockers) {
    }

    public record StationDto(String name, double lat, double lng) {
    }
}

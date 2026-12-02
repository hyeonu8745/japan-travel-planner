package com.example.japantravelplanner.itinerary.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 당일치기 날 숙소 ↔ 출발역 구간 경로 고르기 (12-02).
 * kind = DAY_TRIP_GO(숙소 → 역) · DAY_TRIP_BACK(역 → 숙소), key 는 응답 transfers[].routeOptions[].key (비우면 추천)
 */
public record TransferChoiceRequestDto(
        @NotBlank(message = "어느 이동인지 알려 주세요.") String kind,
        @Size(max = 500, message = "경로 값이 너무 길어요.") String key
) {
}

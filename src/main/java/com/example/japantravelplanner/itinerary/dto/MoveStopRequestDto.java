package com.example.japantravelplanner.itinerary.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * 항목을 다른 날(또는 같은 날 다른 자리)로 옮기기 (11-29, 7·8단계 공통)
 * @param dayNumber 옮길 날
 * @param position  그날의 자리 (0 = 맨 앞, 그날 항목 수 = 맨 뒤. 같은 날이면 뺀 뒤 기준)
 */
public record MoveStopRequestDto(
        @NotNull(message = "옮길 날을 정해주세요.") @Min(1) Integer dayNumber,
        @NotNull(message = "옮길 자리를 정해주세요.") @Min(0) Integer position,
        Integer version
) {
}

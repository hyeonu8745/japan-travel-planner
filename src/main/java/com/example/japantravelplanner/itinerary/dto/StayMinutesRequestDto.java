package com.example.japantravelplanner.itinerary.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * 항목 머무는 시간 바꾸기 (11-29, 직접 짜기·자동 공통)
 * @param minutes 10~600분
 * @param version 화면에 보고 있는 일정 버전 (선택). 최신이 아니면 409
 */
public record StayMinutesRequestDto(
        @NotNull(message = "머무는 시간을 정해 주세요.")
        @Min(value = 10, message = "머무는 시간은 10분 이상이에요.")
        @Max(value = 600, message = "머무는 시간은 10시간까지예요.") Integer minutes,
        Integer version
) {
}

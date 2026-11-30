package com.example.japantravelplanner.itinerary.dto;

import jakarta.validation.constraints.Size;

/**
 * 날 제목 바꾸기 (11-30)
 * @param title   새 제목 (최대 30자). 비우거나 null 이면 지역 이름으로 되돌림
 * @param version 화면에 보고 있는 일정 버전 (선택). 최신이 아니면 409
 */
public record DayTitleRequestDto(
        @Size(max = 30, message = "제목은 30자까지예요.") String title,
        Integer version
) {
}

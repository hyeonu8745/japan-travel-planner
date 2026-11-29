package com.example.japantravelplanner.itinerary.dto;

import jakarta.validation.constraints.Size;

/**
 * 구간 대중교통 경로 고르기 (11-29, 7·8단계 A). key 는 응답 travel.routeOptions[].key, 비우면(null·빈 글자) 추천으로 되돌림
 */
public record TransitChoiceRequestDto(
        @Size(max = 500, message = "경로 값이 너무 길어요.") String key
) {
}

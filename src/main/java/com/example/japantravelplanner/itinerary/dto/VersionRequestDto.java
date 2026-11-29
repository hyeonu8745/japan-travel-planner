package com.example.japantravelplanner.itinerary.dto;

/** 본문이 버전만 있는 요청 (동선 정리 등). version 은 선택, 최신이 아니면 409 */
public record VersionRequestDto(Integer version) {
}

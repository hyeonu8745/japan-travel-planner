package com.example.japantravelplanner.trip.entity;

/** 대표 명소 위주인지, 덜 알려진 곳도 좋은지 (11-29 취향) */
public enum TravelStyle {
    FAMOUS,    // 대표 명소 위주: 유명함 가산을 조금 더
    BALANCED,  // 반반 (기본, 지금과 같음)
    HIDDEN     // 덜 알려진 곳: 아주 유명한 곳은 조금 낮추고, 평점이 좋은 덜 유명한 곳을 올림 (꼭 가는 곳은 그대로)
}

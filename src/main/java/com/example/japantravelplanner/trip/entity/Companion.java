package com.example.japantravelplanner.trip.entity;

/** 누구와 가는지 (11-29 취향). 관광지 점수만 조금 바꾼다 */
public enum Companion {
    SOLO,      // 혼자
    FRIENDS,   // 친구
    COUPLE,    // 연인
    KIDS,      // 아이 동반: 동물원·수족관·테마파크·체험 가산, 능·묘·사적 감점
    PARENTS    // 부모님: 정원·절·신사 가산, 오르막 많은 곳 감점
}

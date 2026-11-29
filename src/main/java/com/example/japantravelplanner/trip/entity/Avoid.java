package com.example.japantravelplanner.trip.entity;

/** 피하고 싶은 것 (11-29 취향). 빼지 않고 점수로 낮춘다 */
public enum Avoid {
    STAIRS,       // 계단·오르막: 산·산 위 신사·전망 산책로 감점
    LONG_WALK,    // 오래 걷기: 넓은 공원·성터·산책로 감점, 하루 이동 범위를 좁게
    PRICEY_FEE    // 비싼 입장료: 입장료가 2,000엔 넘는 곳 감점
}

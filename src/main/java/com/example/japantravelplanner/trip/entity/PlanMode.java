package com.example.japantravelplanner.trip.entity;

/** 일정 짜는 방식 (11-23 사용자 요청, 11-29 구현) */
public enum PlanMode {
    /** 서버·AI 가 자동으로 짠다 (기본, 지금과 같음) */
    AUTO,
    /** 사용자가 날마다 장소를 넣는다. 서버는 시각·이동·경고·추천만 */
    MANUAL
}

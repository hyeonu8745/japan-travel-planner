package com.example.japantravelplanner.trip.entity;

/** 하루를 시작하는 시각 (11-29 취향). 첫날 비행기 시각이 더 늦으면 그쪽 */
public enum DayStart {
    EARLY(8 * 60 + 30),
    NORMAL(9 * 60 + 30),   // 기본 (지금과 같음)
    LATE(11 * 60);

    private final int minutes;

    DayStart(int minutes) {
        this.minutes = minutes;
    }

    /** 하루 분 */
    public int minutes() {
        return minutes;
    }
}

package com.example.japantravelplanner.admin;

import com.example.japantravelplanner.usage.DayBoundary;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/** 관리자 표의 시각(서버 Clock = UTC 로 저장)을 화면에 보일 한국 시간으로 */
final class AdminTime {

    private AdminTime() {
    }

    static LocalDateTime local(LocalDateTime utc) {
        return utc == null ? null : utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(DayBoundary.DEFAULT_ZONE).toLocalDateTime();
    }
}

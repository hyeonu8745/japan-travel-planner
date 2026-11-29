package com.example.japantravelplanner.admin;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

/** 관리자가 고친 기록 (admin_audit). 고치는 트랜잭션 안에서 같이 남는다 (고치기가 되돌려지면 기록도) */
@Component
@RequiredArgsConstructor
public class AuditLog {

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public void write(Long adminId, String action, String target, String before, String after) {
        jdbc.update("INSERT INTO admin_audit (admin_id, action, target, before_value, after_value, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                adminId, action, target, before, after, LocalDateTime.now(clock));
    }

    /** 최근 기록 (최신 먼저) */
    public List<AdminDto.AuditRow> recent(int limit) {
        return jdbc.query("""
                SELECT a.id, a.admin_id, u.nickname, a.action, a.target, a.before_value, a.after_value, a.created_at
                FROM admin_audit a LEFT JOIN users u ON u.id = a.admin_id
                ORDER BY a.id DESC LIMIT ?
                """, (rs, i) -> new AdminDto.AuditRow(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getString(6), rs.getString(7), AdminTime.local(rs.getObject(8, LocalDateTime.class))), limit);
    }
}

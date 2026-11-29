package com.example.japantravelplanner.user.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * 회원 ({@code users}): 이메일(소문자로 정규화, 유일), 비밀번호 BCrypt 해시, 닉네임.
 */
@Entity
@Table(name = "users")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String email;

    @Column(nullable = false)
    private String password; // 암호화된 비밀번호 저장

    @Column(nullable = false)
    private String nickname;

    /** 권한 (11-29, V16). 관리자 지정은 환경 변수 ADMIN_EMAILS(서버 켤 때) 또는 SQL */
    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 10)
    @Builder.Default
    private UserRole role = UserRole.USER;

    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    public boolean isAdmin() {
        return role == UserRole.ADMIN;
    }

    /** 처음 저장할 때 가입 시각을 넣는다 */
    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
    }
}
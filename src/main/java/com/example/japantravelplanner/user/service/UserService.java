package com.example.japantravelplanner.user.service;

import com.example.japantravelplanner.global.exception.BadRequestException;
import com.example.japantravelplanner.global.exception.ConflictException;
import com.example.japantravelplanner.global.exception.UnauthorizedException;
import com.example.japantravelplanner.global.security.JwtTokenProvider;
import com.example.japantravelplanner.user.dto.LoginRequestDto;
import com.example.japantravelplanner.user.dto.LoginResponseDto;
import com.example.japantravelplanner.user.dto.SignupRequestDto;
import com.example.japantravelplanner.user.dto.SignupResponseDto;
import com.example.japantravelplanner.user.entity.User;
import com.example.japantravelplanner.user.repository.UserRepository;
import com.example.japantravelplanner.user.security.LoginAttemptLimiter;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;

/**
 * 가입과 로그인.
 * - 가입: 이메일 정규화, 중복이면 409 (거의 동시에 가입해도 DB 유일 제약에서 409)
 * - 로그인: 시도 제한(LoginAttemptLimiter) → 비밀번호 확인 → 접근 토큰. 없는 이메일과 틀린 비밀번호는 같은 문구, 같은 응답 시간
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UserService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;
    private final LoginAttemptLimiter loginAttempts;


    /** 회원가입. 이메일을 정규화하고 비밀번호는 BCrypt 로 저장한다. 같은 이메일이면 409 */
    @Transactional
    public SignupResponseDto signup(SignupRequestDto request) {
        String email = normalizeEmail(request.getEmail());

        if (userRepository.existsByEmail(email)) {
            throw new ConflictException("이미 가입된 이메일입니다.");
        }

        User user = User.builder()
                .email(email)
                .password(passwordEncoder.encode(request.getPassword()))
                .nickname(request.getNickname())
                .build();

        User savedUser;
        try {
            // 거의 동시에 같은 이메일로 가입하면 existsByEmail을 둘 다 통과할 수 있음
            // → DB unique 제약에서 걸리는 경우도 409로 응답
            savedUser = userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("이미 가입된 이메일입니다.");
        }

        return SignupResponseDto.builder()
                .id(savedUser.getId())
                .email(savedUser.getEmail())
                .nickname(savedUser.getNickname())
                .build();
    }

    /** 이메일이 없을 때도 비밀번호 확인을 한 번 해서, 응답 시간으로 가입 여부를 알 수 없게 한다 */
    private static final String LOGIN_FAILED = "이메일 또는 비밀번호가 올바르지 않습니다.";

    /** @param clientIp 로그인 시도 제한에 쓰는 요청 주소 */
    public LoginResponseDto login(LoginRequestDto request, String clientIp) {
        String email = normalizeEmail(request.getEmail());
        loginAttempts.checkAllowed(email, clientIp);

        User user = userRepository.findByEmail(email).orElse(null);
        boolean matches = passwordEncoder.matches(request.getPassword(), user == null ? dummyHash() : user.getPassword());
        if (user == null || !matches) {
            loginAttempts.recordFailure(email, clientIp);
            throw new BadRequestException(LOGIN_FAILED);
        }
        loginAttempts.recordSuccess(email, clientIp);

        return toLoginResponse(user);
    }

    /** 갱신 토큰으로 새 접근 토큰. 그사이 사용자가 없어졌으면 다시 로그인 */
    public LoginResponseDto issueAccess(Long userId) {
        return userRepository.findById(userId).map(this::toLoginResponse)
                .orElseThrow(() -> new UnauthorizedException("다시 로그인해주세요."));
    }

    /** 로그인·갱신 응답: 새 접근 토큰 + 사용자 id + 닉네임 */
    private LoginResponseDto toLoginResponse(User user) {
        return LoginResponseDto.builder()
                .accessToken(jwtTokenProvider.createToken(user.getId()))
                .userId(user.getId())
                .nickname(user.getNickname())
                .admin(user.isAdmin())
                .build();
    }

    private volatile String dummyHash;

    /** 없는 이메일로 로그인할 때 비교에 쓰는 가짜 해시 (처음 한 번만 만든다) */
    private String dummyHash() {
        if (dummyHash == null) dummyHash = passwordEncoder.encode("tabimate-no-such-user");
        return dummyHash;
    }

    /** 앞뒤 공백 제거 + 소문자 변환 (Test@Example.com과 test@example.com을 같은 계정으로) */
    private String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
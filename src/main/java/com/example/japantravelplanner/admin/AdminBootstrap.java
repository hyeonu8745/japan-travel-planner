package com.example.japantravelplanner.admin;

import com.example.japantravelplanner.user.entity.UserRole;
import com.example.japantravelplanner.user.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.Locale;

/**
 * 서버를 켤 때 환경 변수 ADMIN_EMAILS(쉼표)에 있는 가입한 계정을 관리자로 (11-29). 목록에서 빼도 권한을 거두지는 않는다 (SQL 로)
 */
@Slf4j
@Component
public class AdminBootstrap implements ApplicationRunner {

    private final UserRepository userRepository;
    private final String emails;

    public AdminBootstrap(UserRepository userRepository, @Value("${app.admin.emails:}") String emails) {
        this.userRepository = userRepository;
        this.emails = emails;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (emails == null || emails.isBlank()) return;
        Arrays.stream(emails.split(",")).map(e -> e.strip().toLowerCase(Locale.ROOT)).filter(e -> !e.isEmpty())
                .forEach(email -> userRepository.findByEmail(email).ifPresent(user -> {
                    if (!user.isAdmin()) {
                        user.setRole(UserRole.ADMIN);
                        log.info("[Admin] 관리자 지정 userId={}", user.getId());
                    }
                }));
    }
}

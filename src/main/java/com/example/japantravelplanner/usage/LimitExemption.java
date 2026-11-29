package com.example.japantravelplanner.usage;

import com.example.japantravelplanner.user.repository.UserRepository;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 관리자는 비용 상한을 받지 않는다 (11-29 사용자 결정). 사용량은 그대로 기록한다.
 * 로그인 실패 잠금은 보안용이라 관리자도 받는다. 권한은 1분 동안 기억 (요청마다 DB 를 보지 않게)
 */
@Component
public class LimitExemption {

    static final long CACHE_SECONDS = 60;

    private final UserRepository userRepository;
    private final Clock clock;
    private final Map<Long, Entry> cache = new ConcurrentHashMap<>();

    private record Entry(boolean admin, Instant at) {
    }

    public LimitExemption(UserRepository userRepository, Clock clock) {
        this.userRepository = userRepository;
        this.clock = clock;
    }

    /** 상한을 건너뛰는 사용자인지 (관리자) */
    public boolean isExempt(Long userId) {
        if (userId == null) return false;
        Instant now = clock.instant();
        Entry e = cache.get(userId);
        if (e == null || e.at().plusSeconds(CACHE_SECONDS).isBefore(now)) {
            boolean admin = userRepository.findById(userId).map(u -> u.isAdmin()).orElse(false);
            if (cache.size() > 10_000) cache.clear();
            e = new Entry(admin, now);
            cache.put(userId, e);
        }
        return e.admin();
    }
}

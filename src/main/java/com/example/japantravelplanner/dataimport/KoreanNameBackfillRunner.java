package com.example.japantravelplanner.dataimport;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * korean-names 프로필로 실행했을 때만 한국어 이름을 미리 만들고 끝난다 (AI 요금이 드는 작업이라 평소엔 안 돈다).
 * 표본: {@code gradlew bootRun --args="--spring.profiles.active=korean-names"} (기본 100곳)
 * 전부: {@code gradlew bootRun --args="--spring.profiles.active=korean-names --app.korean-name-backfill.limit=0"}
 */
@Component
@Profile("korean-names")
@RequiredArgsConstructor
@Slf4j
public class KoreanNameBackfillRunner implements CommandLineRunner {

    private final KoreanNameBackfillJob job;
    private final ApplicationContext context;

    /** 만들고, 건수를 남기고, 프로그램을 끝낸다 (실패하면 종료 코드 1) */
    @Override
    public void run(String... args) {
        int code = 0;
        try {
            KoreanNameBackfillJob.Result r = job.run();
            log.info("[KoreanNames] 끝: 이름 없는 곳 {} · 이번에 물은 곳 {} · 저장 {} · 호출 {}{} · 파일에 남긴 이름 {}",
                    r.targets(), r.asked(), r.made(), r.calls(),
                    r.stoppedAtLimit() ? " · 호출 상한에 닿아 멈춤 (다시 실행하면 이어서)" : "", r.exported());
            // IntelliJ 터미널에서 한글이 많은 마지막 줄이 안 보여서(11-16) 영어·숫자로 한 줄 더
            log.info("[KoreanNames] DONE targets={} asked={} saved={} calls={} exported={}{}",
                    r.targets(), r.asked(), r.made(), r.calls(), r.exported(), r.stoppedAtLimit() ? " STOPPED_AT_LIMIT" : "");
        } catch (RuntimeException e) {
            log.error("[KoreanNames] 중간에 멈춤 — 저장된 이름은 남는다. 다시 실행하면 이어서 한다", e);
            log.error("[KoreanNames] FAILED (saved so far is kept, run again to continue)");
            code = 1;
        }
        int exit = code;
        System.exit(SpringApplication.exit(context, () -> exit));
    }
}

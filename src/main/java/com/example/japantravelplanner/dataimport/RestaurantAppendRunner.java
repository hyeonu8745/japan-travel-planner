package com.example.japantravelplanner.dataimport;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * restaurant-append 프로필로 실행했을 때만 타베로그 식당을 더하고 끝난다 (12-04). import 프로필과 달리 아무것도 지우지 않는다.
 * 실행: {@code gradlew bootRun --args="--spring.profiles.active=restaurant-append"}
 */
@Component
@Profile("restaurant-append")
@RequiredArgsConstructor
@Slf4j
public class RestaurantAppendRunner implements CommandLineRunner {

    private final ExpansionDataImporter importer;
    private final ApplicationContext context;

    @Override
    public void run(String... args) {
        int code = 0;
        try {
            ExpansionDataImporter.AppendResult r = importer.appendTabelog();
            log.info("[Import] APPEND DONE file={} added={} skipped={} koreanNames={}",
                    r.inFile(), r.added(), r.skipped(), r.koreanNames());
        } catch (RuntimeException e) {
            log.error("[Import] APPEND FAILED (nothing changed)", e);
            code = 1;
        }
        int exit = code;
        System.exit(SpringApplication.exit(context, () -> exit));
    }
}

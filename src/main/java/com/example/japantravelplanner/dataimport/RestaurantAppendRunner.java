package com.example.japantravelplanner.dataimport;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * restaurant-append 프로필로 실행했을 때만 타베로그 식당과 새 관광지를 더하고 끝난다 (12-04). import 프로필과 달리 아무것도 지우지 않는다.
 * 관광지: osm_id 가 없던 곳만 넣고, 이미 있는 곳은 비어 있는 한국어 이름만 채운다.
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
            ExpansionDataImporter.AttractionAppendResult at = importer.appendAttractions();
            log.info("[Import] APPEND DONE file={} added={} skipped={} koreanNames={} attractionsAdded={} attractionNamesKo={}",
                    r.inFile(), r.added(), r.skipped(), r.koreanNames(), at.added(), at.koreanNames());
        } catch (RuntimeException e) {
            log.error("[Import] APPEND FAILED (nothing changed)", e);
            code = 1;
        }
        int exit = code;
        System.exit(SpringApplication.exit(context, () -> exit));
    }
}

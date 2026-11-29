package com.example.japantravelplanner.dataimport;

import com.example.japantravelplanner.itinerary.naming.KoreanNameTranslator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 추천 목록·검색·교체 후보가 처음부터 한국어로 나오게, 한국어 이름을 미리 한 번에 만든다 (11-26 사용자 결정).
 * <ul>
 *   <li>대상: 평점 있는 식당 + 후보가 되는 관광지(인기도 1 이상·꼭 가는 곳·리뷰 100 이상, 폐업 제외) 중 이름이 없는 곳</li>
 *   <li>규칙·모델은 일정에 쓸 때와 같다 (KoreanNameTranslator). 규칙을 어긴 이름은 버리고 그곳은 다음에 다시</li>
 *   <li>묶음마다 바로 저장 → 중간에 멈춰도 다시 실행하면 이어서. 호출 상한에 닿으면 멈춘다</li>
 *   <li>끝나면 만든 이름 전체를 keep 폴더 names_ko.csv 로 남긴다 (데이터를 다시 가져와도 다시 붙이려고)</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class KoreanNameBackfillJob {

    /** 관광지는 후보가 되는 곳만 (점수·후보 계산과 같은 기준) */
    static final String ATTRACTION_TARGETS = "SELECT id, name FROM public.attractions WHERE name_ko IS NULL "
            + "AND (popularity >= 1 OR must_see OR review_cnt >= 100) AND COALESCE(google_match_status, '') <> 'CLOSED' "
            + "ORDER BY must_see DESC, popularity DESC NULLS LAST, id";
    /** 식당은 평점 있는 곳 (체인점은 브랜드 한국어 이름을 쓴다) */
    static final String RESTAURANT_TARGETS = "SELECT id, name FROM public.restaurants WHERE name_ko IS NULL "
            + "AND rating_val IS NOT NULL ORDER BY review_cnt DESC NULLS LAST, id";

    private final JdbcTemplate jdbc;
    private final KoreanNameTranslator translator;
    private final KoreanNameBackfillProperties props;
    private final DataImportProperties importProps;
    private final com.example.japantravelplanner.itinerary.naming.KoreanNameProperties nameProps;

    /** 실행 결과 */
    public record Result(int targets, int asked, int made, int calls, boolean stoppedAtLimit, int exported) {
    }

    /** 만들 곳을 모으고, 묶음으로 나눠 동시에 묻고, 받은 이름을 바로 저장한다 */
    public Result run() {
        Map<String, String> targets = targets();
        int total = targets.size();
        List<Map<String, String>> chunks = chunks(targets, nameProps.getMaxPerCall(),
                props.getLimit() > 0 ? props.getLimit() : Integer.MAX_VALUE);
        boolean stopped = chunks.size() > props.getMaxCalls();
        List<Map<String, String>> work = stopped ? chunks.subList(0, props.getMaxCalls()) : chunks;
        int asking = work.stream().mapToInt(Map::size).sum();
        log.info("[KoreanNames] 이름 없는 곳 {}곳 중 이번에 {}곳 ({}번 호출, 동시 {}). 고급 모델 사용: {}",
                total, asking, work.size(), props.getParallel(), nameProps.isUseAdvancedModel());
        log.info("[KoreanNames] START targets={} asking={} calls={}", total, asking, work.size());

        AtomicInteger made = new AtomicInteger();
        AtomicInteger done = new AtomicInteger();
        List<String[]> madeRows = java.util.Collections.synchronizedList(new ArrayList<>());
        try (ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, props.getParallel()))) {
            List<Future<?>> futures = new ArrayList<>();
            for (Map<String, String> chunk : work) {
                futures.add(pool.submit(() -> {
                    Map<String, String> names = translator.translate(chunk, props.getTimeoutSeconds());
                    made.addAndGet(save(names));
                    names.forEach((k, ko) -> madeRows.add(new String[]{k, chunk.get(k), ko}));
                    int n = done.incrementAndGet();
                    if (n % 10 == 0 || n == work.size()) {
                        log.info("[KoreanNames] {}/{}번 호출 끝, 지금까지 {}곳 저장", n, work.size(), made.get());
                    }
                }));
            }
            for (Future<?> f : futures) {
                try {
                    f.get();
                } catch (Exception e) {
                    log.warn("[KoreanNames] 묶음 하나 실패 (그곳들은 다음 실행 때 다시): {}", e.getMessage());
                }
            }
        }
        writeMade(madeRows);
        int exported = export();
        return new Result(total, asking, made.get(), work.size(), stopped, exported);
    }

    /** "a12" = 관광지 12, "r34" = 식당 34 → 원래 이름 (관광지 먼저) */
    Map<String, String> targets() {
        Map<String, String> names = new LinkedHashMap<>();
        jdbc.query(ATTRACTION_TARGETS, rs -> { names.put("a" + rs.getLong("id"), rs.getString("name")); });
        jdbc.query(RESTAURANT_TARGETS, rs -> { names.put("r" + rs.getLong("id"), rs.getString("name")); });
        return names;
    }

    /** 순서대로 size 개씩 나눈다 (전체 limit 개까지) */
    static List<Map<String, String>> chunks(Map<String, String> names, int size, int limit) {
        List<Map<String, String>> chunks = new ArrayList<>();
        Map<String, String> current = new LinkedHashMap<>();
        int count = 0;
        for (Map.Entry<String, String> e : names.entrySet()) {
            if (count >= limit) break;
            current.put(e.getKey(), e.getValue());
            count++;
            if (current.size() == size) {
                chunks.add(current);
                current = new LinkedHashMap<>();
            }
        }
        if (!current.isEmpty()) chunks.add(current);
        return chunks;
    }

    /** 받은 이름 저장 (이미 이름이 있는 곳은 그대로) */
    int save(Map<String, String> names) {
        int saved = 0;
        for (Map.Entry<String, String> e : names.entrySet()) {
            String table = e.getKey().charAt(0) == 'a' ? "attractions" : "restaurants";
            saved += jdbc.update("UPDATE public." + table + " SET name_ko = ? WHERE id = ? AND name_ko IS NULL",
                    e.getValue(), Long.parseLong(e.getKey().substring(1)));
        }
        return saved;
    }

    /** 이번에 만든 이름 (확인용, 탭 구분: 키 · 원래 이름 · 한국어 이름) */
    private void writeMade(List<String[]> rows) {
        try {
            Path file = Path.of(props.getSampleFile());
            if (file.getParent() != null) Files.createDirectories(file.getParent());
            List<String> lines = new ArrayList<>(List.of("key\tname\tname_ko"));
            rows.forEach(r -> lines.add(String.join("\t", r[0], r[1], r[2])));
            Files.write(file, lines, StandardCharsets.UTF_8);
            log.info("[KoreanNames] 이번에 만든 이름 {}곳 → {}", rows.size(), file);
        } catch (IOException e) {
            log.warn("[KoreanNames] 확인용 파일을 못 씀: {}", e.getMessage());
        }
    }

    /**
     * 만든 이름 전체를 keep 폴더에 남긴다. 다시 가져오기(import)는 DB 를 비우므로 id 대신 바뀌지 않는 키를 쓴다:
     * 식당 = store_id, 관광지 = osm_id (없으면 Google place_id)
     */
    int export() {
        List<String> lines = new ArrayList<>(List.of("kind,key,name_ko"));
        jdbc.query("SELECT store_id, name_ko FROM public.restaurants WHERE name_ko IS NOT NULL AND store_id IS NOT NULL ORDER BY store_id",
                rs -> { lines.add(csvLine("r", rs.getString(1), rs.getString(2))); });
        jdbc.query("SELECT COALESCE(osm_id, place_id), name_ko FROM public.attractions WHERE name_ko IS NOT NULL "
                        + "AND COALESCE(osm_id, place_id) IS NOT NULL ORDER BY 1",
                rs -> { lines.add(csvLine("a", rs.getString(1), rs.getString(2))); });
        Path file = Path.of(importProps.getKeepDir(), props.getExportFileName());
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, lines, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("한국어 이름 파일을 못 씀: " + file, e);
        }
        log.info("[KoreanNames] 한국어 이름 {}곳을 {} 에 남김 (다시 가져오기 때 다시 붙임)", lines.size() - 1, file);
        return lines.size() - 1;
    }

    /** CSV 한 줄 (쉼표·따옴표가 있으면 따옴표로 감싼다) */
    static String csvLine(String... values) {
        List<String> out = new ArrayList<>();
        for (String v : values) {
            String s = v == null ? "" : v;
            out.add(s.contains(",") || s.contains("\"") ? "\"" + s.replace("\"", "\"\"") + "\"" : s);
        }
        return String.join(",", out);
    }
}

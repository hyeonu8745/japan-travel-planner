package com.example.japantravelplanner.dataimport;

import com.example.japantravelplanner.global.util.CsvParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 한국어 이름 미리 만들기 (11-29): 묶음 나누기, 남기는 파일, 다시 가져오기 때 다시 붙이기 */
class KoreanNameBackfillTest {

    private static Map<String, String> names(int n) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) m.put("r" + i, "店" + i);
        return m;
    }

    @Test
    void 정해진_수씩_나누고_전체_상한까지만() {
        List<Map<String, String>> chunks = KoreanNameBackfillJob.chunks(names(130), 60, Integer.MAX_VALUE);
        assertThat(chunks).extracting(Map::size).containsExactly(60, 60, 10);

        List<Map<String, String>> sample = KoreanNameBackfillJob.chunks(names(130), 60, 100);
        assertThat(sample).extracting(Map::size).containsExactly(60, 40);
        assertThat(sample.get(0).keySet()).first().isEqualTo("r0");   // 순서 유지 (관광지·리뷰 많은 식당 먼저)
    }

    @Test
    void 쉼표나_따옴표가_있는_이름도_CSV로_되읽힌다() {
        String line = KoreanNameBackfillJob.csvLine("r", "13001234", "스시 \"긴자\", 본점");
        assertThat(CsvParser.parseLine(line)).containsExactly("r", "13001234", "스시 \"긴자\", 본점");
    }

    @Test
    void 다시_가져오기_때_store_id와_osm_id로_다시_붙인다(@TempDir Path dir) throws Exception {
        Files.write(dir.resolve("names_ko.csv"), List.of("kind,key,name_ko", "r,13001234,스시 긴자",
                "a,way/123,기요미즈데라", "r,,빈 키"), StandardCharsets.UTF_8);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.batchUpdate(anyString(), anyList())).thenReturn(new int[]{1});
        DataImportProperties props = new DataImportProperties();
        props.setKeepDir(dir.toString());
        ExpansionDataImporter importer = new ExpansionDataImporter(jdbc, mock(PlatformTransactionManager.class), props);

        assertThat(importer.reattachKoreanNames()).isEqualTo(2);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Object[]>> restaurants = ArgumentCaptor.forClass(List.class);
        verify(jdbc).batchUpdate(eq("UPDATE public.restaurants SET name_ko = ? WHERE store_id = ? AND name_ko IS NULL"),
                restaurants.capture());
        assertThat(restaurants.getValue()).singleElement().satisfies(r -> assertThat(r).containsExactly("스시 긴자", "13001234"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Object[]>> attractions = ArgumentCaptor.forClass(List.class);
        verify(jdbc).batchUpdate(eq("UPDATE public.attractions SET name_ko = ? WHERE (osm_id = ? OR place_id = ?) AND name_ko IS NULL"),
                attractions.capture());
        assertThat(attractions.getValue()).singleElement()
                .satisfies(a -> assertThat(a).containsExactly("기요미즈데라", "way/123", "way/123"));
    }

    @Test
    void 파일이_없으면_건너뛴다(@TempDir Path dir) {
        DataImportProperties props = new DataImportProperties();
        props.setKeepDir(dir.toString());
        ExpansionDataImporter importer = new ExpansionDataImporter(mock(JdbcTemplate.class), mock(PlatformTransactionManager.class), props);
        assertThat(importer.reattachKoreanNames()).isZero();
    }
}

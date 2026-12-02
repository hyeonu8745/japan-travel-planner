package com.example.japantravelplanner.admin;

import com.example.japantravelplanner.global.exception.BadRequestException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** 관리자 꼭 가는 곳 목록: 212곳을 한 번에 받을 수 있게 최대 500 (12-02) */
class AdminAttractionSearchTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final AdminAttractionService service = new AdminAttractionService(jdbc, mock(AuditLog.class));

    @Test
    void 꼭_가는_곳만_500개까지_한_번에_받는다() {
        service.search(null, null, true, 500);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), args.capture());
        assertThat(sql.getValue()).contains("coalesce(a.must_see, false) = ?").endsWith("LIMIT ?");
        assertThat(args.getValue()).containsExactly(true, 500);
    }

    @Test
    void 개수가_범위를_벗어나면_400() {
        assertThatThrownBy(() -> service.search(null, null, null, 501)).isInstanceOf(BadRequestException.class)
                .hasMessageContaining("500");
        assertThatThrownBy(() -> service.search(null, null, null, 0)).isInstanceOf(BadRequestException.class);
    }

    @Test
    void 도시와_검색어로_좁힌다() {
        service.search("OSAKA", "성", null, 50);

        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).query(anyString(), any(RowMapper.class), args.capture());
        assertThat(args.getValue()).containsExactly("OSAKA", "%성%", "%성%", "%성%", 50);
    }
}

package com.example.japantravelplanner.global.config;

import com.example.japantravelplanner.usage.UsageContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

/** 요청 번호 (11-29) */
class TraceIdFilterTest {

    @Test
    void 요청마다_번호를_만들어_로그_문맥과_응답_헤더에_넣고_끝나면_지운다() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        AtomicReference<String> seen = new AtomicReference<>();

        new TraceIdFilter().doFilterInternal(request, response, (req, res) -> seen.set(TraceIdFilter.current()));

        assertThat(seen.get()).matches("[a-z2-9]{8}");
        verify(response).setHeader("X-Trace-Id", seen.get());
        assertThat(MDC.get("traceId")).isNull();
    }

    @Test
    void 프론트가_보낸_번호는_형식이_맞을_때만_쓴다() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        AtomicReference<String> seen = new AtomicReference<>();
        when(request.getHeader("X-Trace-Id")).thenReturn("front-1234");
        new TraceIdFilter().doFilterInternal(request, response, (req, res) -> seen.set(TraceIdFilter.current()));
        assertThat(seen.get()).isEqualTo("front-1234");

        when(request.getHeader("X-Trace-Id")).thenReturn("<script>");
        new TraceIdFilter().doFilterInternal(request, response, (req, res) -> seen.set(TraceIdFilter.current()));
        assertThat(seen.get()).matches("[a-z2-9]{8}");
    }

    @Test
    void 다른_스레드로_넘긴_일에도_같은_번호가_찍힌다() throws Exception {
        MDC.put("traceId", "abcd2345");
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            assertThat(pool.submit(UsageContext.callable(() -> MDC.get("traceId"))).get()).isEqualTo("abcd2345");
        } finally {
            MDC.clear();
        }
    }
}

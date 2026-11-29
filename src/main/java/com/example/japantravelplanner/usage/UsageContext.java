package com.example.japantravelplanner.usage;

import java.util.concurrent.Callable;
import java.util.function.Supplier;

/**
 * 지금 요청의 사용자·여행·기능 (사용량 기록용). UsageInterceptor 가 요청마다 채우고 지운다.
 * 다른 스레드로 넘기는 일(리뷰 분석·포스터·이름 번역)은 callable·supplier·runnable 로 감싸서 넘긴다. 서버 혼자 하는 일(가져오기·일괄 작업)은 비어 있다.
 *
 * @param feature 컨트롤러.메서드 (예: ItineraryController.generate)
 */
public record UsageContext(Long userId, Long tripId, String feature) {

    private static final ThreadLocal<UsageContext> CURRENT = new ThreadLocal<>();
    public static final UsageContext NONE = new UsageContext(null, null, null);

    public static UsageContext current() {
        UsageContext c = CURRENT.get();
        return c == null ? NONE : c;
    }

    static void set(UsageContext context) {
        if (context == null) CURRENT.remove();
        else CURRENT.set(context);
    }

    static void clear() {
        CURRENT.remove();
    }

    /** 지금 문맥을 다른 스레드에서도 쓰게 */
    public static <T> Callable<T> callable(Callable<T> work) {
        UsageContext captured = current();
        java.util.Map<String, String> mdc = org.slf4j.MDC.getCopyOfContextMap();
        return () -> {
            UsageContext before = CURRENT.get();
            java.util.Map<String, String> mdcBefore = org.slf4j.MDC.getCopyOfContextMap();
            set(captured);
            setMdc(mdc);
            try {
                return work.call();
            } finally {
                set(before);
                setMdc(mdcBefore);
            }
        };
    }

    /** 로그 문맥(traceId·userId)도 같이 넘긴다 */
    private static void setMdc(java.util.Map<String, String> map) {
        if (map == null) org.slf4j.MDC.clear();
        else org.slf4j.MDC.setContextMap(map);
    }

    public static <T> Supplier<T> supplier(Supplier<T> work) {
        UsageContext captured = current();
        java.util.Map<String, String> mdc = org.slf4j.MDC.getCopyOfContextMap();
        return () -> {
            UsageContext before = CURRENT.get();
            java.util.Map<String, String> mdcBefore = org.slf4j.MDC.getCopyOfContextMap();
            set(captured);
            setMdc(mdc);
            try {
                return work.get();
            } finally {
                set(before);
                setMdc(mdcBefore);
            }
        };
    }

    public static Runnable runnable(Runnable work) {
        UsageContext captured = current();
        java.util.Map<String, String> mdc = org.slf4j.MDC.getCopyOfContextMap();
        return () -> {
            UsageContext before = CURRENT.get();
            java.util.Map<String, String> mdcBefore = org.slf4j.MDC.getCopyOfContextMap();
            set(captured);
            setMdc(mdc);
            try {
                work.run();
            } finally {
                set(before);
                setMdc(mdcBefore);
            }
        };
    }

    /** 정해진 문맥으로 실행 (서버 일괄 작업에서 기능 이름 붙이기, 테스트) */
    public static <T> T with(UsageContext context, Supplier<T> work) {
        UsageContext before = CURRENT.get();
        set(context);
        try {
            return work.get();
        } finally {
            set(before);
        }
    }
}

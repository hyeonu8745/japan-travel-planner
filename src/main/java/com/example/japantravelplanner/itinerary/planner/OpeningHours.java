package com.example.japantravelplanner.itinerary.planner;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 관광지 영업시간 글자(OSM opening_hours 모양) → 그날 여는 시간 (12-04 동선 점검: 일정이 영업시간을 보지 않아
 * 영업시간이 있는 방문의 14%가 문 닫은 뒤 도착했다. 예: 四天王寺 18:45 도착, 16:30 닫음).
 * <p>
 * 데이터에 있는 모양만 읽는다: "Mo-Su 09:00-17:00", "Tu-Su 10:00-18:00; Mo off", "Mar 15-Sep 30 Mo-Su 06:00-18:00; ...",
 * "Dec 29-Jan 03 off", "Feb-Nov 09:00-16:45", "Tu-Th, Sa-Su 10:00-17:00; Fr 10:00-20:00", "24/7".
 * 규칙은 앞에서부터 읽고 그날에 맞는 뒤 규칙이 앞 규칙을 덮는다. 연도가 붙은 규칙·몇째 주 요일(Fr[3])·공휴일(PH)은 건너뛴다.
 * 읽을 수 없으면 '모름'(제한 없음)
 */
public final class OpeningHours {

    /** 그날 여는 시간 (분, 자정 기준. 닫는 시각이 자정을 넘으면 1440 이상) */
    public record Interval(int open, int close) {
    }

    private static final String MON = "(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)";
    private static final List<String> MONTHS = List.of("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec");
    private static final List<String> DAYS = List.of("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su");
    private static final Pattern MONTH_RANGE = Pattern.compile(
            "^(" + MON + ")(?:\\s+(\\d{1,2}))?(?:\\s*-\\s*(?:(" + MON + ")(?:\\s+(\\d{1,2}))?|(\\d{1,2})))?\\s+");
    private static final String DAY_TOKEN = "(?:Mo|Tu|We|Th|Fr|Sa|Su|PH)(?:\\[[^\\]]*\\])?";
    private static final Pattern WEEKDAYS = Pattern.compile(
            "^(" + DAY_TOKEN + "(?:\\s*[-,]\\s*" + DAY_TOKEN + ")*)\\s+");
    private static final Pattern TIME = Pattern.compile("(\\d{1,2}):(\\d{2})\\s*-\\s*(\\d{1,2}):(\\d{2})");

    private OpeningHours() {
    }

    /**
     * @return 비어 있으면 모름. 값이 빈 목록이면 그날 쉰다
     */
    public static Optional<List<Interval>> on(String text, LocalDate date) {
        if (text == null || text.isBlank() || date == null) return Optional.empty();
        String all = text.replaceAll("\"[^\"]*\"", " ").trim();
        if (all.equals("24/7")) return Optional.of(List.of(new Interval(0, 24 * 60)));
        List<Interval> result = null;
        boolean matched = false;
        for (String raw : splitRules(all)) {
            String rule = raw.trim();
            if (rule.isEmpty() || rule.matches(".*\\b\\d{4}\\b.*")) continue;   // 연도가 붙은 규칙 (공사 휴관 등)
            if (rule.equals("24/7")) {
                result = List.of(new Interval(0, 24 * 60));
                matched = true;
                continue;
            }
            // ① 달 범위
            Matcher m = MONTH_RANGE.matcher(rule + " ");
            if (m.find() && m.start() == 0) {
                if (!inMonths(m, date)) continue;
                rule = (rule + " ").substring(m.end()).trim();
            }
            // ② 요일
            Matcher w = WEEKDAYS.matcher(rule + " ");
            if (w.find() && w.start() == 0) {
                Boolean ok = inWeekdays(w.group(1), date);
                if (ok == null || !ok) continue;
                rule = (rule + " ").substring(w.end()).trim();
            }
            // ③ 시간 또는 쉬는 날
            if (rule.equals("off") || rule.equals("closed")) {
                result = List.of();
                matched = true;
                continue;
            }
            List<Interval> times = new ArrayList<>();
            Matcher t = TIME.matcher(rule);
            int consumed = 0;
            while (t.find()) {
                if (!rule.substring(consumed, t.start()).replaceAll("[,\\s+]", "").isEmpty()) {
                    times = null;
                    break;
                }
                int open = Integer.parseInt(t.group(1)) * 60 + Integer.parseInt(t.group(2));
                int close = Integer.parseInt(t.group(3)) * 60 + Integer.parseInt(t.group(4));
                if (close <= open) close += 24 * 60;   // 자정 넘김
                times.add(new Interval(open, close));
                consumed = t.end();
            }
            if (times == null || times.isEmpty() || !rule.substring(consumed).replaceAll("[,\\s+]", "").isEmpty()) continue;   // 읽을 수 없는 규칙
            result = List.copyOf(times);
            matched = true;
        }
        return matched ? Optional.of(result) : Optional.empty();
    }

    /**
     * 세미콜론으로 나누고, 한 규칙 안에서 시간 뒤 쉼표로 이어진 다른 요일 묶음도 나눈다
     * ("Tu-Th 10:00-17:00, Fr 10:00-20:00" → 두 규칙). 요일 사이 쉼표("Tu-Th, Sa-Su")는 그대로
     */
    static List<String> splitRules(String text) {
        List<String> out = new ArrayList<>();
        for (String part : text.split(";")) {
            for (String piece : part.split("(?<=\\d)\\s*,\\s*(?=(?:Mo|Tu|We|Th|Fr|Sa|Su)\\b)")) out.add(piece);
        }
        return out;
    }

    private static boolean inMonths(Matcher m, LocalDate date) {
        int fromMonth = MONTHS.indexOf(m.group(1)) + 1;
        int fromDay = m.group(2) == null ? 1 : Integer.parseInt(m.group(2));
        int toMonth, toDay;
        if (m.group(3) != null) {
            toMonth = MONTHS.indexOf(m.group(3)) + 1;
            toDay = m.group(4) == null ? 31 : Integer.parseInt(m.group(4));
        } else if (m.group(5) != null) {   // "Dec 29-31"
            toMonth = fromMonth;
            toDay = Integer.parseInt(m.group(5));
        } else {   // 달 하나 ("Dec", "Dec 31")
            toMonth = fromMonth;
            toDay = m.group(2) == null ? 31 : fromDay;
        }
        int from = fromMonth * 100 + fromDay, to = toMonth * 100 + toDay, x = date.getMonthValue() * 100 + date.getDayOfMonth();
        return from <= to ? x >= from && x <= to : x >= from || x <= to;
    }

    /** 요일 묶음에 그날이 들어가는지. 공휴일·몇째 주만 있는 묶음이면 false, 읽을 수 없으면 null */
    private static Boolean inWeekdays(String spec, LocalDate date) {
        int today = date.getDayOfWeek().getValue() - 1;   // 월 = 0
        boolean any = false;
        for (String group : spec.split(",")) {
            String g = group.trim();
            if (g.isEmpty() || g.startsWith("PH") || g.contains("[")) continue;
            String[] ends = g.split("-");
            int a = DAYS.indexOf(ends[0].trim());
            int b = ends.length > 1 ? DAYS.indexOf(ends[1].trim()) : a;
            if (a < 0 || b < 0) return null;
            boolean in = a <= b ? today >= a && today <= b : today >= a || today <= b;
            any |= in;
        }
        return any;
    }
}

package com.example.japantravelplanner.itinerary.planner;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OpeningHoursTest {

    private static final LocalDate MON = LocalDate.of(2026, 12, 7);   // 월요일
    private static final LocalDate FRI = LocalDate.of(2026, 12, 11);

    private static List<OpeningHours.Interval> on(String text, LocalDate date) {
        return OpeningHours.on(text, date).orElse(null);
    }

    @Test
    void 매일_같은_시간() {
        assertThat(on("Mo-Su 09:00-17:00", MON)).containsExactly(new OpeningHours.Interval(540, 1020));
        assertThat(on("08:30-16:30", MON)).containsExactly(new OpeningHours.Interval(510, 990));
    }

    @Test
    void 쉬는_요일() {
        assertThat(on("Tu-Su 10:00-18:00; Mo off", MON)).isEmpty();
        assertThat(on("Tu-Su 10:00-18:00", MON)).isNull();   // 월요일 규칙이 없으면 모름
        assertThat(on("Mo off; Tu-Su 09:00-16:30", FRI)).containsExactly(new OpeningHours.Interval(540, 990));
        assertThat(on("We-Mo 09:00-17:00; Tu off", MON)).hasSize(1);   // 수~월은 월요일을 지나간다
    }

    @Test
    void 철마다_다른_시간() {
        String heian = "Mar 15-Sep 30 Mo-Su 06:00-18:00; Oct 01-Oct 31 Mo-Su 06:00-17:30; Nov 01-Feb 14 Mo-Su 06:00-17:00; Feb 15-Mar 14 Mo-Su 06:00-17:30";
        assertThat(on(heian, MON)).containsExactly(new OpeningHours.Interval(360, 1020));
        assertThat(on("Feb-Nov 09:00-16:45; Dec-Jan 09:00-16:15", MON)).containsExactly(new OpeningHours.Interval(540, 975));
        assertThat(on("Mo-Su 09:00-17:00; Dec 29-Jan 01 off", LocalDate.of(2026, 12, 30))).isEmpty();
        assertThat(on("Tu-Su 09:00-16:30; Mo off; Dec 29-31 off", LocalDate.of(2026, 12, 30))).isEmpty();
    }

    @Test
    void 요일_묶음이_여럿() {
        assertThat(on("Su-Th 10:00-18:00; Fr-Sa 10:00-20:00", FRI)).containsExactly(new OpeningHours.Interval(600, 1200));
        assertThat(on("Tu-Th, Sa-Su 10:00-17:00; Fr 10:00-20:00", FRI)).containsExactly(new OpeningHours.Interval(600, 1200));
        assertThat(on("Tu-Th 10:00-17:00, Fr 10:00-20:00, Sa-Su 10:00-17:00", FRI)).containsExactly(new OpeningHours.Interval(600, 1200));
        assertThat(on("Mo-Su 10:00-14:00, 17:00-22:00", MON)).hasSize(2);
    }

    @Test
    void 하루_종일과_읽을_수_없는_것() {
        assertThat(on("24/7", MON)).containsExactly(new OpeningHours.Interval(0, 1440));
        assertThat(on("Tu-Su 09:00-17:00; 2022 Jan-2025 Dec closed \"closed due to renovation\"", FRI)).hasSize(1);
        assertThat(on("sunrise-sunset", MON)).isNull();
        assertThat(on(null, MON)).isNull();
        assertThat(on("Tu-Su 10:00-17:00; Mo,PH off", MON)).isEmpty();
        assertThat(on("Mo-Su 09:30-22:30", MON)).containsExactly(new OpeningHours.Interval(570, 1350));
    }
}

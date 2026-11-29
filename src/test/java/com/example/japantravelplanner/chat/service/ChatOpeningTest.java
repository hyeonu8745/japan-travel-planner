package com.example.japantravelplanner.chat.service;

import com.example.japantravelplanner.trip.entity.Interest;
import com.example.japantravelplanner.trip.entity.Trip;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 첫 인사와 대화를 끊지 않기 (10-10 화면에서 발견: AI가 먼저 묻지 않고, 첫 답에서 대화를 끝냄) */
class ChatOpeningTest {

    @Test
    void 첫_인사는_여행_기간과_관심사를_짚고_음식_질문으로_끝난다() {
        Trip trip = Trip.builder().startDate(LocalDate.of(2026, 10, 12)).endDate(LocalDate.of(2026, 10, 18))
                .interests(List.of(Interest.FOOD, Interest.NIGHT_VIEW)).build();

        String greeting = ChatGreeting.of(trip);

        assertThat(greeting).startsWith("안녕하세요! TabiMate예요. 6박 7일 여행")
                .contains("관심사(현지 음식, 야경)")
                .endsWith(ChatGreeting.FIRST_QUESTION);
    }

    @Test
    void 관심사가_없으면_관심사_문장_없이_인사한다() {
        Trip trip = Trip.builder().startDate(LocalDate.of(2026, 10, 12)).endDate(LocalDate.of(2026, 10, 13)).build();

        assertThat(ChatGreeting.of(trip)).contains("1박 2일").doesNotContain("관심사")
                .endsWith(ChatGreeting.FIRST_QUESTION);
    }

    @Test
    void 준비_전인데_질문_없이_끝나면_다음_질문을_붙인다() {
        String reply = "조용한 분위기를 선호하시는군요. 취향이 잘 전달되었습니다!";

        assertThat(ReplyFlow.keepGoing(reply, false, false))
                .isEqualTo(reply + "\n\n" + ReplyFlow.FOLLOW_UP);
    }

    @Test
    void 질문으로_끝나거나_준비가_됐거나_생성을_원하면_그대로() {
        String question = "조용한 곳 위주로 볼게요. 첫날 숙소에는 몇 시쯤 도착하세요?";
        String done = "알겠습니다. 일정을 만들어드릴게요.";

        assertThat(ReplyFlow.keepGoing(question, false, false)).isEqualTo(question);
        assertThat(ReplyFlow.keepGoing(done, true, false)).isEqualTo(done);
        assertThat(ReplyFlow.keepGoing(done, false, true)).isEqualTo(done);
    }

    @Test
    void 전각_물음표로_끝나도_질문으로_본다() {
        String reply = "좋아요. 첫날 몇 시쯤 도착하세요？";

        assertThat(ReplyFlow.keepGoing(reply, false, false)).isEqualTo(reply);
    }

    @Test
    void 피할_음식은_음식_이름마다_따로_적게_한다() {
        // 10-11 여행 9: "라멘은 너무 짜서 빼주세요"가 FOOD_AVOID "너무 짠 음식"으로만 저장돼 라멘이 점심으로 나왔다
        assertThat(com.example.japantravelplanner.chat.ai.PreferencePrompt.INSTRUCTIONS)
                .contains("FOOD_AVOID \"라멘 (너무 짜서)\"");
    }

    @Test
    void 숙소_주소로_도시를_알면_첫_인사에_도시_이름을_넣는다() {
        com.example.japantravelplanner.trip.entity.Trip osaka = com.example.japantravelplanner.trip.entity.Trip.builder()
                .startDate(java.time.LocalDate.of(2026, 12, 1)).endDate(java.time.LocalDate.of(2026, 12, 4))
                .accommodationName("호텔").accommodationAddress("大阪府大阪市北区梅田").build();
        com.example.japantravelplanner.trip.entity.Trip unknown = com.example.japantravelplanner.trip.entity.Trip.builder()
                .startDate(java.time.LocalDate.of(2026, 12, 1)).endDate(java.time.LocalDate.of(2026, 12, 4))
                .accommodationName("Hotel Gracery").build();

        assertThat(ChatGreeting.of(osaka)).contains("3박 4일 오사카 여행 일정");
        assertThat(ChatGreeting.of(unknown)).contains("3박 4일 여행 일정").doesNotContain("도쿄");
    }

    @Test
    void 조건_화면에서_취향을_골랐으면_다시_묻지_않고_음식을_받았으면_가고_싶은_곳부터() {
        var withFood = com.example.japantravelplanner.trip.entity.TripTaste.builder()
                .companion(com.example.japantravelplanner.trip.entity.Companion.KIDS).foodLikes("라멘").build();
        var noFood = com.example.japantravelplanner.trip.entity.TripTaste.builder()
                .companion(com.example.japantravelplanner.trip.entity.Companion.KIDS).build();
        Trip a = Trip.builder().startDate(LocalDate.of(2026, 10, 12)).endDate(LocalDate.of(2026, 10, 13)).taste(withFood).build();
        Trip b = Trip.builder().startDate(LocalDate.of(2026, 10, 12)).endDate(LocalDate.of(2026, 10, 13)).taste(noFood).build();

        assertThat(ChatGreeting.of(a)).contains("알려주신 관심사와 취향은 그대로 반영").endsWith(ChatGreeting.WISH_QUESTION);
        assertThat(ChatGreeting.of(b)).endsWith(ChatGreeting.FIRST_QUESTION);
    }

    @Test
    void AI_에는_고른_취향만_적어_준다() {
        var taste = com.example.japantravelplanner.trip.entity.TripTaste.builder()
                .companion(com.example.japantravelplanner.trip.entity.Companion.PARENTS)
                .avoids(com.example.japantravelplanner.trip.entity.TripTaste.joinAvoids(
                        java.util.Set.of(com.example.japantravelplanner.trip.entity.Avoid.STAIRS)))
                .drinks(false).foodAvoids("날생선").build();

        assertThat(ChatService.describeTaste(Trip.builder().taste(taste).build()))
                .isEqualTo("동행: 부모님 / 피하고 싶은 것: 계단·오르막 / 술: 안 마심 / 피하는 음식: 날생선");
        assertThat(ChatService.describeTaste(Trip.builder().build())).isEqualTo("고르지 않음");
    }
}

package com.example.japantravelplanner.chat.service;

import com.example.japantravelplanner.trip.entity.ConstraintCategory;
import com.example.japantravelplanner.trip.entity.PreferenceConstraint;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 분위기 질문 빼기 (12-02 나고야 대화: 지시문으로 막았는데도 AI 가 분위기를 물었다) */
class ReplyFlowTest {

    private static PreferenceConstraint c(ConstraintCategory category) {
        return new PreferenceConstraint(category, "x");
    }

    @Test
    void 분위기_질문은_빼고_이동을_모르면_걷는_양을_묻는다() {
        String reply = "마지막 날 고베 공항 출발 시각은 오후 6시로 결정하셨군요. 이를 바탕으로 일정을 잘 구성하겠습니다. "
                + "다음으로, 여행 중 어떤 분위기를 선호하시나요? 조용한 곳을 좋아하시나요, 아니면 활기찬 분위기를 원하시나요?";

        String result = ReplyFlow.dropMoodQuestion(reply, List.of(c(ConstraintCategory.FOOD_PREFER)));

        assertThat(result).doesNotContain("분위기", "활기찬", "다음으로")
                .startsWith("마지막 날 고베 공항 출발 시각은 오후 6시로 결정하셨군요.")
                .endsWith(ReplyFlow.MOBILITY_QUESTION);
    }

    @Test
    void 비행기_시각을_넣었으면_도착_출발_시각_질문은_빼고_다음_질문으로() {
        // 12-05 화면 시험: 조건에 비행기 시각을 넣었는데 숙소 도착·출발 시각을 다시 물음
        String departure = "첫날 11시쯤 숙소에 도착하셔서 짐을 맡기고 구경 후 점심을 드실 계획이군요. 일정에 이를 반영해 편안한 관광 코스를 마련할게요. "
                + "혹시 마지막 날 출발하는 시각을 말씀해 주실 수 있으세요?";
        String arrival = "초밥과 장어덮밥을 드시고 싶으시군요. 여행 일정에 이를 반영해 다양한 맛집을 추천하도록 하겠습니다. "
                + "혹시 첫날 숙소에 도착하는 시각 이후에 일정이 어떻게 되는지 알고 계신가요?";
        List<PreferenceConstraint> food = List.of(c(ConstraintCategory.FOOD_PREFER));

        assertThat(ReplyFlow.dropTimeQuestion(departure, food, true))
                .startsWith("첫날 11시쯤 숙소에 도착하셔서").doesNotContain("출발하는 시각").endsWith(ReplyFlow.MOBILITY_QUESTION);
        assertThat(ReplyFlow.dropTimeQuestion(arrival, food, true)).doesNotContain("도착하는 시각").endsWith(ReplyFlow.MOBILITY_QUESTION);
        assertThat(ReplyFlow.dropTimeQuestion(departure, food, false)).isEqualTo(departure);   // 비행기 시각이 없으면 물어도 된다
        assertThat(ReplyFlow.dropTimeQuestion("걷는 양은 어떠세요?", food, true)).isEqualTo("걷는 양은 어떠세요?");
    }

    @Test
    void 조건_화면에서_받은_인원_예산_숙소는_다시_묻지_않는다() {
        // 12-05 화면 시험: 조건에 인원을 넣었는데 "총 몇 분이 함께 여행하시나요?"
        String reply = "걸어 다니는 데는 문제가 없으시군요. 관광지 이동은 편안하게 연출할 수 있도록 하겠습니다. 그리고 흡연 식당은 피해드릴게요. "
                + "다른 분들과 함께 오시는데, 혹시 총 몇 분이 함께 여행하시나요?";
        List<PreferenceConstraint> walked = List.of(c(ConstraintCategory.MOBILITY));

        assertThat(ReplyFlow.dropConditionQuestion(reply, walked))
                .startsWith("걸어 다니는 데는 문제가 없으시군요.").doesNotContain("몇 분").endsWith(ChatGreeting.WISH_QUESTION);
        assertThat(ReplyFlow.dropConditionQuestion("좋아요. 숙소는 어디로 정하셨나요?", walked)).doesNotContain("숙소는");
        assertThat(ReplyFlow.dropConditionQuestion("좋아요. 식비는 어느 정도로 생각하세요?", walked))
                .isEqualTo("좋아요. 식비는 어느 정도로 생각하세요?");   // 식비 비율은 대화에서 묻는다
    }

    @Test
    void 이동을_알면_가고_싶은_곳을_묻고_그것도_알면_마지막_질문() {
        String reply = "알겠어요. 어떤 분위기를 좋아하세요?";

        assertThat(ReplyFlow.dropMoodQuestion(reply, List.of(c(ConstraintCategory.MOBILITY))))
                .isEqualTo("알겠어요. " + ChatGreeting.WISH_QUESTION);
        assertThat(ReplyFlow.dropMoodQuestion(reply, List.of(c(ConstraintCategory.MOBILITY), c(ConstraintCategory.SCHEDULE))))
                .isEqualTo("알겠어요. " + ReplyFlow.FOLLOW_UP);
    }

    @Test
    void 사용자가_말한_분위기를_받아_주는_문장과_다른_질문은_그대로() {
        String reply = "분위기는 특별히 상관없으시고 식당은 금연으로 선호하신다는 말씀이시군요. "
                + "다음으로, 많이 걷는 것은 괜찮으신가요?";

        assertThat(ReplyFlow.dropMoodQuestion(reply, List.of())).isEqualTo(reply);
    }

    @Test
    void 분위기_질문_뒤에_다른_질문이_남으면_그_질문으로_끝낸다() {
        String reply = "좋아요. 조용한 곳이 좋으세요? 식비는 넉넉히 쓰고 싶으세요?";

        assertThat(ReplyFlow.dropMoodQuestion(reply, List.of())).isEqualTo("좋아요. 식비는 넉넉히 쓰고 싶으세요?");
    }
}

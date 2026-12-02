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

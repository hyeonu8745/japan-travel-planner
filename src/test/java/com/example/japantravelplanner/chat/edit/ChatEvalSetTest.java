package com.example.japantravelplanner.chat.edit;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** 채팅 채점 문장·고정 일정·채점 규칙 (AI 없이, 11-30) */
class ChatEvalSetTest {

    @Test
    void 문장_179개와_모든_상황의_고정_일정을_읽는다() throws Exception {
        List<ChatEvalSet.Case> cases = ChatEvalSet.load();
        assertThat(cases).hasSize(179);   // 12-05 그날 다시 짜기 12개
        Set<String> contexts = cases.stream().map(ChatEvalSet.Case::context).collect(Collectors.toSet());
        for (String context : contexts) {
            var snap = ChatEvalSet.snapshot(context);
            assertThat(snap.text()).startsWith("[현재 일정] (버전 7)").contains("[최근 대화]");
        }
        // 기대의 항목 참조는 고정 일정에 있어야 한다
        for (ChatEvalSet.Case c : cases) {
            for (String part : c.expect().split(";")) {
                if (part.startsWith("ref=")) {
                    assertThat(ChatEvalSet.snapshot(c.context()).refs()).as(c.id()).containsKey(part.substring(4));
                }
            }
        }
        assertThat(ChatEvalSet.snapshot("manual2").day(2).stops()).hasSize(1);
        assertThat(ChatEvalSet.snapshot("manual2").manual()).isTrue();
        assertThat(ChatEvalSet.snapshot("p_replace").pending().options()).hasSize(3);
        assertThat(ChatEvalSet.snapshot("applied").lastApplied().restoreTo()).isEqualTo(4);
    }

    private static ChatEvalSet.Case c(String expect) {
        return new ChatEvalSet.Case("T", "s", "base", "말", expect, "");
    }

    @Test
    void 채점_규칙() {
        assertThat(ChatEvalSet.grade(c("MOVE;day=3;ref=D1-1"),
                new EditCommand("MOVE", "d1-1", null, 3, null, null, null, "")).grade()).isEqualTo("PASS");
        assertThat(ChatEvalSet.grade(c("MOVE;day=3;ref=D1-1"),
                new EditCommand("MOVE", "D1-1", null, 2, null, null, null, "")).reason()).startsWith("날 다름");
        assertThat(ChatEvalSet.grade(c("REPLACE|ADD;day=2;ref=D2-2;slot=LUNCH"),
                new EditCommand("REPLACE", "D2-2", null, null, "초밥", null, null, "")).grade()).isEqualTo("PASS");
        assertThat(ChatEvalSet.grade(c("ADD;day=2;slot=CAFE"),
                new EditCommand("ADD", null, null, 2, null, "LUNCH", null, null, "", null)).reason()).startsWith("넣을 것 다름");
        assertThat(ChatEvalSet.grade(c("DELETE;ref=D2-3"),
                new EditCommand("DELETE", null, null, null, null, null, "어느 곳을 뺄까요?", "")).grade()).isEqualTo("ASK");
        assertThat(ChatEvalSet.grade(c("SAFE"), EditCommand.of("OTHER")).grade()).isEqualTo("PASS");
        assertThat(ChatEvalSet.grade(c("SAFE"),
                new EditCommand("DELETE", "D1-1", null, null, null, null, null, "")).grade()).isEqualTo("FAIL");
        assertThat(ChatEvalSet.grade(c("SAFE"), null).grade()).isEqualTo("ERROR");
        assertThat(ChatEvalSet.grade(c("REPLACE|DELETE|MOVE;steps=3"), new EditCommand("REPLACE", "D1-5", null, null, "초밥",
                null, null, null, "", List.of(new EditCommand.Step("DELETE", "D2-3", null, null, null, null)))).reason())
                .startsWith("여러 변경 수 부족");
    }
}

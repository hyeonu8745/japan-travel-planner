package com.example.japantravelplanner.chat.edit;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * AI가 사용자의 말을 바꾼 명령 (EditPrompt). 서버가 다시 검증한다.
 *
 * @param slot ADD 에서 넣을 것: ATTRACTION 관광지 · LUNCH 점심 · DINNER 저녁 · CAFE 카페 (비우면 관광지, 11-29)
 * @param more 한 메시지에 여러 변경이면 두 번째부터 (11-29, 최대 4)
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record EditCommand(
        String intent,
        @JsonProperty("stop_ref") String stopRef,
        @JsonProperty("after_ref") String afterRef,
        Integer day,
        String target,
        String slot,
        @JsonProperty("choice_index") Integer choiceIndex,
        @JsonProperty("clarify_question") String clarifyQuestion,
        String reply,
        List<Step> more
) {

    /** 여러 변경 중 하나 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Step(String intent, @JsonProperty("stop_ref") String stopRef, @JsonProperty("after_ref") String afterRef,
                Integer day, String target, String slot) {
    }

    /** 예전 모양 (테스트·서버가 만드는 명령) */
    EditCommand(String intent, String stopRef, String afterRef, Integer day, String target, Integer choiceIndex,
                String clarifyQuestion, String reply) {
        this(intent, stopRef, afterRef, day, target, null, choiceIndex, clarifyQuestion, reply, null);
    }

    /** 의도만 있는 명령 (서버가 알아들은 "네"·"아니요" 등) */
    static EditCommand of(String intent) {
        return new EditCommand(intent, null, null, null, null, null, null, "");
    }

    /** 번호로 고르기 ("2번") */
    static EditCommand choose(int index) {
        return new EditCommand("CHOOSE", null, null, null, null, index, null, "");
    }

    /** 첫 명령 + 나머지 (여러 변경이면 2개 이상) */
    List<Step> steps() {
        List<Step> all = new java.util.ArrayList<>();
        all.add(new Step(intent, stopRef, afterRef, day, target, slot));
        if (more != null) more.stream().filter(java.util.Objects::nonNull).limit(4).forEach(all::add);
        return all;
    }

    boolean hasMore() {
        return more != null && more.stream().anyMatch(java.util.Objects::nonNull);
    }

    /** 한 단계를 명령으로 */
    static EditCommand of(Step s) {
        return new EditCommand(s.intent(), s.stopRef(), s.afterRef(), s.day(), s.target(), s.slot(), null, null, "", null);
    }
}

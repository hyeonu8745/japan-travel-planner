package com.example.japantravelplanner.chat.edit;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * AI가 사용자의 말을 바꾼 명령 (EditPrompt). 서버가 다시 검증한다.
 *
 * @param slot ADD 에서 넣을 것: ATTRACTION 관광지 · LUNCH 점심 · DINNER 저녁 · CAFE 카페 (비우면 관광지, 11-29)
 * @param more 한 메시지에 여러 변경이면 두 번째부터 (11-29, 최대 4)
 * @param plan PLAN(그날 다시 짜기, 12-05)의 날마다 조건. 여러 날이면 날마다 하나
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
        List<Step> more,
        List<DayPlan> plan
) {

    /** 10칸 모양 (PLAN 전, 11-29) */
    EditCommand(String intent, String stopRef, String afterRef, Integer day, String target, String slot, Integer choiceIndex,
                String clarifyQuestion, String reply, List<Step> more) {
        this(intent, stopRef, afterRef, day, target, slot, choiceIndex, clarifyQuestion, reply, more, null);
    }

    /**
     * 그날 다시 짜기의 하루 조건 (12-05). AI 는 사용자가 말한 것만 채우고 나머지는 null·빈 목록.
     *
     * @param places 그날 꼭 갈 곳 이름 (관광지)
     * @param only   그날은 places 만 (다른 관광지·카페 빼기). 하루를 다 쓰는 곳(테마파크 등)은 서버가 알아서 only
     * @param area   그날 머물 동네·역 ("산노미야", "난바 근처") — 관광지를 그 근처로
     * @param start  출발 시각 "10:00"
     * @param lunch  KEEP 그대로 · SKIP 안 먹음(또는 안에서 해결) · CHANGE 바꿈 (lunchPlace 근처, lunchFood 음식)
     * @param wants  하고 싶은 것 ("쇼핑", "카페")
     * @param luggage 짐을 맡길 곳 ("산노미야역") — 마지막 날이면 거기서 공항으로 바로 간다
     * @param note   일정에 남길 계획 한 줄
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record DayPlan(Integer day, List<String> places, Boolean only, String area, String start,
                   String lunch, @JsonProperty("lunch_place") String lunchPlace, @JsonProperty("lunch_food") String lunchFood,
                   String dinner, @JsonProperty("dinner_place") String dinnerPlace, @JsonProperty("dinner_food") String dinnerFood,
                   List<String> wants, String luggage, String note) {
    }

    /** 여러 변경 중 하나 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Step(String intent, @JsonProperty("stop_ref") String stopRef, @JsonProperty("after_ref") String afterRef,
                Integer day, String target, String slot) {
    }

    /** 예전 모양 (테스트·서버가 만드는 명령) */
    EditCommand(String intent, String stopRef, String afterRef, Integer day, String target, Integer choiceIndex,
                String clarifyQuestion, String reply) {
        this(intent, stopRef, afterRef, day, target, null, choiceIndex, clarifyQuestion, reply, null, null);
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
        return new EditCommand(s.intent(), s.stopRef(), s.afterRef(), s.day(), s.target(), s.slot(), null, null, "", null, null);
    }
}

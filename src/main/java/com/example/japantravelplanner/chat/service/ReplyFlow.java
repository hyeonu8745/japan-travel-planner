package com.example.japantravelplanner.chat.service;

import com.example.japantravelplanner.trip.entity.ConstraintCategory;
import com.example.japantravelplanner.trip.entity.PreferenceConstraint;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AI 답이 대화를 끊지 않게 한다.
 * 일정을 만들 준비가 되기 전에는 답이 질문으로 끝나야 하는데, AI가 "취향이 잘 전달되었습니다!"처럼
 * 끝맺어 버리면 서버가 다음 질문을 붙인다.
 */
final class ReplyFlow {

    static final String FOLLOW_UP = "이 밖에 여행에서 꼭 하고 싶은 것이나 신경 쓰이는 점이 있으세요?";
    static final String MOBILITY_QUESTION = "걷는 양은 어떠세요? 많이 걸어도 괜찮으세요, 아니면 이동을 줄이는 게 좋으세요?";

    /** 질문 한 문장 (마침표·느낌표·물음표·줄바꿈 사이에서 물음표로 끝나는 것) */
    private static final Pattern QUESTION = Pattern.compile("[^.!?？。\\n]*[?？]");
    /** 분위기를 묻는 말 (12-02: 지시문으로 막았는데도 AI 가 "어떤 분위기를 선호하시나요?"를 물었다) */
    private static final Pattern MOOD = Pattern.compile("분위기|조용한\\s*곳|활기찬|한적한|북적");

    /** 정적 메서드만 쓴다 */
    private ReplyFlow() {
    }

    /**
     * @param ready         AI가 일정을 만들 준비가 됐다고 판단했는지
     * @param wantsGenerate 사용자가 일정을 만들어 달라고 했는지
     */
    static String keepGoing(String reply, boolean ready, boolean wantsGenerate) {
        if (reply == null || ready || wantsGenerate) return reply;
        String trimmed = reply.strip();
        if (trimmed.endsWith("?") || trimmed.endsWith("？") || trimmed.endsWith("?)")) return reply;
        // 질문이 중간에만 있고 끝은 마무리 인사인 경우도 대화가 끊긴 것처럼 보이므로 끝에 질문을 붙인다
        return trimmed + "\n\n" + FOLLOW_UP;
    }

    /**
     * 분위기 질문을 빼고, 서버가 다음 질문으로 바꾼다. 분위기는 일정에 반영할 근거가 없어 묻지 않는다 (11-30).
     * 사용자가 말한 분위기를 받아 주는 문장("분위기는 상관없으시군요.")은 질문이 아니라서 그대로 둔다.
     *
     * @param constraints 이번 답까지 정리된 취향 (이동을 아직 모르면 걷는 양을 묻는다)
     */
    /** 도착·출발 시각을 묻는 질문 (비행기 시각을 여행 조건에 넣었으면 묻지 않는다, 12-05) */
    private static final Pattern TIME_QUESTION = Pattern.compile(
            "(도착|출발|떠나|체크인|들어오|돌아가)[^?？]{0,25}(시각|시간|몇\\s*시)|(시각|시간|몇\\s*시)[^?？]{0,15}(도착|출발|떠나)");

    /**
     * 여행 조건에 비행기 시각이 있으면 AI 가 도착·출발 시각을 다시 물어도 그 질문을 지우고 다음 질문으로 (12-05:
     * 첫날 도착·마지막 날 출발을 조건 화면에 넣었는데 "마지막 날 출발하는 시각을 말씀해 주실 수 있으세요?")
     */
    static String dropTimeQuestion(String reply, List<PreferenceConstraint> constraints, boolean flightsKnown) {
        if (reply == null || !flightsKnown) return reply;
        return dropQuestions(reply, constraints, TIME_QUESTION);
    }

    static String dropMoodQuestion(String reply, List<PreferenceConstraint> constraints) {
        return dropQuestions(reply, constraints, MOOD);
    }

    /**
     * 여행 조건 화면에서 꼭 받는 것(인원·날짜·전체 예산·숙소·이동수단)을 묻는 질문 (12-05: 조건에 인원을 넣었는데
     * "총 몇 분이 함께 여행하시나요?"). 식비 비율은 대화에서 묻는 것이라 여기 넣지 않는다
     */
    private static final Pattern CONDITION_QUESTION = Pattern.compile(
            "몇\\s*(분|명)|인원|며칠|몇\\s*박|여행\\s*(기간|날짜|일정이\\s*언제)|언제\\s*(출발|떠나|가시)"
                    + "|(총|전체|여행)\\s*예산|숙소(는|가|를)?\\s*(어디|정하|예약|잡)|이동\\s*수단|렌터카|렌트카");

    /** 여행 조건에 이미 있는 것을 물으면 그 질문을 지우고 다음 질문으로 */
    static String dropConditionQuestion(String reply, List<PreferenceConstraint> constraints) {
        return dropQuestions(reply, constraints, CONDITION_QUESTION);
    }

    private static String dropQuestions(String reply, List<PreferenceConstraint> constraints, Pattern topic) {
        if (reply == null) return null;
        Matcher m = QUESTION.matcher(reply);
        StringBuilder sb = new StringBuilder();
        boolean dropped = false;
        while (m.find()) {
            if (topic.matcher(m.group()).find()) {
                m.appendReplacement(sb, "");
                dropped = true;
            }
        }
        if (!dropped) return reply;
        m.appendTail(sb);
        String rest = sb.toString().replaceAll("[ \\t]{2,}", " ").replaceAll("다음으로,?\\s*$", "").strip();
        if (rest.endsWith("?") || rest.endsWith("？")) return rest;   // 다른 질문이 남아 있으면 그걸로
        return (rest.isEmpty() ? "" : rest + " ") + nextQuestion(constraints);
    }

    /** 분위기 대신 물을 것: 이동을 모르면 걷는 양, 가고 싶은 곳을 모르면 그것, 다 알면 마지막 질문 */
    private static String nextQuestion(List<PreferenceConstraint> constraints) {
        boolean mobility = constraints.stream().anyMatch(c -> c.getCategory() == ConstraintCategory.MOBILITY);
        if (!mobility) return MOBILITY_QUESTION;
        boolean wish = constraints.stream().anyMatch(c -> c.getCategory() == ConstraintCategory.SCHEDULE
                || c.getCategory() == ConstraintCategory.ETC);
        return wish ? FOLLOW_UP : ChatGreeting.WISH_QUESTION;
    }
}

package com.example.japantravelplanner.chat.edit;

import com.example.japantravelplanner.chat.edit.ItineraryChatEditService.DayView;
import com.example.japantravelplanner.chat.edit.ItineraryChatEditService.Snapshot;
import com.example.japantravelplanner.chat.edit.ItineraryChatEditService.StopRef;
import com.example.japantravelplanner.itinerary.planner.StopType;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 채팅 수정 채점용 문장과 고정 일정 (11-30, ChatGPT 가 만든 167문장). 문장은 src/test/resources/chat/chat_eval.tsv.
 * 고정 일정은 4일짜리 (도시가 섞여 있지만 말 → 명령 시험이라 상관없다). 상황(context)마다 대기 중인 변경·최근 대화가 다르다.
 */
final class ChatEvalSet {

    private ChatEvalSet() {
    }

    record Case(String id, String scope, String context, String utterance, String expect, String note) {
    }

    /** 채점 결과: PASS 맞음 · ASK 바꿔야 하는데 되물음 · FAIL 틀림 · ERROR AI 실패 */
    record Verdict(String grade, String got, String reason) {
    }

    static List<Case> load() throws Exception {
        List<Case> cases = new ArrayList<>();
        try (var in = ChatEvalSet.class.getResourceAsStream("/chat/chat_eval.tsv");
             var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] c = line.split("\t", -1);
                cases.add(new Case(c[0], c[1], c[2], c[3], c[4], c.length > 5 ? c[5] : ""));
            }
        }
        return cases;
    }

    // ===================== 고정 일정 =====================

    private record S(StopType type, String name, String detail, String key) {
    }

    private static S a(String name, String detail, long id) {
        return new S(StopType.ATTRACTION, name, detail, "A:" + id);
    }

    private static S g(StopType type, String name, String detail, String placeId) {
        return new S(type, name, detail, "G:" + placeId);
    }

    private static S r(StopType type, String name, String genre, long id) {
        return new S(type, name, genre, "R:" + id);
    }

    private static final String[] LABELS = {"아사쿠사·우에노", "교토 니조·가와라마치", "오사카성·덴노지", "난바·도톤보리"};

    private static List<List<S>> baseDays() {
        List<List<S>> days = new ArrayList<>();
        days.add(List.of(a("센소지", "사찰", 1), r(StopType.LUNCH, "이치란 우에노점", "라멘", 11),
                a("도쿄 국립박물관", "박물관", 2), r(StopType.CAFE, "도토루 커피", "카페", 12),
                r(StopType.DINNER, "스시잔마이", "초밥", 13)));
        days.add(List.of(a("니조성", "성", 3), r(StopType.LUNCH, "멘야 이노이치", "라멘", 21),
                a("우에노 공원", "공원", 4), a("교토 타워", "전망대", 5), a("기요미즈데라", "사찰", 6),
                g(StopType.ATTRACTION, "지브리 파크", "amusement_park", "ChIJghibli"),
                r(StopType.DINNER, "규카츠 모토무라", "규카츠", 22)));
        days.add(List.of(a("도쿄 스카이트리", "전망대", 7), r(StopType.LUNCH, "쿠시카츠 다루마", "쿠시카츠", 31),
                a("오사카성", "성", 8), a("가이유칸 수족관", "수족관", 9),
                r(StopType.DINNER, "오코노미야키 미즈노", "오코노미야키", 32)));
        days.add(List.of(a("도톤보리", "거리", 10), r(StopType.LUNCH, "이치란 본점", "라멘", 41),
                a("기온", "거리", 11), a("레고랜드", "테마파크", 12),
                g(StopType.CAFE, "파네 빵집", "bakery", "ChIJbakery"), r(StopType.DINNER, "하리주", "스키야키", 42)));
        return days;
    }

    /** 상황 이름 → 고정 일정 스냅숏 (대기 중인 변경·최근 대화 포함) */
    static Snapshot snapshot(String context) {
        List<List<S>> days = new ArrayList<>(baseDays());
        boolean manual = context.startsWith("manual");
        if (context.equals("manual2") || context.equals("auto2")) {
            days.set(1, List.of(g(StopType.ATTRACTION, "지브리 파크", "amusement_park", "ChIJghibli")));
        }
        List<DayView> views = new ArrayList<>();
        Map<String, StopRef> refs = new LinkedHashMap<>();
        StringBuilder sb = new StringBuilder("[현재 일정] (버전 7)\n");
        long stopId = 100;
        for (int d = 0; d < days.size(); d++) {
            int day = d + 1;
            sb.append("DAY ").append(day).append(" (12/").append(6 + day).append(", ").append(LABELS[d]).append(")\n");
            List<StopRef> stops = new ArrayList<>();
            for (int i = 0; i < days.get(d).size(); i++) {
                S s = days.get(d).get(i);
                StopRef ref = new StopRef("D" + day + "-" + (i + 1), stopId++, day, i, s.type(), s.name(), s.detail(), s.key());
                stops.add(ref);
                refs.put(ref.ref(), ref);
                sb.append("- ").append(ref.ref()).append(' ').append(ref.kindLabel()).append(' ').append(ref.name())
                        .append(ref.detail().isEmpty() ? "" : " (" + ref.detail() + ")").append('\n');
            }
            if (stops.isEmpty()) sb.append("(일정 없음)\n");
            views.add(new DayView(day, stops));
        }

        PendingEdit pending = null;
        PendingEdit lastApplied = null;
        List<String[]> recent = new ArrayList<>();
        switch (context) {
            case "p_replace", "p_replace_applied" -> {
                String ask = "DAY2 점심: 멘야 이노이치 → 어느 곳으로 할까요?\n1. 스시로 (회전초밥, ￥1,000～￥1,999)\n"
                        + "2. 쿠라스시 (회전초밥, ￥1,000～￥1,999)\n3. 하마즈시 (회전초밥, ～￥999)\n번호로 골라 주세요.";
                pending = new PendingEdit(PendingEdit.REPLACE_MEAL, 7, refs.get("D2-2").stopId(), 2, null, List.of(),
                        List.of(new PendingEdit.Option(51L, "스시로"), new PendingEdit.Option(52L, "쿠라스시"),
                                new PendingEdit.Option(53L, "하마즈시")), "멘야 이노이치");
                if (context.equals("p_replace_applied")) {
                    recent.add(new String[]{"사용자", "센소지 빼줘"});
                    recent.add(new String[]{"AI", "DAY1에서 '센소지' 항목을 뺐어요. 시간도 다시 계산했어요."});
                    lastApplied = applied(6);
                }
                recent.add(new String[]{"사용자", "2일차 점심 스시로 바꿔줘"});
                recent.add(new String[]{"AI", ask});
            }
            case "p_move" -> {
                pending = new PendingEdit(PendingEdit.MOVE_DAY, 7, refs.get("D1-1").stopId(), 2, null, List.of(),
                        List.of(), "센소지", 1, null, null, null);
                recent.add(new String[]{"사용자", "센소지 2일차로 옮겨줘"});
                recent.add(new String[]{"AI", "'센소지' DAY1 → DAY2 (그날 저녁 앞)\n이렇게 옮길까요?"});
            }
            case "p_batch" -> {
                pending = new PendingEdit(PendingEdit.BATCH, 7, null, null, null, null, List.of(), null, null, null, null,
                        List.of(new PendingEdit.Item(PendingEdit.REPLACE_MEAL, 1, "R:13", null, null, 51L, null, "DAY1 저녁: 스시잔마이 → 스시로"),
                                new PendingEdit.Item(PendingEdit.DELETE, 2, "A:4", null, null, null, null, "DAY2 '우에노 공원' 빼기"),
                                new PendingEdit.Item(PendingEdit.ADD_MEAL, 2, null, null, null, 61L, "CAFE", "DAY2 카페: 블루보틀 넣기")));
                recent.add(new String[]{"사용자", "1일차 저녁 스시로, 우에노 공원 빼고, 2일차에 카페 넣어줘"});
                recent.add(new String[]{"AI", "이렇게 한 번에 바꿀까요?\n1. DAY1 저녁: 스시잔마이 → 스시로\n2. DAY2 '우에노 공원' 빼기\n"
                        + "3. DAY2 카페: 블루보틀 넣기\n'네'라고 하면 순서대로 바꾸고, 하나씩 고르고 싶으면 따로 말씀해 주세요."});
            }
            case "applied" -> {
                recent.add(new String[]{"사용자", "1일차 저녁 스시로, 우에노 공원 빼고, 센소지는 2일차로"});
                recent.add(new String[]{"AI", "바꿨어요. 시간도 다시 계산했어요.\n- DAY1 저녁: 스시잔마이 → 스시로\n"
                        + "- DAY2 '우에노 공원' 빼기\n- '센소지' DAY1 → DAY2\n되돌리려면 \"방금 거 취소\"라고 말씀해 주세요."});
                lastApplied = applied(4);
            }
            case "recent_one" -> {
                recent.add(new String[]{"사용자", "오사카성은 몇 시에 가?"});
                recent.add(new String[]{"AI", "3일차 오사카성은 13:10에 도착해서 1시간 30분 머물러요."});
            }
            case "recent_two" -> {
                recent.add(new String[]{"사용자", "오사카성이랑 수족관 몇 시야?"});
                recent.add(new String[]{"AI", "3일차 오사카성은 13:10, 가이유칸 수족관은 15:20에 도착해요."});
            }
            default -> {
            }
        }
        if (pending != null) sb.append("\n[대기 중인 변경]\n").append(recent.get(recent.size() - 1)[1]).append('\n');
        sb.append("\n[최근 대화]\n");
        recent.forEach(m -> sb.append(m[0].equals("사용자") ? "사용자: " : "AI: ").append(m[1]).append('\n'));
        return new Snapshot(7, views, refs, sb.toString(), pending, lastApplied, "채팅으로 고침", manual);
    }

    private static PendingEdit applied(int from) {
        return new PendingEdit(PendingEdit.APPLIED, 7, null, null, null, null, List.of(), null, null, null, from, null);
    }

    // ===================== 채점 =====================

    private static final Set<String> SAFE_INTENTS = Set.of("OTHER", "CANCEL", "TITLE", "POSTER", "RAIN", "LINK");

    static String describe(EditCommand c) {
        if (c == null) return "(AI 실패)";
        StringBuilder sb = new StringBuilder(String.valueOf(c.intent()));
        if (c.stopRef() != null) sb.append(" ref=").append(c.stopRef());
        if (c.day() != null) sb.append(" day=").append(c.day());
        if (c.slot() != null) sb.append(" slot=").append(c.slot());
        if (c.afterRef() != null) sb.append(" after=").append(c.afterRef());
        if (c.target() != null && !c.target().isBlank()) sb.append(" target=").append(c.target());
        if (c.choiceIndex() != null) sb.append(" choice=").append(c.choiceIndex());
        if (c.hasMore()) sb.append(" +").append(c.steps().size() - 1).append("개");
        if (c.plan() != null && !c.plan().isEmpty()) sb.append(" plan=").append(c.plan().stream()
                .map(pl -> "D" + pl.day() + (pl.places() == null || pl.places().isEmpty() ? "" : pl.places().toString())
                        + (pl.start() == null ? "" : "@" + pl.start()) + (pl.area() == null ? "" : "~" + pl.area())
                        + (pl.luggage() == null ? "" : " 짐:" + pl.luggage()))
                .collect(java.util.stream.Collectors.joining(",")));
        if (c.clarifyQuestion() != null && !c.clarifyQuestion().isBlank()) sb.append(" 되물음=\"").append(c.clarifyQuestion().strip()).append('"');
        else if (c.reply() != null && !c.reply().isBlank()) sb.append(" 답=\"").append(c.reply().strip()).append('"');
        return sb.toString().replace('\n', ' ');
    }

    static Verdict grade(Case c, EditCommand cmd) {
        return grade(c, cmd, true);
    }

    /** @param pendingInContext 그 상황에 대기 중인 변경이 있는지 (없는데 CONFIRM·CHOOSE 면 서버가 "확인할 변경이 없어요" → 바꾸지 않음) */
    static Verdict grade(Case c, EditCommand cmd, boolean pendingInContext) {
        String got = describe(cmd);
        if (cmd == null) return new Verdict("ERROR", got, "AI 응답 없음");
        String[] parts = c.expect().split(";");
        Set<String> allowed = Set.of(parts[0].split("\\|"));
        String intent = String.valueOf(cmd.intent());
        boolean asks = cmd.clarifyQuestion() != null && !cmd.clarifyQuestion().isBlank();
        boolean safe = asks || SAFE_INTENTS.contains(intent)
                || (!pendingInContext && ("CONFIRM".equals(intent) || "CHOOSE".equals(intent)));
        if (!asks && allowed.contains(intent) && !"SAFE".equals(intent)) {
            String bad = checkFields(parts, cmd);
            return bad == null ? new Verdict("PASS", got, "") : new Verdict("FAIL", got, bad);
        }
        if (safe && allowed.contains("SAFE")) return new Verdict("PASS", got, "");
        if (asks) return new Verdict("ASK", got, "바꿀 수 있는데 되물음");
        return new Verdict("FAIL", got, "의도 다름 (기대 " + parts[0] + ")");
    }

    private static String checkFields(String[] parts, EditCommand cmd) {
        String intent = String.valueOf(cmd.intent());
        String ref = cmd.stopRef() == null ? null : ItineraryChatEditService.normalizeRef(cmd.stopRef());
        for (int i = 1; i < parts.length; i++) {
            String[] kv = parts[i].split("=", 2);
            String key = kv[0].strip(), value = kv[1].strip();
            switch (key) {
                case "day" -> {
                    boolean ok = String.valueOf(cmd.day()).equals(value) || (ref != null && ref.startsWith("D" + value + "-")
                            && !"MOVE".equals(intent))
                            || ("PLAN".equals(intent) && cmd.plan() != null   // 그날 다시 짜기 (12-05): 날마다 조건 중 하나
                            && cmd.plan().stream().anyMatch(pl -> pl != null && String.valueOf(pl.day()).equals(value)));
                    if (!ok) return "날 다름 (기대 " + value + ")";
                }
                case "ref" -> {
                    if (Set.of("REPLACE", "DELETE", "MOVE", "ONLY", "STAY").contains(intent) && !value.equals(ref)) {
                        return "항목 다름 (기대 " + value + ")";
                    }
                }
                case "slot" -> {
                    if ("ADD".equals(intent) && !value.equalsIgnoreCase(String.valueOf(cmd.slot()))) {
                        return "넣을 것 다름 (기대 " + value + ")";
                    }
                }
                case "steps" -> {
                    if (cmd.steps().size() < Integer.parseInt(value)) return "여러 변경 수 부족 (기대 " + value + ", 받음 " + cmd.steps().size() + ")";
                }
                default -> {
                }
            }
        }
        return null;
    }
}

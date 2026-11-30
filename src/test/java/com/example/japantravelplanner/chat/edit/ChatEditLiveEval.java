package com.example.japantravelplanner.chat.edit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 실제 AI(OpenAI)로 채팅 수정 문장 167개를 명령으로 바꿔 채점한다 (11-30). 적용·저장은 하지 않는다 (말 → 명령까지만).
 * 비용이 들어서 평소 테스트에서는 건너뛴다. 실행: 환경 변수 CHAT_EVAL=1 (PC .env 의 OpenAI 키를 쓴다)
 *   PowerShell: $env:CHAT_EVAL=1; .\gradlew test --tests "*ChatEditLiveEval*"; Remove-Item Env:CHAT_EVAL
 * 결과: build/chat_eval.txt (범위별 맞음·되물음·틀림, 틀린 문장과 AI 가 읽은 것). 기본 모델 기준 몇십 원, 몇 분.
 * 특정 문장만: CHAT_EVAL_IDS=TC-062,TC-064
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "CHAT_EVAL", matches = "1")
class ChatEditLiveEval {

    @Autowired
    ItineraryChatEditService service;

    @Test
    void 채팅_수정_문장_채점() throws Exception {
        List<ChatEvalSet.Case> cases = ChatEvalSet.load();
        String only = System.getenv("CHAT_EVAL_IDS");
        if (only != null && !only.isBlank()) {
            List<String> ids = List.of(only.split(","));
            cases = cases.stream().filter(c -> ids.contains(c.id())).toList();
        }
        Map<String, int[]> byScope = new LinkedHashMap<>();   // PASS · ASK · FAIL · ERROR
        StringBuilder detail = new StringBuilder();
        StringBuilder all = new StringBuilder();
        for (ChatEvalSet.Case c : cases) {
            EditCommand cmd;
            var snapshot = ChatEvalSet.snapshot(c.context());
            try {
                cmd = service.interpret(snapshot, c.utterance());
            } catch (RuntimeException e) {
                cmd = null;
            }
            ChatEvalSet.Verdict v = ChatEvalSet.grade(c, cmd, snapshot.pending() != null);
            int[] n = byScope.computeIfAbsent(c.scope(), k -> new int[4]);
            n[switch (v.grade()) {
                case "PASS" -> 0;
                case "ASK" -> 1;
                case "FAIL" -> 2;
                default -> 3;
            }]++;
            String line = String.format("%s [%s] %s%n    말: %s%n    기대: %s (%s)%n    AI: %s%s%n", c.id(), v.grade(), c.context(),
                    c.utterance(), c.expect(), c.note(), v.got(), v.reason().isEmpty() ? "" : "\n    이유: " + v.reason());
            all.append(line);
            if (!"PASS".equals(v.grade())) detail.append(line);
        }
        StringBuilder sb = new StringBuilder("[채팅 수정 실제 AI 채점] 문장 " + cases.size() + "개\n\n");
        int[] total = new int[4];
        byScope.forEach((scope, n) -> {
            for (int i = 0; i < 4; i++) total[i] += n[i];
            sb.append(String.format("%-14s 맞음 %d · 되물음 %d · 틀림 %d · AI 실패 %d / %d%n", scope, n[0], n[1], n[2], n[3],
                    n[0] + n[1] + n[2] + n[3]));
        });
        sb.append(String.format("%-14s 맞음 %d · 되물음 %d · 틀림 %d · AI 실패 %d / %d%n", "전체", total[0], total[1], total[2], total[3],
                cases.size()));
        sb.append("\n[맞지 않은 문장]\n").append(detail).append("\n[전체]\n").append(all);
        System.out.println(sb);
        Path out = Path.of("build", "chat_eval.txt");
        Files.createDirectories(out.getParent());
        try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(out))) {
            w.print(sb);
        }
    }
}

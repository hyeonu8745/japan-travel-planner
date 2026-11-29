package com.example.japantravelplanner.usage;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 비용 정책 설정값 (11-29, application.yaml app.policy). 상용화 때 요금제가 정해지면 숫자만 바꾼다.
 * 예전부터 있던 상한(일정 생성 app.itinerary.daily-generation-limit, 포스터 app.poster.daily-limit,
 * 링크 app.places.link-daily-limit, 로그인 app.security.login)은 그 자리에 그대로 둔다.
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "app.policy")
public class UsagePolicy {

    /** 사용량 기록 켜기 */
    private boolean recordUsage = true;
    /** "하루"를 세는 시간대 */
    private String zone = "Asia/Seoul";
    /** 채팅 메시지 한 시간 상한 (사용자마다, 예전 상수 30) */
    private int chatHourlyLimit = 30;
    /** Google 장소 상세(관광지·식당 리뷰·사진 목록) 하루 상한 (사용자마다). 0 이면 끔 */
    private int googleDetailsDailyLimit = 60;
    /** Google 사진 주소 하루 상한 (사용자마다). 0 이면 끔 */
    private int googlePhotoDailyLimit = 200;
    /** AI 모델별 토큰 단가 (달러 / 100만 토큰): 모델 → {input, output} */
    private Map<String, TokenPrice> aiPrices = new LinkedHashMap<>();
    /** 1건 단가 (달러): UsageKind 이름 → 값 */
    private Map<String, Double> prices = new LinkedHashMap<>();

    @Getter
    @Setter
    public static class TokenPrice {
        private double input;
        private double output;
    }

    /** 1건 단가 (없으면 0) */
    public double price(UsageKind kind) {
        Double p = prices.get(kind.name());
        return p == null ? 0 : p;
    }

    /** 토큰 단가로 계산한 AI 비용 (모델 단가가 없으면 0). 추론 토큰은 출력 토큰 안에 들어 있다 */
    public double aiCost(String model, Integer inputTokens, Integer outputTokens) {
        TokenPrice p = model == null ? null : aiPrices.get(model);
        if (p == null) return 0;
        return (nz(inputTokens) * p.getInput() + nz(outputTokens) * p.getOutput()) / 1_000_000.0;
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }
}

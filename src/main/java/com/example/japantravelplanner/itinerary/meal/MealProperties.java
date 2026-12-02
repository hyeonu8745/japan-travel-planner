package com.example.japantravelplanner.itinerary.meal;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 끼니·식당 고르기 설정 ({@code app.meal.*}): 점심 비율, 끼니 최소 예산, 평점 보정, 좋아하는 음식 가산점, 거리 감점, 찾는 반경 단계, 예산 올리기 단계, 같은 음식 반복 감점.
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "app.meal")
public class MealProperties {

    private double krwPerYen = 9.0;
    private double lunchShare = 0.35;
    private int minLunchYen = 1000;
    private int minDinnerYen = 2000;
    private int priorReviews = 50;
    private double preferBonus = 0.1;
    private double distancePenaltyPerKm = 0.1;
    private List<Integer> searchRadii = List.of(500, 1000, 1500);
    // 채팅에서 원하는 음식("장어덮밥")을 말했는데 searchRadii 안에 없으면 이 반경까지 더 넓혀 찾는다
    private List<Integer> wantedExtraRadii = List.of(2000, 3000);
    private List<Double> budgetRelaxSteps = List.of(1.2, 1.4);
    // 여행 중 같은 묶음(라멘류 등)이 이미 나왔을 때, 다시 나오는 횟수마다 깎는 점수
    private double repeatGroupPenalty = 0.15;
    // 반경 안에 후보가 이만큼 안 되면 더 넓은 반경까지 찾아서 고른다 (후보가 1곳뿐이면 선택지 없이 정해져 버림)
    private int minCandidates = 3;
    // 사용자가 직접 고르는 후보 목록(식당 바꾸기 · 끼니 추가)은 이만큼 모일 때까지 넓힌다 (12-02, 500m 3곳에서 멈춰 고를 게 없었음)
    private int listMinCandidates = 8;
    // 체인점(평점 없음) 점수 = 주변 타베로그 평균 − 이 값. 타베로그 식당이 예산 안에 모자랄 때·싼 점심에 들어온다
    private double chainPenalty = 0.3;
}

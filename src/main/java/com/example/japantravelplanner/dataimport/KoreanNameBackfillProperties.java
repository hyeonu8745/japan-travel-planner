package com.example.japantravelplanner.dataimport;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 한국어 이름 미리 만들기 설정 ({@code app.korean-name-backfill.*}, korean-names 프로필에서만 쓴다).
 * 처음에는 {@code limit=100} 으로 표본을 만들어 보고, 괜찮으면 0(전부)으로 다시 실행한다.
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "app.korean-name-backfill")
public class KoreanNameBackfillProperties {

    /** 이번에 만들 최대 이름 수. 0 이면 이름이 없는 곳 전부 */
    private int limit = 100;

    /** AI 호출 상한 (요금 안전장치). 닿으면 멈추고, 다시 실행하면 이어서 한다 */
    private int maxCalls = 450;

    /** 동시에 보내는 묶음 수 */
    private int parallel = 4;

    /** 묶음 하나를 기다리는 최대 시간(초). 고급 모델로 60개씩이라 평소(15초)보다 길게 */
    private int timeoutSeconds = 180;

    /** 이번에 만든 이름을 사람이 확인할 수 있게 남기는 파일 (원래 이름 → 한국어 이름) */
    private String sampleFile = "build/korean_names_made.tsv";

    /** 만든 이름 전체를 남기는 파일 이름 (app.data-import.keep-dir 안). 다시 가져오기를 해도 이 파일로 다시 붙인다 */
    private String exportFileName = "names_ko.csv";
}

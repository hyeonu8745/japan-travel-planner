package com.example.japantravelplanner.global.exception;

/** 호출 상한 초과 → 429 */
public class TooManyRequestsException extends RuntimeException {

    /** 어느 상한인지 (usage.LimitKey 이름, 관리자 화면에서 상한별로 센다). 모르면 null */
    private final String code;

    /** @param message 사용자에게 보여 줄 문구 (언제 다시 할 수 있는지 등) */
    public TooManyRequestsException(String message) {
        this(null, message);
    }

    public TooManyRequestsException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}

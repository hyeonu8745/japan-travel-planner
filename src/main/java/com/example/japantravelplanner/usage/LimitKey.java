package com.example.japantravelplanner.usage;

/**
 * 관리자 화면에서 바꿀 수 있는 상한 (11-29). 기본값은 application.yaml, 바꾼 값은 admin_settings.
 * 하루 상한은 한국 시간 자정부터, 시간 상한은 지난 1시간.
 *
 * @param label  화면 이름
 * @param min    가장 작은 값 (0 = 끄기 가능)
 */
public enum LimitKey {
    ITINERARY_TRIP_DAILY("일정 생성 (여행당 하루)", 1),
    POSTER_TRIP_DAILY("포스터 (여행당 하루)", 1),
    LINK_USER_DAILY("링크로 장소 찾기 (사용자당 하루)", 1),
    GOOGLE_DETAILS_USER_DAILY("장소 상세·리뷰 (사용자당 하루, 0 = 끔)", 0),
    GOOGLE_PHOTO_USER_DAILY("사진 (사용자당 하루, 0 = 끔)", 0),
    CHAT_USER_HOURLY("채팅 메시지 (사용자당 1시간)", 1),
    /** 로그인 실패 잠금은 보기만 (바꾸지 않음) */
    LOGIN_LOCK("로그인 실패 잠금", -1);

    public static final int MAX = 10_000;

    private final String label;
    private final int min;

    LimitKey(String label, int min) {
        this.label = label;
        this.min = min;
    }

    public String label() {
        return label;
    }

    public int min() {
        return min;
    }

    public boolean editable() {
        return min >= 0;
    }
}

package com.example.japantravelplanner.trip.entity;

/** 여행 관심사. 조건 입력 화면의 체크박스 값과 같다. */
public enum Interest {
    FOOD("현지 음식"),
    TRADITIONAL("전통 명소"),
    SHOPPING("쇼핑"),
    NIGHT_VIEW("야경"),
    // 11-29 취향 받기에서 추가 (예전 여행은 위 4개만)
    NATURE("자연·정원"),
    MUSEUM("박물관·미술관"),
    THEME_PARK("테마파크·동물원·수족관"),
    ONSEN("온천·체험"),
    SUBCULTURE("애니·서브컬처");

    private final String label;

    Interest(String label) {
        this.label = label;
    }

    /** 한국어 이름 */
    public String label() {
        return label;
    }
}

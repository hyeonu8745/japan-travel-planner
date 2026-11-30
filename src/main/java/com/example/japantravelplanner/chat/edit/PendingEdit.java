package com.example.japantravelplanner.chat.edit;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * "이렇게 바꿀까요?" / "어느 곳으로 할까요?"라고 물은 뒤 답을 기다리는 변경 (ChatMessage.pendingEdit에 JSON으로 저장).
 * 일정 버전이 그 사이에 바뀌면 적용하지 않는다 (항목 id가 버전마다 다르다).
 *
 * @param kind      REPLACE_MEAL, REPLACE_ATTRACTION, DELETE, MOVE, MOVE_DAY, ADD, ADD_MEAL, UNDO, BATCH /
 *                  APPLIED(기다리는 변경이 아니라 "방금 채팅으로 바꿈" 표시: 되돌리기용)
 * @param version   물어볼 때의 일정 버전 (APPLIED 는 바꾼 뒤 버전)
 * @param stopId    바꾸거나 빼거나 옮길 항목 (ADD는 null)
 * @param day       날짜 번호 (MOVE_DAY 는 옮길 날)
 * @param position  ADD·MOVE_DAY 에서 넣을 자리 (0부터)
 * @param stopIds   MOVE에서 바꾼 뒤의 그날 항목 순서
 * @param options   고를 수 있는 곳 (REPLACE·ADD). 하나면 "바꿀까요?", 여럿이면 "어느 곳으로 할까요?"
 * @param before    바꾸기 전 이름 (안내 문장용)
 * @param fromDay   MOVE_DAY 에서 원래 날 (11-29)
 * @param stopType  ADD_MEAL 에서 LUNCH · DINNER · CAFE (11-29)
 * @param restoreTo UNDO·APPLIED 에서 되돌릴 버전 (11-29)
 * @param items     BATCH 의 변경들 (11-29)
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record PendingEdit(String kind, int version, Long stopId, Integer day, Integer position, List<Long> stopIds,
                   List<Option> options, String before, Integer fromDay, String stopType, Integer restoreTo,
                   List<Item> items) {

    static final String REPLACE_MEAL = "REPLACE_MEAL";
    static final String REPLACE_ATTRACTION = "REPLACE_ATTRACTION";
    static final String DELETE = "DELETE";
    static final String MOVE = "MOVE";
    static final String MOVE_DAY = "MOVE_DAY";
    static final String ADD = "ADD";
    static final String ADD_MEAL = "ADD_MEAL";
    static final String UNDO = "UNDO";
    static final String BATCH = "BATCH";
    static final String APPLIED = "APPLIED";
    /** 채팅에 붙인 구글 지도 링크 장소 넣기·바꾸기 (11-30). items[0] = 장소 (key: A:·R:·G:, stopType = 장소 종류) */
    static final String ADD_LINK = "ADD_LINK";
    static final String REPLACE_LINK = "REPLACE_LINK";

    /** 예전 모양 */
    PendingEdit(String kind, int version, Long stopId, Integer day, Integer position, List<Long> stopIds,
                List<Option> options, String before) {
        this(kind, version, stopId, day, position, stopIds, options, before, null, null, null, null);
    }

    /** @param id 식당 또는 관광지 id */
    record Option(Long id, String label) {
    }

    /**
     * 여러 변경 중 하나. 앞 변경을 적용하면 항목 id 가 바뀌므로 항목을 "종류:id"(A:관광지 · R:식당 · G:구글 장소)와 날로 가리킨다
     *
     * @param kind     REPLACE_MEAL · REPLACE_ATTRACTION · DELETE · MOVE · MOVE_DAY · ADD · ADD_MEAL
     * @param day      항목이 있는 날 (ADD 는 넣을 날)
     * @param key      바꾸거나 빼거나 옮길 항목
     * @param toDay    MOVE_DAY 에서 옮길 날
     * @param afterKey 이 항목 뒤에 (START = 맨 앞, null = 기본 자리)
     * @param optionId 바꾸거나 넣을 곳 (식당·관광지 id)
     * @param stopType ADD_MEAL 의 LUNCH · DINNER · CAFE
     * @param label    안내 한 줄
     */
    record Item(String kind, int day, String key, Integer toDay, String afterKey, Long optionId, String stopType,
                String label) {
    }

    /** 선택지가 여러 개라 번호로 골라야 하는지 */
    boolean needsChoice() {
        return options != null && options.size() > 1;
    }

    /** 기다리는 변경인지 (APPLIED 표시는 아니다) */
    boolean awaiting() {
        return !APPLIED.equals(kind);
    }
}

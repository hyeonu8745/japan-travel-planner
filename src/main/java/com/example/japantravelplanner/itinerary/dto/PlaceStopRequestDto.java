package com.example.japantravelplanner.itinerary.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 장소 넣기·바꾸기 (11-29, 7·8단계 공통). 장소 찾기 목록(GET /places/search)이나 링크 결과(POST /places/from-link)에서 고른 것.
 *
 * @param source      OUR_DATA 우리 데이터 · GOOGLE 링크로 찾은 Google 장소
 * @param kind        ATTRACTION · RESTAURANT · CAFE (목록의 type)
 * @param id          우리 데이터 id (OUR_DATA)
 * @param placeId     Google 장소 id (GOOGLE, 링크로 찾은 뒤 1시간 안)
 * @param stopType    일정에서의 역할 ATTRACTION · LUNCH · DINNER · CAFE (비우면 관광지는 ATTRACTION, 카페는 CAFE, 식당은 꼭 정해야 함).
 *                    바꾸기에서는 원래 항목의 역할을 그대로 쓴다
 * @param position    넣을 자리 (0 = 맨 앞, 그날 항목 수 = 맨 뒤). 바꾸기에서는 쓰지 않는다
 * @param stayMinutes 머무는 시간 (비우면 종류별 기본값)
 * @param version     화면에 보고 있는 일정 버전 (선택). 최신이 아니면 409
 */
public record PlaceStopRequestDto(
        @NotBlank(message = "장소를 골라주세요.") String source,
        @NotBlank(message = "장소 종류가 없어요.") String kind,
        Long id,
        @Size(max = 300) String placeId,
        String stopType,
        @Min(value = 0, message = "넣을 자리가 올바르지 않습니다.") Integer position,
        @Min(value = 10, message = "머무는 시간은 10분 이상이에요.") @Max(value = 600, message = "머무는 시간은 10시간까지예요.") Integer stayMinutes,
        Integer version
) {
}

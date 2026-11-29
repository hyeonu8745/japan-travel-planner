package com.example.japantravelplanner.place;

/**
 * 장소 찾기 목록 한 줄 (11-29, 7·8단계 C). 우리 데이터(관광지·식당·카페)이면 id 가 있고, Google 장소면 placeId 만 있다.
 *
 * @param type        ATTRACTION 관광지 · RESTAURANT 식당 · CAFE 카페
 * @param source      OUR_DATA 우리 데이터 · GOOGLE 구글 지도 링크로 찾은 곳
 * @param id          우리 데이터 id (Google 장소면 null)
 * @param placeId     Google 장소 id (없으면 null)
 * @param name        원래 이름 (일본어)
 * @param nameKo      한국어 이름 (없으면 null → 화면은 원래 이름)
 * @param city        도시 코드, cityLabel 도시 이름
 * @param category    관광지 종류(TEMPLE 등) 또는 식당 장르(タベログ 장르, 쉼표)
 * @param rating      평점 (관광지 Google, 식당 타베로그), reviewCount 리뷰 수
 * @param budgetLunch 점심 예산, budgetDinner 저녁 예산 (식당만)
 * @param closedDays  휴무·휴관 요일 (한국어, 없으면 null)
 * @param station     가까운 역 (예: "別府駅 264m", 식당만)
 * @param mustSee     꼭 가는 곳 (관광지만)
 * @param photo       대표 사진 썸네일 (우리 데이터 관광지만, 없으면 null)
 * @param address     주소 (Google 장소만, 우리 데이터는 상세에서)
 */
public record PlaceItem(String type, String source, Long id, String placeId, String name, String nameKo,
                        String city, String cityLabel, String category, Double rating, Integer reviewCount,
                        String budgetLunch, String budgetDinner, String closedDays, String station,
                        boolean mustSee, String photo, String address, double lat, double lng) {

    public static final String ATTRACTION = "ATTRACTION";
    public static final String RESTAURANT = "RESTAURANT";
    public static final String CAFE = "CAFE";
    public static final String OUR_DATA = "OUR_DATA";
    public static final String GOOGLE = "GOOGLE";
}

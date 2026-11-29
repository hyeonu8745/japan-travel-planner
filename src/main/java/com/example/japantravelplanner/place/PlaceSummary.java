package com.example.japantravelplanner.place;

import com.example.japantravelplanner.attraction.info.VisitInfo;
import com.example.japantravelplanner.itinerary.dto.ItineraryResponseDto;

import java.util.List;

/**
 * 장소 상세 첫 화면 = 우리 데이터만 (11-29, 사용자 결정 "상세는 우리 데이터 먼저"). Google 호출 없음, 비용 없음.
 * Google 정보(리뷰·사진 더 보기·영업시간)는 화면의 버튼으로 예전 상세 API(…/details)를 부른다.
 * 식당은 한국인 리뷰 분석이 핵심이라 화면이 열리면 …/details 를 자동으로 이어 부른다.
 */
public final class PlaceSummary {

    private PlaceSummary() {
    }

    /**
     * 관광지 요약.
     *
     * @param kind          종류 코드 (TEMPLE 등), labels 종류 한국어 이름표
     * @param rating        Google 평점 (저장된 값, 없을 수 있음)
     * @param photo         위키미디어 사진 (작가·라이선스 표시), 없으면 null → "사진 보기" 버튼(Google)
     * @param info          운영 시간·휴관일·입장료·예약·공식 링크·야경
     * @param googleDetails Google 상세(리뷰·사진)를 볼 수 있는지 (장소 id 가 있음)
     * @param mapsUrl       구글 지도에서 열기 (비용 없음)
     */
    public record AttractionDto(Long id, String name, String nameKo, String nameEn, String city, String cityLabel,
                                String kind, List<String> labels, Double rating, Integer reviewCount, boolean mustSee,
                                boolean nightView, ItineraryResponseDto.PhotoDto photo, String historyNote,
                                VisitInfo info, String address, Double lat, Double lng, boolean googleDetails,
                                String mapsUrl) {
    }

    /**
     * 식당·카페 요약.
     *
     * @param type          RESTAURANT · CAFE
     * @param genre         장르 원문, genreLabels 한국어
     * @param budgetLunch   "￥1,000～￥1,999" (체인점은 브랜드 예산), budgetDinner 같음
     * @param krwPerYen     지금 환율 (원 = 엔 × 이 값, 화면에서 "약 9,000~18,000원")
     * @param closedDays    휴무 요일 한국어 ("화요일, 수요일"), holiday 원문
     * @param station       가까운 역 ("別府駅 264m")
     * @param chainName     체인점이면 브랜드 한국어 이름
     * @param badges        표시 칩: KOREAN_MENU 한국어 메뉴 · HYAKUMEITEN 백명점 · AWARD 수상 · RESERVATION_ONLY 예약제 ·
     *                      SMOKING 전 좌석 흡연 · NO_HOLIDAY 연중무휴 · HOLIDAY_CLOSED 공휴일 휴무
     * @param googleDetails 리뷰 분석(…/details)을 부를 수 있는지
     */
    public record RestaurantDto(Long id, String type, String name, String nameKo, String city, String cityLabel,
                                String genre, List<String> genreLabels, Double rating, Integer reviewCount,
                                String budgetLunch, String budgetDinner, Double krwPerYen, String closedDays,
                                String holiday, String openingHours, String station, String address,
                                Double lat, Double lng, String chainName, String awardMedal, List<String> badges,
                                boolean googleDetails, String mapsUrl) {
    }
}

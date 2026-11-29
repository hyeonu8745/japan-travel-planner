package com.example.japantravelplanner.attraction.controller;

import com.example.japantravelplanner.attraction.dto.AttractionDetailResponseDto;
import com.example.japantravelplanner.attraction.dto.AttractionResponseDto;
import com.example.japantravelplanner.attraction.dto.PhotoUriResponseDto;
import com.example.japantravelplanner.attraction.service.AttractionDetailService;
import com.example.japantravelplanner.attraction.dto.AttractionSearchCondition;
import com.example.japantravelplanner.attraction.service.AttractionService;
import com.example.japantravelplanner.global.dto.PageResponseDto;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관광지 API. 검색은 로그인 없이, 상세·사진은 Google 요금이 들어서 로그인한 사용자만 (SecurityConfig).
 */
@RestController
@RequiredArgsConstructor
public class AttractionController {

    private final com.example.japantravelplanner.place.PlaceSummaryService placeSummaryService;

    /** 상세 첫 화면: 우리 데이터만 (Google 호출 없음, 로그인 없이). Google 리뷰·사진은 …/details 버튼으로 (11-29) */
    @GetMapping("/api/attractions/{attractionId}/summary")
    public com.example.japantravelplanner.place.PlaceSummary.AttractionDto summary(@PathVariable Long attractionId) {
        return placeSummaryService.attraction(attractionId);
    }

    private final AttractionService attractionService;
    private final AttractionDetailService attractionDetailService;

    /** 관광지 조합 검색 (구·종류·최소 평점·리뷰 수·위치 반경, 정렬, 페이지). 로그인 없이 */
    @GetMapping("/api/attractions/search")
    public PageResponseDto<AttractionResponseDto> searchAttractions(AttractionSearchCondition condition) {
        return attractionService.search(condition);
    }

    /** 관광지 상세 (사진 목록·소개·영업시간·리뷰). Google에서 볼 때마다 받아온다. 로그인 필요 */
    @GetMapping("/api/attractions/{attractionId}/details")
    public AttractionDetailResponseDto details(@PathVariable Long attractionId) {
        return attractionDetailService.details(attractionId);
    }

    /** 상세에서 받은 사진 이름 → 화면에 띄울 사진 주소. 로그인 필요 */
    @GetMapping("/api/attractions/{attractionId}/photo")
    public PhotoUriResponseDto photo(@PathVariable Long attractionId,
                                     @RequestParam String name,
                                     @RequestParam(required = false) Integer maxWidthPx) {
        return attractionDetailService.photo(attractionId, name, maxWidthPx);
    }
}
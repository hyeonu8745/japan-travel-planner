package com.example.japantravelplanner.itinerary.controller;

import com.example.japantravelplanner.itinerary.budget.BudgetSummaryDto;
import com.example.japantravelplanner.itinerary.budget.BudgetSummaryService;
import com.example.japantravelplanner.itinerary.dto.AddAttractionCandidatesResponseDto;
import com.example.japantravelplanner.itinerary.dto.AddAttractionRequestDto;
import com.example.japantravelplanner.itinerary.dto.AttractionCandidatesResponseDto;
import com.example.japantravelplanner.itinerary.dto.ItineraryConfirmResponseDto;
import com.example.japantravelplanner.itinerary.dto.ItineraryResponseDto;
import com.example.japantravelplanner.itinerary.dto.RainPlanDto;
import com.example.japantravelplanner.itinerary.dto.ItineraryVersionDto;
import com.example.japantravelplanner.itinerary.dto.ReplaceAttractionRequestDto;
import com.example.japantravelplanner.itinerary.dto.ReorderStopsRequestDto;
import com.example.japantravelplanner.itinerary.dto.ReplaceStopRequestDto;
import com.example.japantravelplanner.itinerary.dto.StopCandidatesResponseDto;
import com.example.japantravelplanner.itinerary.dto.TransitChoiceRequestDto;
import com.example.japantravelplanner.itinerary.dto.TransferChoiceRequestDto;
import com.example.japantravelplanner.itinerary.naming.KoreanNameService;
import com.example.japantravelplanner.itinerary.service.ItineraryAttractionEditService;
import com.example.japantravelplanner.itinerary.service.ItineraryEditService;
import com.example.japantravelplanner.itinerary.service.ItineraryGenerationService;
import com.example.japantravelplanner.itinerary.service.ItineraryStopEditService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 일정 API. 계산·수정은 서비스가 하고, 응답의 한국어 이름이 비어 있으면 여기서 채운다(KoreanNameService.fill).
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/trips/{tripId}/itinerary")
public class ItineraryController {

    private final ItineraryGenerationService generationService;
    private final ItineraryEditService editService;
    private final ItineraryAttractionEditService attractionEditService;
    private final ItineraryStopEditService stopEditService;
    // 일정 응답에 한국어 이름이 비어 있으면 채운다 (예전 일정, 교체·추가로 새로 들어온 곳). 서비스 트랜잭션이 끝난 뒤라 AI 호출이 트랜잭션 밖
    private final KoreanNameService koreanNames;
    private final BudgetSummaryService budgetSummaryService;
    private final com.example.japantravelplanner.itinerary.service.ManualPlanService manualPlanService;
    private com.example.japantravelplanner.place.GooglePlaceRefresher placeRefresher;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setPlaceRefresher(com.example.japantravelplanner.place.GooglePlaceRefresher placeRefresher) {
        this.placeRefresher = placeRefresher;
    }

    /** 일정 만들기 (다시 호출하면 새 버전). Terra 호출이 있어 수 초~수십 초 걸릴 수 있다 */
    @PostMapping
    public ResponseEntity<ItineraryResponseDto> generate(@AuthenticationPrincipal Long userId,
                                                         @PathVariable Long tripId) {
        return ResponseEntity.status(HttpStatus.CREATED).body(koreanNames.fill(generationService.generate(userId, tripId)));
    }

    /** 가장 최근 버전의 일정 */
    @GetMapping
    public ItineraryResponseDto getLatest(@AuthenticationPrincipal Long userId,
                                          @PathVariable Long tripId) {
        ItineraryResponseDto latest = generationService.getLatest(userId, tripId);   // 내 여행인지 먼저 확인
        // 링크로 넣은 Google 장소의 좌표가 30일 지났으면 다시 받는다 (약관, 11-29). 고쳤으면 다시 읽는다
        if (placeRefresher != null && placeRefresher.refreshStale(tripId) > 0) {
            latest = generationService.getLatest(userId, tripId);
        }
        return koreanNames.fill(latest);
    }

    /**
     * 일정 [완성]. 확인 대기(AWAITING_CONFIRMATION)면 GENERATED로 바꾼다. 여러 번 불러도 같은 결과.
     * 일정이 없거나 조건이 바뀌어 다시 만들어야 하는 상태면 409
     */
    @PostMapping("/confirm")
    public ItineraryConfirmResponseDto confirm(@AuthenticationPrincipal Long userId, @PathVariable Long tripId) {
        ItineraryConfirmResponseDto confirmed = generationService.confirm(userId, tripId);
        return confirmed.withItinerary(koreanNames.fill(confirmed.itinerary()));
    }

    /** 비 오는 날 대안 미리보기. 그날 실외 관광지를 근처 실내 장소로 바꾼 순서·시각, 저장하지 않는다 */
    @GetMapping("/days/{dayNumber}/rain-plan")
    public RainPlanDto rainPlan(@AuthenticationPrincipal Long userId, @PathVariable Long tripId,
                                @PathVariable int dayNumber) {
        return attractionEditService.rainPlan(userId, tripId, dayNumber);
    }

    /** 비 오는 날 대안 적용 → 새 버전(EDITED). 본문 {version}은 선택 (미리보기의 version을 보내면 그 사이 바뀌었을 때 409) */
    @PostMapping("/days/{dayNumber}/rain-plan")
    public ItineraryResponseDto applyRainPlan(@AuthenticationPrincipal Long userId, @PathVariable Long tripId,
                                              @PathVariable int dayNumber,
                                              @RequestBody(required = false) RainPlanDto.ApplyRequest request) {
        return koreanNames.fill(attractionEditService.applyRainPlan(userId, tripId, dayNumber,
                request == null ? null : request.version()));
    }

    /** 가장 최근 일정의 식비 요약. 교통비·숙박비·입장료·쇼핑은 제외 */
    @GetMapping("/budget")
    public BudgetSummaryDto budget(@AuthenticationPrincipal Long userId, @PathVariable Long tripId) {
        return budgetSummaryService.summarize(userId, tripId);
    }

    /** 식당(점심·저녁)·쉬는 시간 카페 항목 하나를 바꿀 때 고를 수 있는 후보 (카페는 11-29부터) */
    @GetMapping("/stops/{stopId}/candidates")
    public StopCandidatesResponseDto candidates(@AuthenticationPrincipal Long userId,
                                                @PathVariable Long tripId,
                                                @PathVariable Long stopId) {
        return editService.candidates(userId, tripId, stopId);
    }

    /** 식당 교체. 새 버전(EDITED)으로 저장하고 전체 일정을 돌려준다 */
    @PostMapping("/stops/{stopId}/replace")
    public ItineraryResponseDto replace(@AuthenticationPrincipal Long userId,
                                        @PathVariable Long tripId,
                                        @PathVariable Long stopId,
                                        @Valid @RequestBody ReplaceStopRequestDto request) {
        return koreanNames.fill(editService.replace(userId, tripId, stopId, request.restaurantId()));
    }

    /** 관광지 항목(낮 관광지 또는 저녁 뒤 야경 장소) 하나를 바꿀 때 고를 수 있는 후보 */
    @GetMapping("/stops/{stopId}/attraction-candidates")
    public AttractionCandidatesResponseDto attractionCandidates(@AuthenticationPrincipal Long userId,
                                                                @PathVariable Long tripId,
                                                                @PathVariable Long stopId) {
        return attractionEditService.candidates(userId, tripId, stopId);
    }

    /** 관광지 교체. 새 버전(EDITED)으로 저장하고 전체 일정을 돌려준다 */
    @PostMapping("/stops/{stopId}/replace-attraction")
    public ItineraryResponseDto replaceAttraction(@AuthenticationPrincipal Long userId,
                                                  @PathVariable Long tripId,
                                                  @PathVariable Long stopId,
                                                  @Valid @RequestBody ReplaceAttractionRequestDto request) {
        return koreanNames.fill(attractionEditService.replace(userId, tripId, stopId, request.attractionId()));
    }

    /**
     * 앞 장소 → 이 항목 구간의 대중교통 경로 고르기 (travel.routeOptions[].key, 비우면 추천으로).
     * 시각이 바뀌지 않아 새 버전 없이 지금 버전에 저장하고 전체 일정을 돌려준다 (11-29)
     */
    @PutMapping("/stops/{stopId}/transit-route")
    public ItineraryResponseDto chooseTransit(@AuthenticationPrincipal Long userId,
                                              @PathVariable Long tripId,
                                              @PathVariable Long stopId,
                                              @Valid @RequestBody TransitChoiceRequestDto request) {
        return koreanNames.fill(stopEditService.chooseTransit(userId, tripId, stopId, request.key()));
    }

    /** 당일치기 날 숙소 ↔ 출발역 구간 경로 고르기 (12-02). kind = DAY_TRIP_GO · DAY_TRIP_BACK, key 는 transfers[].routeOptions[].key (비우면 추천) */
    @PutMapping("/days/{dayNumber}/transit-route")
    public ItineraryResponseDto chooseTransfer(@AuthenticationPrincipal Long userId,
                                               @PathVariable Long tripId,
                                               @PathVariable int dayNumber,
                                               @Valid @RequestBody TransferChoiceRequestDto request) {
        return koreanNames.fill(stopEditService.chooseTransfer(userId, tripId, dayNumber, request.kind(), request.key()));
    }

    /**
     * 장소 찾기(GET /api/trips/{tripId}/places/search)·링크(POST …/places/from-link)에서 고른 곳을 그날 넣기 (11-29).
     * 관광지·식당·카페·Google 장소 모두. 새 버전(EDITED)
     */
    @PostMapping("/days/{dayNumber}/places")
    public ItineraryResponseDto addPlace(@AuthenticationPrincipal Long userId, @PathVariable Long tripId,
                                         @PathVariable int dayNumber,
                                         @Valid @RequestBody com.example.japantravelplanner.itinerary.dto.PlaceStopRequestDto request) {
        return koreanNames.fill(stopEditService.addPlace(userId, tripId, dayNumber, request));
    }

    /** 항목을 장소 찾기·링크에서 고른 곳으로 바꾸기 (역할·자리 그대로, 카페 바꾸기 포함). 새 버전 */
    @PostMapping("/stops/{stopId}/replace-place")
    public ItineraryResponseDto replacePlace(@AuthenticationPrincipal Long userId, @PathVariable Long tripId,
                                             @PathVariable Long stopId,
                                             @Valid @RequestBody com.example.japantravelplanner.itinerary.dto.PlaceStopRequestDto request) {
        return koreanNames.fill(stopEditService.replacePlace(userId, tripId, stopId, request));
    }

    /** 항목을 다른 날(또는 같은 날 다른 자리)로 옮기기. 두 날 시각을 다시 계산해 새 버전 */
    @PostMapping("/stops/{stopId}/move")
    public ItineraryResponseDto moveStop(@AuthenticationPrincipal Long userId, @PathVariable Long tripId,
                                         @PathVariable Long stopId,
                                         @Valid @RequestBody com.example.japantravelplanner.itinerary.dto.MoveStopRequestDto request) {
        return koreanNames.fill(stopEditService.moveStop(userId, tripId, stopId, request.dayNumber(), request.position(),
                request.version()));
    }

    /** 항목 하나(관광지·점심·저녁) 삭제. 새 버전(EDITED)으로 저장하고 전체 일정을 돌려준다 */
    @DeleteMapping("/stops/{stopId}")
    public ItineraryResponseDto deleteStop(@AuthenticationPrincipal Long userId,
                                           @PathVariable Long tripId,
                                           @PathVariable Long stopId) {
        return koreanNames.fill(stopEditService.deleteStop(userId, tripId, stopId));
    }

    /** 같은 날 안에서 항목 순서 바꾸기 (그날의 모든 항목 id를 원하는 순서대로). 새 버전(EDITED)으로 저장 */
    @PutMapping("/days/{dayNumber}/order")
    public ItineraryResponseDto reorder(@AuthenticationPrincipal Long userId,
                                        @PathVariable Long tripId,
                                        @PathVariable int dayNumber,
                                        @Valid @RequestBody ReorderStopsRequestDto request) {
        return koreanNames.fill(stopEditService.reorder(userId, tripId, dayNumber, request.stopIds(), request.version()));
    }

    /** 그날 position 자리(0이면 맨 앞)에 넣을 수 있는 관광지 후보 */
    @GetMapping("/days/{dayNumber}/attraction-candidates")
    public AddAttractionCandidatesResponseDto addCandidates(@AuthenticationPrincipal Long userId,
                                                            @PathVariable Long tripId,
                                                            @PathVariable int dayNumber,
                                                            @RequestParam int position) {
        return stopEditService.addCandidates(userId, tripId, dayNumber, position);
    }

    /** 그날 position 자리에 관광지 넣기. 새 버전(EDITED)으로 저장하고 전체 일정을 돌려준다 */
    @PostMapping("/days/{dayNumber}/attractions")
    public ItineraryResponseDto addAttraction(@AuthenticationPrincipal Long userId,
                                              @PathVariable Long tripId,
                                              @PathVariable int dayNumber,
                                              @Valid @RequestBody AddAttractionRequestDto request) {
        return koreanNames.fill(stopEditService.addAttraction(userId, tripId, dayNumber, request.attractionId(),
                request.position(), request.version()));
    }

    // ===================== 직접 짜기 (11-29) =====================

    /** 직접 짜기 시작: 빈 날들로 새 버전(MANUAL). 자동 일정에서 바꿔도 이전 버전은 이력에 남는다 */
    @PostMapping("/manual")
    public ResponseEntity<ItineraryResponseDto> startManual(@AuthenticationPrincipal Long userId, @PathVariable Long tripId) {
        return ResponseEntity.status(HttpStatus.CREATED).body(manualPlanService.start(userId, tripId));
    }

    /** 항목 머무는 시간 바꾸기 (10~600분). 그날 시각을 다시 계산해 새 버전 */
    @PutMapping("/stops/{stopId}/stay")
    public ItineraryResponseDto setStay(@AuthenticationPrincipal Long userId, @PathVariable Long tripId,
                                        @PathVariable Long stopId,
                                        @Valid @RequestBody com.example.japantravelplanner.itinerary.dto.StayMinutesRequestDto request) {
        return koreanNames.fill(stopEditService.setStay(userId, tripId, stopId, request.minutes(), request.version()));
    }

    /** 날 제목 바꾸기 (11-30). 비우면 지역 이름으로. 항목·시각은 그대로 새 버전 */
    @PutMapping("/days/{dayNumber}/title")
    public ItineraryResponseDto renameDay(@AuthenticationPrincipal Long userId, @PathVariable Long tripId,
                                          @PathVariable int dayNumber,
                                          @Valid @RequestBody com.example.japantravelplanner.itinerary.dto.DayTitleRequestDto request) {
        return koreanNames.fill(stopEditService.renameDay(userId, tripId, dayNumber, request.title(), request.version()));
    }

    /** 동선 정리: 식당·카페 자리는 그대로, 그 사이 관광지 순서를 가장 짧게. 이미 가장 짧으면 400 */
    @PostMapping("/days/{dayNumber}/optimize")
    public ItineraryResponseDto optimize(@AuthenticationPrincipal Long userId, @PathVariable Long tripId,
                                         @PathVariable int dayNumber,
                                         @RequestBody(required = false) com.example.japantravelplanner.itinerary.dto.VersionRequestDto request) {
        return koreanNames.fill(stopEditService.optimize(userId, tripId, dayNumber, request == null ? null : request.version()));
    }

    /** 그날 position 자리에 넣을 식당·카페 추천 (type = LUNCH · DINNER · CAFE). 고른 곳은 POST /days/{n}/places */
    @GetMapping("/days/{dayNumber}/meal-suggestions")
    public StopCandidatesResponseDto mealSuggestions(@AuthenticationPrincipal Long userId, @PathVariable Long tripId,
                                                     @PathVariable int dayNumber,
                                                     @RequestParam com.example.japantravelplanner.itinerary.planner.StopType type,
                                                     @RequestParam int position) {
        return editService.suggestions(userId, tripId, dayNumber, type, position);
    }

    /** 변경 이력: 이 여행의 모든 버전 (최신이 먼저) */
    @GetMapping("/versions")
    public List<ItineraryVersionDto> versions(@AuthenticationPrincipal Long userId, @PathVariable Long tripId) {
        return editService.versions(userId, tripId);
    }

    /** 특정 버전의 일정 (보기 전용) */
    @GetMapping("/versions/{versionNo}")
    public ItineraryResponseDto version(@AuthenticationPrincipal Long userId,
                                        @PathVariable Long tripId,
                                        @PathVariable int versionNo) {
        return koreanNames.fill(editService.version(userId, tripId, versionNo));
    }

    /** 이 버전으로 되돌리기. 새 버전(RESTORED)으로 저장하고 전체 일정을 돌려준다 */
    @PostMapping("/versions/{versionNo}/restore")
    public ItineraryResponseDto restore(@AuthenticationPrincipal Long userId,
                                        @PathVariable Long tripId,
                                        @PathVariable int versionNo) {
        return koreanNames.fill(editService.restore(userId, tripId, versionNo));
    }
}

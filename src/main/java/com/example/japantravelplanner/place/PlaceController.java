package com.example.japantravelplanner.place;

import com.example.japantravelplanner.trip.repository.TripRepository;
import com.example.japantravelplanner.trip.service.TripAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 일정에 넣을 장소 찾기 (11-29, 7·8단계 C). 넣기는 공통 넣기·바꾸기 API 에서 한다.
 * - 우리 데이터 검색: 입력하는 동안 바로 (Google 호출 없음)
 * - 구글 지도 링크: 우리 데이터에 없는 곳 (Google 기본 정보 1건, 하루 상한)
 */
@RestController
@RequestMapping("/api/trips/{tripId}/places")
@RequiredArgsConstructor
public class PlaceController {

    private final TripRepository tripRepository;
    private final PlaceSearchService searchService;
    private final PlaceLinkService linkService;

    /** 링크 요청 */
    public record LinkRequest(@NotBlank(message = "구글 지도 링크를 붙여 주세요.") @Size(max = 2000) String url) {
    }

    /**
     * 여행 권역 안 우리 데이터 검색 (일본어·한국어·영어 이름, 띄어쓰기 무시).
     * @param type ATTRACTION · RESTAURANT · CAFE (비우면 전부)
     */
    @GetMapping("/search")
    @Transactional(readOnly = true)
    public List<PlaceItem> search(@AuthenticationPrincipal Long userId, @PathVariable Long tripId,
                                  @RequestParam String q, @RequestParam(required = false) String type,
                                  @RequestParam(defaultValue = "20") int limit) {
        var trip = TripAccess.owned(tripRepository, userId, tripId);
        return searchService.search(trip, q, type == null || type.isBlank() ? null : type.toUpperCase(java.util.Locale.ROOT), limit);
    }

    /** 구글 지도 공유 링크 → 장소 + 검사 결과 (allowed=false 면 넣을 수 없음, 이유는 blocks) */
    @PostMapping("/from-link")
    public PlaceLinkService.LinkPlace fromLink(@AuthenticationPrincipal Long userId, @PathVariable Long tripId,
                                               @Valid @RequestBody LinkRequest request) {
        var trip = TripAccess.owned(tripRepository, userId, tripId);
        return linkService.resolve(userId, trip, request.url());
    }
}

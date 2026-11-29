package com.example.japantravelplanner.facility.controller;

import com.example.japantravelplanner.facility.dto.FacilityDto;
import com.example.japantravelplanner.facility.dto.StaySurroundingsDto;
import com.example.japantravelplanner.facility.entity.FacilityType;
import com.example.japantravelplanner.facility.service.FacilityService;
import com.example.japantravelplanner.global.exception.BadRequestException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 편의 시설 (11-29, 8단계 E). 로그인 필요 */
@RestController
@RequiredArgsConstructor
public class FacilityController {

    private final FacilityService facilityService;

    /**
     * 위치 주변 편의 시설 (지도 표시용)
     * @param types 쉼표로 (CONVENIENCE,ATM,LOCKER,EXCHANGE,INFO,PUBLIC_BATH,TOILETS,ELEVATORS …)
     */
    @GetMapping("/api/facilities")
    public List<FacilityDto> near(@RequestParam double lat, @RequestParam double lng,
                                  @RequestParam String types,
                                  @RequestParam(defaultValue = "800") int radius,
                                  @RequestParam(defaultValue = "5") int limit) {
        return facilityService.near(lat, lng, parse(types), radius, limit);
    }

    /** 숙소 주변 요약 + 첫날·마지막 날·숙소 옮기는 날 짐 안내 */
    @GetMapping("/api/trips/{tripId}/facilities/around-stays")
    public StaySurroundingsDto aroundStays(@AuthenticationPrincipal Long userId, @PathVariable Long tripId) {
        return facilityService.aroundStays(userId, tripId);
    }

    static Set<FacilityType> parse(String types) {
        Set<FacilityType> set = EnumSet.noneOf(FacilityType.class);
        for (String t : types.split(",")) {
            if (t.isBlank()) continue;
            try {
                set.add(FacilityType.valueOf(t.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                throw new BadRequestException("편의 시설 종류를 확인해 주세요. (예: CONVENIENCE, ATM, LOCKER)");
            }
        }
        return set;
    }
}

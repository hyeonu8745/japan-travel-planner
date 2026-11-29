package com.example.japantravelplanner.place;

import com.example.japantravelplanner.global.exception.BadRequestException;
import com.example.japantravelplanner.trip.region.City;
import com.example.japantravelplanner.trip.region.Region;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 취향 "다녀온 곳 빼기"에 쓰는 목록 (11-29). 여행을 만들기 전(조건 화면)에도 부르므로 여행 id 가 없다. 로그인 필요
 */
@RestController
@RequiredArgsConstructor
public class MustSeeController {

    private final PlaceSearchService searchService;

    /**
     * 권역(또는 도시들)의 꼭 가는 관광지.
     * @param region 권역 코드 (KANSAI 등). cities 가 있으면 그 도시만 (쉼표, 숙소 도시 + 당일치기 도시)
     */
    @GetMapping("/api/places/must-see")
    @Transactional(readOnly = true)
    public List<PlaceItem> mustSee(@RequestParam(required = false) String region,
                                   @RequestParam(required = false) String cities) {
        List<City> list = new ArrayList<>();
        if (cities != null && !cities.isBlank()) {
            for (String c : cities.split(",")) {
                list.add(City.of(c.trim()).orElseThrow(() -> new BadRequestException("도시 코드를 확인해주세요. (예: OSAKA, KYOTO)")));
            }
        } else if (region != null && !region.isBlank()) {
            Region r = Arrays.stream(Region.values()).filter(v -> v.name().equals(region.trim().toUpperCase(Locale.ROOT)))
                    .findFirst().orElseThrow(() -> new BadRequestException("권역을 확인해주세요. (예: KANSAI)"));
            list.addAll(City.inRegion(r));
        } else {
            throw new BadRequestException("권역이나 도시를 골라주세요.");
        }
        return searchService.mustSee(list);
    }

    /** 관광지 id 로 이름 등 (다녀온 곳 목록 보여 주기, 쉼표로 최대 50곳) */
    @GetMapping("/api/places/attractions")
    @Transactional(readOnly = true)
    public List<PlaceItem> attractions(@RequestParam String ids) {
        List<Long> list = new ArrayList<>();
        for (String part : ids.split(",")) {
            try {
                if (!part.isBlank()) list.add(Long.parseLong(part.trim()));
            } catch (NumberFormatException e) {
                throw new BadRequestException("관광지 id 를 확인해주세요.");
            }
        }
        return searchService.attractionsByIds(list);
    }
}

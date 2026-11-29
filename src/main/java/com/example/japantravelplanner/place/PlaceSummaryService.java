package com.example.japantravelplanner.place;

import com.example.japantravelplanner.attraction.entity.Attraction;
import com.example.japantravelplanner.attraction.info.VisitInfo;
import com.example.japantravelplanner.attraction.repository.AttractionRepository;
import com.example.japantravelplanner.exchange.ExchangeRateService;
import com.example.japantravelplanner.global.exception.NotFoundException;
import com.example.japantravelplanner.global.util.GeoUtils;
import com.example.japantravelplanner.itinerary.dictionary.PlaceTypeLabels;
import com.example.japantravelplanner.itinerary.dto.ItineraryResponseDto;
import com.example.japantravelplanner.itinerary.naming.GenreLabels;
import com.example.japantravelplanner.restaurant.entity.ChainCategory;
import com.example.japantravelplanner.restaurant.entity.Restaurant;
import com.example.japantravelplanner.restaurant.repository.RestaurantRepository;
import lombok.RequiredArgsConstructor;
import org.locationtech.jts.geom.Point;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** 장소 상세 첫 화면 (우리 데이터만, Google 호출 없음, 11-29) */
@Service
@RequiredArgsConstructor
public class PlaceSummaryService {

    private final AttractionRepository attractionRepository;
    private final RestaurantRepository restaurantRepository;
    private final PlaceTypeLabels typeLabels;
    private final ExchangeRateService exchangeRates;

    @Transactional(readOnly = true)
    public PlaceSummary.AttractionDto attraction(Long id) {
        Attraction a = attractionRepository.findById(id).orElseThrow(() -> new NotFoundException("관광지를 찾을 수 없습니다."));
        Point p = a.getLocation();
        Double lat = p == null ? null : GeoUtils.lat(p), lng = p == null ? null : GeoUtils.lng(p);
        String city = a.getCity() == null ? null : a.getCity().name();
        return new PlaceSummary.AttractionDto(a.getId(), a.getName(), blank(a.getNameKo()), blank(a.getNameEn()), city,
                a.getCity() == null ? null : a.getCity().label(), a.getKind() == null ? null : a.getKind().name(),
                typeLabels.toVisibleLabels(a.typesOrKind()), a.getRating(), a.getReviewCnt(), a.isMustSee(),
                a.isNightView(), ItineraryResponseDto.PhotoDto.of(a.getPhoto()), blank(a.getHistoryNote()),
                VisitInfo.of(a), blank(a.getAddress()), lat, lng,
                a.getPlaceId() != null && !a.getPlaceId().isBlank(), mapsUrl(a.getName(), a.getAddress(), lat, lng, a.getPlaceId()));
    }

    @Transactional(readOnly = true)
    public PlaceSummary.RestaurantDto restaurant(Long id) {
        Restaurant r = restaurantRepository.findById(id).orElseThrow(() -> new NotFoundException("식당을 찾을 수 없습니다."));
        Point p = r.getLocation();
        Double lat = p == null ? null : GeoUtils.lat(p), lng = p == null ? null : GeoUtils.lng(p);
        String genre = r.genreOrBrand();
        boolean cafe = PlaceSearchService.isCafe(genre)
                || (r.getBrand() != null && r.getBrand().getCategory() == ChainCategory.CAFE);
        String city = r.getCity() == null ? null : r.getCity().name();
        String lunch = r.getBudgetLunch(), dinner = r.getBudgetDinner();
        if (r.isChain() && r.getBrand() != null && r.getBrand().getBudgetMin() != null && blank(lunch) == null) {
            lunch = yenRange(r.getBrand().getBudgetMin(), r.getBrand().getBudgetMax());
            dinner = blank(dinner) == null ? lunch : dinner;
        }
        Double rate;
        try {
            rate = exchangeRates.current().krwPerYen();
        } catch (RuntimeException e) {
            rate = null;   // 환율을 못 받아도 상세는 보여 준다
        }
        // 장소 id 가 아직 없으면 …/details 가 처음 열 때 Google 에서 찾아 붙인다. 찾지 못했거나 폐업으로 확인된 곳만 false
        boolean google = !r.isExcludedByGoogleMatch();
        return new PlaceSummary.RestaurantDto(r.getId(), cafe ? PlaceItem.CAFE : PlaceItem.RESTAURANT, r.getName(),
                blank(r.getNameKo()), city, r.getCity() == null ? null : r.getCity().label(), genre, GenreLabels.of(genre),
                r.getRatingVal(), r.getReviewCnt(), blank(lunch), blank(dinner), rate,
                PlaceSearchService.koreanDays(r.getClosedDays()), blank(r.getHoliday()),
                blank(r.getOpeningHours() != null ? r.getOpeningHours() : r.getBusinessHours()),
                PlaceSearchService.shortStation(r.getNearestStation()), blank(r.getAddress()), lat, lng,
                r.getBrand() == null ? null : blank(r.getBrand().getNameKo()), blank(r.getAwardMedal()), badges(r),
                google, mapsUrl(r.getName(), r.getAddress(), lat, lng, r.getGooglePlaceId()));
    }

    static List<String> badges(Restaurant r) {
        List<String> b = new ArrayList<>();
        if (Boolean.TRUE.equals(r.getKoreanMenu())) b.add("KOREAN_MENU");
        if (Boolean.TRUE.equals(r.getHyakumeiten())) b.add("HYAKUMEITEN");
        if (r.getAwardMedal() != null && !r.getAwardMedal().isBlank()) b.add("AWARD");
        if (Boolean.TRUE.equals(r.getReservationOnly())) b.add("RESERVATION_ONLY");
        if (Boolean.TRUE.equals(r.getSmokingAllSeats())) b.add("SMOKING");
        if (Boolean.TRUE.equals(r.getNoRegularHoliday())) b.add("NO_HOLIDAY");
        if (Boolean.TRUE.equals(r.getClosedOnHolidays())) b.add("HOLIDAY_CLOSED");
        return b;
    }

    static String yenRange(Integer min, Integer max) {
        if (min == null) return null;
        if (max == null || max.equals(min)) return String.format("￥%,d", min);
        return String.format("￥%,d～￥%,d", min, max);
    }

    /**
     * 구글 지도에서 열기 (비용 없음). 장소 id 가 있으면 그 장소, 없으면 이름 + 주소, 주소도 없으면 좌표
     * (이름만으로 찾으면 체인점 다른 지점이 열릴 수 있어서)
     */
    static String mapsUrl(String name, String address, Double lat, Double lng, String placeId) {
        String base = "https://www.google.com/maps/search/?api=1&query=";
        if (placeId != null && !placeId.isBlank() && name != null) {
            return base + enc(name) + "&query_place_id=" + enc(placeId);
        }
        if (name != null && address != null && !address.isBlank()) return base + enc(name + " " + address);
        if (lat != null && lng != null) return base + enc(lat + "," + lng);
        return name == null ? null : base + enc(name);
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}

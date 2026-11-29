package com.example.japantravelplanner.place;

import com.example.japantravelplanner.attraction.entity.Attraction;
import com.example.japantravelplanner.attraction.entity.AttractionKind;
import com.example.japantravelplanner.attraction.entity.AttractionPhoto;
import com.example.japantravelplanner.attraction.repository.AttractionRepository;
import com.example.japantravelplanner.exchange.ExchangeRate;
import com.example.japantravelplanner.exchange.ExchangeRateService;
import com.example.japantravelplanner.global.exception.NotFoundException;
import com.example.japantravelplanner.itinerary.dictionary.PlaceTypeLabels;
import com.example.japantravelplanner.restaurant.entity.ChainBrand;
import com.example.japantravelplanner.restaurant.entity.ChainCategory;
import com.example.japantravelplanner.restaurant.entity.GoogleMatchStatus;
import com.example.japantravelplanner.restaurant.entity.Restaurant;
import com.example.japantravelplanner.restaurant.repository.RestaurantRepository;
import com.example.japantravelplanner.trip.region.City;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 장소 상세 첫 화면: 우리 데이터만 (11-29) */
class PlaceSummaryServiceTest {

    private static final GeometryFactory GF = new GeometryFactory(new PrecisionModel(), 4326);

    private final AttractionRepository attractions = mock(AttractionRepository.class);
    private final RestaurantRepository restaurants = mock(RestaurantRepository.class);
    private final PlaceTypeLabels labels = mock(PlaceTypeLabels.class);
    private final ExchangeRateService rates = mock(ExchangeRateService.class);
    private final PlaceSummaryService service = new PlaceSummaryService(attractions, restaurants, labels, rates);

    @Test
    void 관광지는_사진_운영_정보_지도_링크를_우리_데이터로() {
        Attraction a = Attraction.builder().id(1L).name("清水寺").nameKo("기요미즈데라").city(City.KYOTO).kind(AttractionKind.TEMPLE)
                .rating(4.6).reviewCnt(74618).mustSee(true).placeId("ChIJx")
                .photo(AttractionPhoto.builder().thumb("https://upload.wikimedia.org/x.jpg").artist("A").license("CC BY-SA 4.0").build())
                .fee("400").location(GF.createPoint(new Coordinate(135.7845, 34.9944))).build();
        when(attractions.findById(1L)).thenReturn(Optional.of(a));
        when(labels.toVisibleLabels(any())).thenReturn(List.of("사찰"));

        PlaceSummary.AttractionDto d = service.attraction(1L);

        assertThat(d.nameKo()).isEqualTo("기요미즈데라");
        assertThat(d.cityLabel()).isEqualTo("교토");
        assertThat(d.kind()).isEqualTo("TEMPLE");
        assertThat(d.labels()).containsExactly("사찰");
        assertThat(d.mustSee()).isTrue();
        assertThat(d.photo().url()).isEqualTo("https://upload.wikimedia.org/x.jpg");
        assertThat(d.googleDetails()).isTrue();
        assertThat(d.mapsUrl()).contains("query_place_id=ChIJx");
        verifyNoInteractions(rates);
    }

    @Test
    void 식당은_예산_환율_휴무_역_칩을_주고_Google에서_못_찾은_곳은_리뷰_분석을_끈다() {
        Restaurant r = Restaurant.builder().id(2L).name("そむり").city(City.BEPPU).genre("ステーキ,鉄板焼き").ratingVal(3.75)
                .reviewCnt(477).budgetLunch("￥2,000～￥2,999").budgetDinner("￥8,000～￥9,999").closedDays("MON")
                .nearestStation("別府駅から417m").address("大分県別府市北浜1-4-28").koreanMenu(true).hyakumeiten(true)
                .location(GF.createPoint(new Coordinate(131.5044, 33.2779))).build();
        when(restaurants.findById(2L)).thenReturn(Optional.of(r));
        when(rates.current()).thenReturn(new ExchangeRate(8.33, LocalDate.of(2026, 11, 29), "test"));

        PlaceSummary.RestaurantDto d = service.restaurant(2L);

        assertThat(d.type()).isEqualTo("RESTAURANT");
        assertThat(d.genreLabels()).isNotEmpty();
        assertThat(d.krwPerYen()).isEqualTo(8.33);
        assertThat(d.closedDays()).isEqualTo("월요일");
        assertThat(d.station()).isEqualTo("別府駅 417m");
        assertThat(d.badges()).containsExactly("KOREAN_MENU", "HYAKUMEITEN");
        assertThat(d.googleDetails()).isTrue();   // 장소 id 는 상세를 처음 열 때 찾는다
        assertThat(d.mapsUrl()).contains("query=").doesNotContain("query_place_id");

        Restaurant gone = Restaurant.builder().id(3L).name("x").genre("ラーメン").build();
        gone.recordGoogleMatch(GoogleMatchStatus.CLOSED, null, java.time.LocalDateTime.now());
        when(restaurants.findById(3L)).thenReturn(Optional.of(gone));
        assertThat(service.restaurant(3L).googleDetails()).isFalse();
    }

    @Test
    void 체인점은_브랜드_예산과_이름_카페_종류() {
        ChainBrand brand = ChainBrand.builder().id(1L).name("カフェ・ド・クリエ").nameKo("카페 드 크리에").category(ChainCategory.CAFE)
                .budgetMin(400).budgetMax(900).build();
        Restaurant r = Restaurant.builder().id(4L).name("カフェ・ド・クリエ").brand(brand).build();
        when(restaurants.findById(4L)).thenReturn(Optional.of(r));
        when(rates.current()).thenThrow(new IllegalStateException("환율 없음"));

        PlaceSummary.RestaurantDto d = service.restaurant(4L);

        assertThat(d.type()).isEqualTo("CAFE");
        assertThat(d.chainName()).isEqualTo("카페 드 크리에");
        assertThat(d.budgetLunch()).isEqualTo("￥400～￥900");
        assertThat(d.krwPerYen()).isNull();   // 환율을 못 받아도 상세는 나온다
    }

    @Test
    void 없는_장소는_404() {
        when(attractions.findById(9L)).thenReturn(Optional.empty());
        when(restaurants.findById(9L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.attraction(9L)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.restaurant(9L)).isInstanceOf(NotFoundException.class);
    }
}

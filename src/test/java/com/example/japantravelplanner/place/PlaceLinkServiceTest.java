package com.example.japantravelplanner.place;

import com.example.japantravelplanner.global.google.GooglePlacesClient;
import com.example.japantravelplanner.itinerary.naming.KoreanNameTranslator;
import com.example.japantravelplanner.trip.entity.Trip;
import com.example.japantravelplanner.trip.region.City;
import com.example.japantravelplanner.trip.region.Region;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 구글 지도 링크 → 넣을 장소 (11-29, 7·8단계 C) */
class PlaceLinkServiceTest {

    private final MapsLinkResolver resolver = mock(MapsLinkResolver.class);
    private final PlaceSearchService search = mock(PlaceSearchService.class);
    private final GooglePlacesClient places = mock(GooglePlacesClient.class);
    private final KoreanNameTranslator translator = mock(KoreanNameTranslator.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-29T03:00:00Z"), ZoneId.of("Asia/Seoul"));
    private final PlaceLinkService service = new PlaceLinkService(resolver, search, places, translator, new LinkQuota(2, clock), new LinkPlaceCache(clock));
    private final Trip kyoto = Trip.builder().region(Region.KANSAI).baseCity(City.KYOTO).build();

    private static PlaceItem ours(String name, double lat, double lng) {
        return new PlaceItem(PlaceItem.ATTRACTION, PlaceItem.OUR_DATA, 7L, null, name, "기요미즈데라", "KYOTO", "교토",
                "TEMPLE", 4.6, 1000, null, null, null, null, true, null, null, lat, lng);
    }

    private static GooglePlacesClient.BasicPlace google(String id, String name, double lat, double lng, String primary) {
        return new GooglePlacesClient.BasicPlace(id, new GooglePlacesClient.LocalizedText(name, "ja"), "京都府京都市",
                new GooglePlacesClient.LatLng(lat, lng), List.of(primary, "point_of_interest"), primary, "OPERATIONAL",
                "https://maps.google.com/?cid=1");
    }

    @Test
    void 링크의_장소_id가_우리_데이터에_있으면_Google을_부르지_않는다() {
        when(resolver.resolve(anyString())).thenReturn(new MapsLink("ChIJ_kiyomizu", "清水寺", 34.9948, 135.785, false));
        when(search.byPlaceId("ChIJ_kiyomizu")).thenReturn(Optional.of(ours("清水寺", 34.9948, 135.785)));

        var result = service.resolve(1L, kyoto, "https://maps.app.goo.gl/x");

        assertThat(result.place().source()).isEqualTo(PlaceItem.OUR_DATA);
        assertThat(result.check().allowed()).isTrue();
        verify(places, never()).basics(anyString());
    }

    @Test
    void 구글_장소가_그_자리의_우리_데이터와_이름이_같으면_우리_데이터로() {
        when(resolver.resolve(anyString())).thenReturn(new MapsLink(null, "清水寺", 34.9948, 135.785, false));
        when(places.findBasic("清水寺", 34.9948, 135.785)).thenReturn(Optional.of(google("ChIJ_k", "音羽山 清水寺", 34.9949, 135.7851, "buddhist_temple")));
        when(search.near(anyDouble(), anyDouble(), anyDouble())).thenReturn(List.of(ours("清水寺", 34.9948, 135.785)));

        var result = service.resolve(1L, kyoto, "x");

        assertThat(result.place().source()).isEqualTo(PlaceItem.OUR_DATA);
        assertThat(result.place().id()).isEqualTo(7L);
    }

    @Test
    void 우리_데이터에_없으면_구글_장소로_한국어_이름을_붙여_돌려준다() {
        when(resolver.resolve(anyString())).thenReturn(new MapsLink("ChIJ_new", null, null, null, false));
        when(places.basics("ChIJ_new")).thenReturn(Optional.of(google("ChIJ_new", "喫茶ソワレ", 35.0040, 135.7700, "cafe")));
        when(search.near(anyDouble(), anyDouble(), anyDouble())).thenReturn(List.of());
        when(translator.translate(any())).thenReturn(Map.of("g", "킷사 소와레"));

        var result = service.resolve(1L, kyoto, "x");

        assertThat(result.place().source()).isEqualTo(PlaceItem.GOOGLE);
        assertThat(result.place().placeId()).isEqualTo("ChIJ_new");
        assertThat(result.place().nameKo()).isEqualTo("킷사 소와레");
        assertThat(result.place().type()).isEqualTo(PlaceItem.CAFE);
        assertThat(result.check().allowed()).isTrue();
    }

    @Test
    void 길찾기_링크나_좌표만_있는_링크는_장소를_하나씩() {
        when(resolver.resolve("dir")).thenReturn(new MapsLink(null, null, 34.99, 135.77, true));
        when(resolver.resolve("pin")).thenReturn(new MapsLink(null, null, 34.99, 135.77, false));
        assertThatThrownBy(() -> service.resolve(1L, kyoto, "dir")).hasMessageContaining("길찾기 링크");
        assertThatThrownBy(() -> service.resolve(1L, kyoto, "pin")).hasMessageContaining("위치만 있는 링크");
        verify(places, never()).findBasic(anyString(), any(), any());
    }

    @Test
    void Google을_부르는_링크는_하루_상한이_있다() {
        when(resolver.resolve(anyString())).thenReturn(new MapsLink("ChIJ_new", null, null, null, false));
        when(places.basics("ChIJ_new")).thenReturn(Optional.of(google("ChIJ_new", "店", 35.0, 135.77, "restaurant")));
        when(search.near(anyDouble(), anyDouble(), anyDouble())).thenReturn(List.of());
        service.resolve(1L, kyoto, "x");
        service.resolve(1L, kyoto, "x");
        assertThatThrownBy(() -> service.resolve(1L, kyoto, "x")).hasMessageContaining("2번");
        service.resolve(2L, kyoto, "x");   // 다른 사용자는 따로
    }

    @Test
    void 이름이_비슷한지() {
        assertThat(PlaceLinkService.similar("清水寺", "音羽山 清水寺")).isTrue();
        assertThat(PlaceLinkService.similar("一蘭 渋谷店", "一蘭 渋谷店")).isTrue();
        assertThat(PlaceLinkService.similar("清水寺", "金閣寺")).isFalse();
        assertThat(PlaceLinkService.similar(null, "x")).isFalse();
    }
}

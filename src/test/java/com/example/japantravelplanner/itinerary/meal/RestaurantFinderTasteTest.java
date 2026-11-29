package com.example.japantravelplanner.itinerary.meal;

import com.example.japantravelplanner.restaurant.entity.Restaurant;
import com.example.japantravelplanner.restaurant.repository.RestaurantRepository;
import com.example.japantravelplanner.trip.entity.FoodStyle;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.*;

/** 조건 화면 음식 취향 (11-29): 유명 맛집·가성비·술·흡연석·한국어 메뉴 */
class RestaurantFinderTasteTest {

    private static final GeometryFactory GF = new GeometryFactory(new PrecisionModel(), 4326);

    private final RestaurantRepository repository = mock(RestaurantRepository.class);
    private final RestaurantFinder finder = new RestaurantFinder(repository, new MealProperties());

    private static Restaurant.RestaurantBuilder base(long id, String name, String genre) {
        return Restaurant.builder().id(id).name(name).genre(genre).ratingVal(3.60).reviewCnt(300)
                .budgetDinnerMax(4000).location(GF.createPoint(new Coordinate(139.70, 35.69)));
    }

    private List<String> dinner(FoodTaste taste, Restaurant... restaurants) {
        when(repository.findWithinRadius(anyDouble(), anyDouble(), anyDouble())).thenReturn(List.of(restaurants));
        FoodFilter filter = new FoodFilter(Set.of(), Set.of(), false).withTaste(taste);
        return finder.find(35.69, 139.70, Meal.DINNER, 5700, filter, Set.of(), 10).stream()
                .map(c -> c.restaurant().getName()).toList();
    }

    @Test
    void 유명_맛집이면_백명점이_앞에_온다() {
        Restaurant plain = base(1, "보통집", "洋食").ratingVal(3.62).build();
        Restaurant hyaku = base(2, "백명점", "ラーメン").hyakumeiten(true).build();
        assertThat(dinner(FoodTaste.NONE, plain, hyaku)).first().isEqualTo("보통집");
        assertThat(dinner(new FoodTaste(FoodStyle.FAMOUS, null, false, false), plain, hyaku)).first().isEqualTo("백명점");
    }

    @Test
    void 가성비면_예산보다_싼_곳을_올린다() {
        Restaurant pricey = base(1, "비싼집", "洋食").ratingVal(3.62).budgetDinnerMax(5000).build();
        Restaurant cheap = base(2, "싼집", "定食").budgetDinnerMax(1000).build();
        assertThat(dinner(new FoodTaste(FoodStyle.VALUE, null, false, false), pricey, cheap)).first().isEqualTo("싼집");
    }

    @Test
    void 술을_안_마시면_이자카야를_빼고_흡연석_피하기면_전_좌석_흡연_가게를_뺀다() {
        Restaurant izakaya = base(1, "이자카야", "居酒屋,焼き鳥").build();
        Restaurant smoky = base(2, "흡연 가게", "洋食").smokingAllSeats(true).build();
        Restaurant ok = base(3, "괜찮은 집", "定食").build();
        assertThat(dinner(new FoodTaste(FoodStyle.ANY, false, true, false), izakaya, smoky, ok)).containsExactly("괜찮은 집");
        assertThat(dinner(FoodTaste.NONE, izakaya, smoky, ok)).hasSize(3);
    }

    @Test
    void 한국어_메뉴_우선이면_한국어_메뉴_가게가_앞에() {
        Restaurant plain = base(1, "보통집", "洋食").ratingVal(3.65).build();
        Restaurant korean = base(2, "한국어 메뉴", "定食").koreanMenu(true).build();
        assertThat(dinner(new FoodTaste(FoodStyle.ANY, null, false, true), plain, korean)).first().isEqualTo("한국어 메뉴");
    }
}

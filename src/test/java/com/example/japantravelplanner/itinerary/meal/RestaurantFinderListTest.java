package com.example.japantravelplanner.itinerary.meal;

import com.example.japantravelplanner.restaurant.entity.Restaurant;
import com.example.japantravelplanner.restaurant.repository.RestaurantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 사용자가 고르는 식당 후보 목록은 더 넓게 (12-02: 500m 에서 3곳만 보이고 멈췄다) */
class RestaurantFinderListTest {

    private static final GeometryFactory GF = new GeometryFactory(new PrecisionModel(), 4326);
    private static final FoodFilter NO_FILTER = new FoodFilter(Set.of(), Set.of(), false);

    private final RestaurantRepository repository = mock(RestaurantRepository.class);
    private final RestaurantFinder finder = new RestaurantFinder(repository, new MealProperties());

    private static Restaurant place(long id, String genre, double lngOffset) {
        return Restaurant.builder().id(id).name("店" + id).genre(genre).ratingVal(3.5).reviewCnt(100)
                .budgetLunchMax(1500).budgetDinnerMax(3000)
                .location(GF.createPoint(new Coordinate(139.70 + lngOffset, 35.69))).build();
    }

    private List<Restaurant> near;
    private List<Restaurant> wide;

    @BeforeEach
    void setUp() {
        // 500m 안 3곳, 1km 안 9곳
        near = List.of(place(1, "洋食", 0.001), place(2, "洋食", 0.002), place(3, "洋食", 0.003));
        wide = new ArrayList<>(near);
        for (long i = 4; i <= 9; i++) wide.add(place(i, "洋食", 0.006 + i * 0.0001));
        when(repository.findWithinRadius(anyDouble(), anyDouble(), eq(500.0))).thenReturn(near);
        when(repository.findWithinRadius(anyDouble(), anyDouble(), eq(1000.0))).thenReturn(wide);
        when(repository.findWithinRadius(anyDouble(), anyDouble(), eq(1500.0))).thenReturn(wide);
    }

    @Test
    void 일정_생성_기준은_500m_3곳에서_멈춘다() {
        assertThat(finder.find(35.69, 139.70, Meal.LUNCH, 2000, NO_FILTER, Set.of(), 10)).hasSize(3);
    }

    @Test
    void 고르는_목록은_8곳이_모일_때까지_넓히고_가까운_곳이_앞에_온다() {
        assertThat(finder.listMinCandidates()).isEqualTo(8);

        List<RestaurantCandidate> found = finder.find(35.69, 139.70, Meal.LUNCH, 2000, NO_FILTER, Set.of(), 10,
                null, finder.listMinCandidates());

        assertThat(found).hasSize(9);
        assertThat(found.subList(0, 3)).extracting(c -> c.restaurant().getId()).containsExactly(1L, 2L, 3L);
    }

    @Test
    void 카페_목록도_minCount_만큼_넓히고_기본은_첫_반경에서_멈춘다() {
        List<Restaurant> nearCafe = List.of(place(11, "カフェ", 0.001));
        List<Restaurant> wideCafe = List.of(place(11, "カフェ", 0.001), place(12, "カフェ", 0.004), place(13, "カフェ", 0.005));
        when(repository.findWithinRadius(anyDouble(), anyDouble(), eq(300.0))).thenReturn(nearCafe);
        when(repository.findWithinRadius(anyDouble(), anyDouble(), eq(600.0))).thenReturn(wideCafe);
        when(repository.findWithinRadius(anyDouble(), anyDouble(), eq(1000.0))).thenReturn(wideCafe);
        List<Integer> radii = List.of(300, 600, 1000);

        assertThat(finder.findCafe(35.69, 139.70, NO_FILTER, Set.of(), null, radii, 2500, 0.5, 10)).hasSize(1);
        assertThat(finder.findCafe(35.69, 139.70, NO_FILTER, Set.of(), null, radii, 2500, 0.5, 10, 8))
                .extracting(c -> c.restaurant().getId()).containsExactly(11L, 12L, 13L);   // 마지막 반경에서 있는 만큼
    }
}

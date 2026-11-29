package com.example.japantravelplanner.itinerary.service;

import com.example.japantravelplanner.exchange.ExchangeRate;
import com.example.japantravelplanner.exchange.ExchangeRateService;
import com.example.japantravelplanner.itinerary.dictionary.PlaceTypeLabels;
import com.example.japantravelplanner.itinerary.entity.Itinerary;
import com.example.japantravelplanner.itinerary.entity.ItineraryDay;
import com.example.japantravelplanner.itinerary.entity.ItinerarySource;
import com.example.japantravelplanner.itinerary.reason.ReasonContextLoader;
import com.example.japantravelplanner.itinerary.repository.ItineraryRepository;
import com.example.japantravelplanner.itinerary.repository.ItineraryStopRepository;
import com.example.japantravelplanner.itinerary.zone.TripZone;
import com.example.japantravelplanner.itinerary.zone.ZoneAssigner;
import com.example.japantravelplanner.restaurant.repository.RestaurantRepository;
import com.example.japantravelplanner.trip.entity.PlanMode;
import com.example.japantravelplanner.trip.entity.Trip;
import com.example.japantravelplanner.trip.entity.TripStatus;
import com.example.japantravelplanner.trip.repository.TripPreferenceRepository;
import com.example.japantravelplanner.trip.repository.TripRepository;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.time.LocalTime;
import java.util.Optional;

import static com.example.japantravelplanner.itinerary.service.ItineraryTestData.GF;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.*;

/** 직접 짜기 시작 (11-29): 빈 날들로 새 버전, 여행은 직접 짜기·확인 대기 */
class ManualPlanServiceTest {

    @Test
    void 직접_짜기를_시작하면_날마다_시간대와_숙소_근처_지역만_있는_빈_일정을_새_버전으로_만든다() {
        Trip trip = ItineraryTestData.trip();   // 10-20 ~ 10-21 도쿄, 숙소 신주쿠
        TripRepository trips = mock(TripRepository.class);
        when(trips.findByIdAndUserId(5L, 1L)).thenReturn(Optional.of(trip));
        ItineraryRepository itineraries = mock(ItineraryRepository.class);
        when(itineraries.findFirstByTripIdOrderByVersionNoDesc(5L)).thenReturn(Optional.empty());
        when(itineraries.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        AccommodationLocator locator = mock(AccommodationLocator.class);
        when(locator.locate(trip)).thenReturn(GF.createPoint(new Coordinate(139.7020, 35.6951)));
        ExchangeRateService rates = mock(ExchangeRateService.class);
        when(rates.current()).thenReturn(new ExchangeRate(9.0, java.time.LocalDate.of(2026, 11, 29), "test"));
        ZoneAssigner zones = mock(ZoneAssigner.class);
        when(zones.assign(anyDouble(), anyDouble())).thenAnswer(inv -> TripZone.nearest(inv.getArgument(0), inv.getArgument(1)));
        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        PlaceTypeLabels labels = mock(PlaceTypeLabels.class);

        ManualPlanService service = new ManualPlanService(trips, mock(TripPreferenceRepository.class), itineraries,
                mock(ItineraryStopRepository.class), mock(RestaurantRepository.class), locator, rates, zones, labels,
                new GenerationLock(), mock(ReasonContextLoader.class), tx);

        service.start(1L, 5L);

        ArgumentCaptor<Itinerary> saved = ArgumentCaptor.forClass(Itinerary.class);
        verify(itineraries).saveAndFlush(saved.capture());
        Itinerary itinerary = saved.getValue();
        assertThat(itinerary.getSource()).isEqualTo(ItinerarySource.MANUAL);
        assertThat(itinerary.getVersionNo()).isEqualTo(1);
        assertThat(itinerary.getDays()).hasSize(2).allSatisfy(d -> assertThat(d.getStops()).isEmpty());
        assertThat(itinerary.getDays()).extracting(ItineraryDay::getZone).containsOnly(TripZone.SHINJUKU);
        assertThat(itinerary.getDays().get(1).getWindowStart()).isEqualTo(LocalTime.of(9, 30));
        assertThat(trip.getPlanMode()).isEqualTo(PlanMode.MANUAL);
        assertThat(trip.getStatus()).isEqualTo(TripStatus.AWAITING_CONFIRMATION);
    }
}

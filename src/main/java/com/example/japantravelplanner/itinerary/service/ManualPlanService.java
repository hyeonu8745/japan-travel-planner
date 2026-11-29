package com.example.japantravelplanner.itinerary.service;

import com.example.japantravelplanner.exchange.ExchangeRate;
import com.example.japantravelplanner.exchange.ExchangeRateService;
import com.example.japantravelplanner.global.exception.BadRequestException;
import com.example.japantravelplanner.itinerary.dictionary.PlaceTypeLabels;
import com.example.japantravelplanner.itinerary.dto.ItineraryResponseDto;
import com.example.japantravelplanner.itinerary.entity.Itinerary;
import com.example.japantravelplanner.itinerary.entity.ItineraryDay;
import com.example.japantravelplanner.itinerary.entity.ItinerarySource;
import com.example.japantravelplanner.itinerary.planner.DayWindow;
import com.example.japantravelplanner.itinerary.planner.ManualDays;
import com.example.japantravelplanner.itinerary.reason.ReasonContextLoader;
import com.example.japantravelplanner.itinerary.repository.ItineraryRepository;
import com.example.japantravelplanner.itinerary.repository.ItineraryStopRepository;
import com.example.japantravelplanner.itinerary.travel.TravelPoint;
import com.example.japantravelplanner.itinerary.zone.ZoneAssigner;
import com.example.japantravelplanner.restaurant.repository.RestaurantRepository;
import com.example.japantravelplanner.trip.entity.Interest;
import com.example.japantravelplanner.trip.entity.PlanMode;
import com.example.japantravelplanner.trip.entity.Trip;
import com.example.japantravelplanner.trip.entity.TripPreference;
import com.example.japantravelplanner.trip.entity.TripStatus;
import com.example.japantravelplanner.trip.repository.TripPreferenceRepository;
import com.example.japantravelplanner.trip.repository.TripRepository;
import com.example.japantravelplanner.trip.service.TripAccess;
import lombok.extern.slf4j.Slf4j;
import org.locationtech.jts.geom.Point;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 직접 짜기 (11-23 사용자 요청, 11-26 흐름 결정, 11-29 구현). 날마다 시간대만 있는 빈 일정을 만든다.
 * 장소 넣기·바꾸기·옮기기·빼기·순서·머무는 시간은 ItineraryStopEditService (자동 일정과 같은 API),
 * 직접 짜기에서는 하루가 비어도 되고, 고칠 때마다 그날 장소로 지역·당일치기를 다시 정한다.
 */
@Slf4j
@Service
public class ManualPlanService {

    private final TripRepository tripRepository;
    private final TripPreferenceRepository preferenceRepository;
    private final ItineraryRepository itineraryRepository;
    private final AccommodationLocator accommodationLocator;
    private final ExchangeRateService exchangeRates;
    private final ZoneAssigner zoneAssigner;
    private final ItineraryVersions versions;

    public ManualPlanService(TripRepository tripRepository, TripPreferenceRepository preferenceRepository,
                             ItineraryRepository itineraryRepository, ItineraryStopRepository stopRepository,
                             RestaurantRepository restaurantRepository, AccommodationLocator accommodationLocator,
                             ExchangeRateService exchangeRates, ZoneAssigner zoneAssigner, PlaceTypeLabels typeLabels,
                             GenerationLock lock, ReasonContextLoader reasonContextLoader,
                             PlatformTransactionManager transactionManager) {
        this.tripRepository = tripRepository;
        this.preferenceRepository = preferenceRepository;
        this.itineraryRepository = itineraryRepository;
        this.accommodationLocator = accommodationLocator;
        this.exchangeRates = exchangeRates;
        this.zoneAssigner = zoneAssigner;
        this.versions = new ItineraryVersions(itineraryRepository, stopRepository, restaurantRepository, typeLabels,
                reasonContextLoader, lock, transactionManager);
    }

    /**
     * 빈 일정으로 시작 (새 버전). 여행 방식을 직접 짜기로 바꾼다. 날마다 시간대(비행기·숙소 이동·하루 시작·밤 일정)와
     * 숙소 근처 지역만 있고 장소는 없다. 자동으로 만든 일정이 있어도 새 버전으로 비운다 (예전 버전은 남는다)
     */
    public ItineraryResponseDto start(Long userId, Long tripId) {
        return versions.locked(tripId, "이미 일정을 만들거나 고치고 있어요. 잠시만 기다려주세요.", () -> {
            ExchangeRate rate = exchangeRates.current();
            return versions.write(() -> {
                Trip trip = TripAccess.owned(tripRepository, userId, tripId);
                if (trip.getStartDate() == null || trip.getEndDate() == null) {
                    throw new BadRequestException("여행 날짜를 먼저 정해주세요.");
                }
                Point hotel = trip.hasManyStays() ? accommodationLocator.locateStays(trip).get(0) : accommodationLocator.locate(trip);
                TripPreference preference = preferenceRepository.findByTripId(tripId).orElse(null);
                int version = itineraryRepository.findFirstByTripIdOrderByVersionNoDesc(tripId)
                        .map(latest -> latest.getVersionNo() + 1).orElse(1);
                Itinerary itinerary = Itinerary.create(trip, version, rate.krwPerYen(), ItinerarySource.MANUAL, "직접 짜기 시작")
                        .withExchangeRate(rate.date(), rate.source());
                for (ItineraryDay day : emptyDays(trip, preference, TravelPoint.of(trip.getAccommodationName(), hotel))) {
                    itinerary.addDay(day);
                }
                versions.save(itinerary);
                trip.setPlanMode(PlanMode.MANUAL);
                trip.setStatus(TripStatus.AWAITING_CONFIRMATION);
                log.info("[Itinerary] 직접 짜기 시작 tripId={} version={} 일수={}", tripId, version, itinerary.getDays().size());
                return versions.toResponse(itinerary);
            });
        });
    }

    /** 날마다 빈 하루: 기본 시간대 + 숙소 근처 지역 + 숙소 이동 안내 */
    List<ItineraryDay> emptyDays(Trip trip, TripPreference preference, TravelPoint hotel) {
        List<Interest> interests = ItineraryPlanner.interestsOf(trip);
        boolean nightView = ItineraryPlanner.nightViewOf(trip, interests);
        List<ItineraryDay> days = new ArrayList<>();
        int number = 1;
        for (LocalDate d = trip.getStartDate(); !d.isAfter(trip.getEndDate()); d = d.plusDays(1)) {
            DayWindow window = ManualDays.window(trip, preference, d, interests, nightView);
            ManualDays.Frame frame = ManualDays.frame(trip, d, window, List.of(), hotel, zoneAssigner::assign);
            days.add(ItineraryDay.create(number++, d, frame.zone(), window.start(), window.end(), "", List.of(),
                    new ArrayList<>(frame.notes())));
        }
        return days;
    }
}

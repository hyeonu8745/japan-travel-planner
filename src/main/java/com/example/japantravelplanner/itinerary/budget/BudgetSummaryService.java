package com.example.japantravelplanner.itinerary.budget;

import com.example.japantravelplanner.itinerary.candidate.FullDayParks;
import com.example.japantravelplanner.itinerary.planner.DayTrips;
import com.example.japantravelplanner.global.exception.NotFoundException;
import com.example.japantravelplanner.itinerary.entity.Itinerary;
import com.example.japantravelplanner.itinerary.entity.ItineraryDay;
import com.example.japantravelplanner.itinerary.entity.ItineraryStop;
import com.example.japantravelplanner.itinerary.fare.FareProperties;
import com.example.japantravelplanner.itinerary.fare.TransportEstimate;
import com.example.japantravelplanner.itinerary.fare.TransportEstimator;
import com.example.japantravelplanner.itinerary.planner.StopType;
import com.example.japantravelplanner.itinerary.repository.ItineraryRepository;
import com.example.japantravelplanner.itinerary.travel.TravelProperties;
import com.example.japantravelplanner.restaurant.entity.Restaurant;
import com.example.japantravelplanner.trip.entity.Trip;
import com.example.japantravelplanner.trip.entity.TripPreference;
import com.example.japantravelplanner.trip.repository.TripPreferenceRepository;
import com.example.japantravelplanner.trip.repository.TripRepository;
import com.example.japantravelplanner.trip.service.TripAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * 일정의 식비 요약. 일정에 들어간 식당의 끼니별 1인 예산 범위(타베로그)를 더하고 인원을 곱해,
 * 그 일정 버전의 환율로 원화로 바꾼 뒤 식비 예산(전체 예산 × 식비 비율)과 비교한다. 저장하지 않고 볼 때마다 계산한다.
 */
@Service
@RequiredArgsConstructor
public class BudgetSummaryService {

    static final double DEFAULT_FOOD_RATIO = 0.4;

    private final TripRepository tripRepository;
    private final TripPreferenceRepository preferenceRepository;
    private final ItineraryRepository itineraryRepository;
    private final FareProperties fareProperties;
    private final TravelProperties travelProperties;

    /** 최신 일정의 식비·교통비 요약 (식비 비율은 취향 정리본, 없으면 기본 0.4) */
    @Transactional(readOnly = true)
    public BudgetSummaryDto summarize(Long userId, Long tripId) {
        Trip trip = TripAccess.owned(tripRepository, userId, tripId);
        Itinerary itinerary = itineraryRepository.findFirstByTripIdOrderByVersionNoDesc(tripId)
                .orElseThrow(() -> new NotFoundException("아직 만들어진 일정이 없습니다."));
        double foodRatio = preferenceRepository.findByTripId(tripId).map(TripPreference::getFoodBudgetRatio)
                .orElse(DEFAULT_FOOD_RATIO);
        return summarize(trip, itinerary, foodRatio, fareProperties, travelProperties);
    }

    /** 기본 운임·이동 설정으로 계산 (테스트용) */
    static BudgetSummaryDto summarize(Trip trip, Itinerary itinerary, double foodRatio) {
        return summarize(trip, itinerary, foodRatio, new FareProperties(), new TravelProperties());
    }

    /** 요약 계산: 끼니별 1인 예산 범위 × 인원 → 원화, 식비 예산과 비교, 교통비 추정, 합계 */
    static BudgetSummaryDto summarize(Trip trip, Itinerary itinerary, double foodRatio,
                                      FareProperties fares, TravelProperties travel) {
        int travelers = trip.getTravelers() == null || trip.getTravelers() < 1 ? 1 : trip.getTravelers();
        double rate = itinerary.getKrwPerYen();
        int tripBudget = trip.getBudget() == null ? 0 : trip.getBudget();
        int foodBudget = (int) Math.round(tripBudget * foodRatio);

        List<BudgetSummaryDto.DayDto> days = new ArrayList<>();
        int personMin = 0, personMax = 0, meals = 0, unknown = 0;
        Integer[] lunchAverage = average(itinerary, StopType.LUNCH);
        Integer[] dinnerAverage = average(itinerary, StopType.DINNER);
        for (ItineraryDay day : itinerary.getDays()) {
            List<BudgetSummaryDto.MealDto> dayMeals = new ArrayList<>();
            int dayMin = 0, dayMax = 0;
            for (ItineraryStop stop : day.getStops()) {
                if (stop.getType() == StopType.ATTRACTION || stop.getRestaurant() == null) continue;
                Restaurant r = stop.getRestaurant();
                // 쉬는 시간 카페는 점심 예산(낮 가격), 없으면 저녁 예산으로
                boolean lunch = stop.getType() == StopType.LUNCH
                        || (stop.getType() == StopType.CAFE && (r.lunchMin() != null || r.lunchMax() != null));
                Integer[] range = range(lunch ? r.lunchMin() : r.dinnerMin(),
                        lunch ? r.lunchMax() : r.dinnerMax());
                meals++;
                if (range == null) {
                    unknown++;
                } else {
                    dayMin += range[0];
                    dayMax += range[1];
                }
                dayMeals.add(new BudgetSummaryDto.MealDto(stop.getType(), r.getName(), r.getNameKo(),
                        lunch ? r.getBudgetLunch() : r.getBudgetDinner(),
                        range == null ? null : range[0], range == null ? null : range[1]));
            }
            // 일정에 식당이 없는 끼니: 당일치기 날 숙소 도시 저녁, 테마파크 안 점심 → 다른 날 평균 (11-22)
            List<BudgetSummaryDto.MealDto> estimated = new ArrayList<>();
            if (DayTrips.routeOf(trip, day.getZone(), day.getDate()).isPresent() && !has(day, StopType.DINNER) && dinnerAverage != null) {
                estimated.add(new BudgetSummaryDto.MealDto(StopType.DINNER, DayTrips.baseOn(trip, day.getDate()).label() + "에서 저녁 (예상)",
                        null, "다른 날 저녁 평균", dinnerAverage[0], dinnerAverage[1], true));
            }
            if (day.getWarnings().contains(FullDayParks.NOTE) && !has(day, StopType.LUNCH) && lunchAverage != null) {
                estimated.add(new BudgetSummaryDto.MealDto(StopType.LUNCH, "테마파크 안 점심 (예상)",
                        null, "다른 날 점심 평균", lunchAverage[0], lunchAverage[1], true));
            }
            for (BudgetSummaryDto.MealDto m : estimated) {
                meals++;
                dayMin += m.minYen();
                dayMax += m.maxYen();
            }
            dayMeals.addAll(estimated);
            personMin += dayMin;
            personMax += dayMax;
            days.add(new BudgetSummaryDto.DayDto(day.getDayNumber(), day.getDate(), dayMin * travelers, dayMax * travelers,
                    krw(dayMin * travelers, rate), krw(dayMax * travelers, rate), dayMeals));
        }

        BudgetSummaryDto.Amount perPerson = new BudgetSummaryDto.Amount(personMin, personMax,
                krw(personMin, rate), krw(personMax, rate), meals, unknown);
        BudgetSummaryDto.Amount food = new BudgetSummaryDto.Amount(personMin * travelers, personMax * travelers,
                krw(personMin * travelers, rate), krw(personMax * travelers, rate), meals, unknown);
        String verdict = meals == unknown ? "UNKNOWN"
                : food.maxKrw() <= foodBudget ? "WITHIN"
                : food.minKrw() > foodBudget ? "OVER" : "MAYBE_OVER";
        int share = tripBudget <= 0 ? 0 : (int) Math.round(food.maxKrw() * 100.0 / tripBudget);

        // 교통비: 숙소로 돌아갈 때 도보 기준(30분)보다 멀면 지하철 한 구간
        double walkLimit = travel.getWalkThresholdMinutes() * travel.getWalkMetersPerMinute() / travel.getWalkDetour();
        TransportEstimate transport = TransportEstimator.estimate(trip, itinerary, fares, rate, travelers,
                walkLimit, travel.getTransitDetour());
        int totalMin = food.minYen() + transport.total().minYen();
        int totalMax = food.maxYen() + transport.total().maxYen();
        BudgetSummaryDto.Total total = new BudgetSummaryDto.Total(totalMin, totalMax, krw(totalMin, rate), krw(totalMax, rate));

        return new BudgetSummaryDto(trip.getId(), itinerary.getVersionNo(), travelers, rate,
                itinerary.getExchangeRateDate(), sourceLabel(itinerary.getExchangeRateSource()), tripBudget, foodRatio,
                foodBudget, food, perPerson, verdict, share, BudgetSummaryDto.NOTE, days, transport, total);
    }

    /**
     * 타베로그 예산 범위 → [최소, 최대] (1인, 엔). "～￥999"처럼 한쪽만 있으면(최소가 0으로 저장된 경우 포함)
     * 그 값을 양쪽에 쓴다. 0엔부터로 잡으면 식비가 실제보다 너무 적게 나온다. 둘 다 없으면(점심 "-" 등) null
     */
    static Integer[] range(Integer min, Integer max) {
        if (min != null && min <= 0) min = null;
        if (max != null && max <= 0) max = null;
        if (min == null && max == null) return null;
        int low = min != null ? min : max;
        int high = max != null ? max : min;
        return new Integer[]{Math.min(low, high), Math.max(low, high)};
    }

    /** 그날 이 끼니 식당이 있는지 */
    private static boolean has(ItineraryDay day, StopType type) {
        return day.getStops().stream().anyMatch(s -> s.getType() == type && s.getRestaurant() != null);
    }

    /** 일정 전체에서 이 끼니(점심·저녁) 1인 예산의 평균 [최소, 최대] (10엔 단위 반올림). 가격 있는 끼니가 없으면 null */
    static Integer[] average(Itinerary itinerary, StopType type) {
        long min = 0, max = 0;
        int count = 0;
        for (ItineraryDay day : itinerary.getDays()) {
            for (ItineraryStop stop : day.getStops()) {
                if (stop.getType() != type || stop.getRestaurant() == null) continue;
                Restaurant r = stop.getRestaurant();
                Integer[] range = type == StopType.LUNCH ? range(r.lunchMin(), r.lunchMax()) : range(r.dinnerMin(), r.dinnerMax());
                if (range == null) continue;
                min += range[0];
                max += range[1];
                count++;
            }
        }
        if (count == 0) return null;
        return new Integer[]{(int) (Math.round(min / 10.0 / count) * 10), (int) (Math.round(max / 10.0 / count) * 10)};
    }

    /** 엔 → 원 (반올림) */
    static int krw(int yen, double krwPerYen) {
        return (int) Math.round(yen * krwPerYen);
    }

    /** 환율 출처 → 화면 표시 이름 */
    static String sourceLabel(String source) {
        if (source == null) return "고정 환율";
        return switch (source) {
            case "KOREAEXIM" -> "한국수출입은행";
            case "FRANKFURTER" -> "Frankfurter(유럽중앙은행 등)";
            default -> "고정 환율";
        };
    }
}

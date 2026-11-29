package com.example.japantravelplanner.itinerary.planner;

import com.example.japantravelplanner.itinerary.travel.TravelPoint;
import com.example.japantravelplanner.trip.entity.Trip;
import com.example.japantravelplanner.trip.entity.TripStay;
import com.example.japantravelplanner.trip.region.City;
import com.example.japantravelplanner.trip.region.MoveRoute;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * 그날 숙소 (숙소 여러 곳, 11-29). 일정 계산·수정·응답·교통비가 모두 이것으로 그날 숙소와 숙소 도시를 정한다.
 * 숙소 하나 여행이면 모두 여행의 숙소 그대로 (예전과 같음).
 *
 * - 그날 숙소 = 그날 밤 묵는 숙소. 옮기는 날(앞 숙소 체크아웃 = 다음 숙소 체크인)은 새 숙소 (관광을 새 도시에서 한다)
 * - 마지막 날(마지막 숙소 체크아웃)은 마지막 숙소
 * - 옮기는 날: 10:00 체크아웃 → 숙소 → 역 20분 → 이동 → 역 → 새 숙소 20분 → 짐 맡기기 15분 → 관광 (11-29 사용자 결정)
 */
public final class StayDays {

    public static final int CHECK_OUT = 10 * 60;
    static final int HOTEL_STATION = 20;
    static final int LUGGAGE = 15;
    /** 같은 도시 안에서 숙소만 옮길 때 숙소 → 숙소 */
    static final int SAME_CITY_MOVE = 40;

    private StayDays() {
    }

    /** 그날 숙소 (숙소 하나 여행이면 empty) */
    public static Optional<TripStay> stayOn(Trip trip, LocalDate date) {
        if (trip == null || !trip.hasManyStays() || date == null) return Optional.empty();
        List<TripStay> stays = trip.getStays();
        for (TripStay s : stays) if (s.coversNight(date)) return Optional.of(s);
        TripStay last = stays.get(stays.size() - 1);
        if (!date.isBefore(last.getCheckOut())) return Optional.of(last);
        return Optional.of(stays.get(0));
    }

    /** 그날 숙소 도시 */
    public static City cityOn(Trip trip, LocalDate date) {
        return stayOn(trip, date).map(TripStay::getCity).orElse(trip.getBaseCity());
    }

    /** 그날 숙소 위치 (좌표가 아직 없으면 fallback = 여행의 숙소) */
    public static TravelPoint hotelOn(Trip trip, LocalDate date, TravelPoint fallback) {
        return stayOn(trip, date).filter(s -> s.getLocation() != null)
                .map(s -> TravelPoint.of(s.getName(), s.getLocation())).orElse(fallback);
    }

    /** 그날 숙소의 당일치기 도시 */
    public static List<City> dayTripCitiesOn(Trip trip, LocalDate date) {
        return stayOn(trip, date).map(TripStay::getDayTripCities).orElse(trip.getDayTripCities());
    }

    /** 숙소를 옮기는 날이면 앞 숙소 (첫 숙소 체크인 날은 아님) */
    public static Optional<TripStay> movingFrom(Trip trip, LocalDate date) {
        if (trip == null || !trip.hasManyStays() || date == null) return Optional.empty();
        List<TripStay> stays = trip.getStays();
        for (int i = 1; i < stays.size(); i++) {
            if (stays.get(i).getCheckIn().equals(date)) return Optional.of(stays.get(i - 1));
        }
        return Optional.empty();
    }

    /** 옮기는 날 새 숙소에서 관광을 시작할 수 있는 시각 (하루 분) */
    public static int moveArrival(TripStay from, TripStay to) {
        if (from.getCity() == to.getCity()) return CHECK_OUT + SAME_CITY_MOVE + LUGGAGE;
        int ride = MoveRoute.between(from.getCity(), to.getCity()).map(MoveRoute.Leg::minutes).orElse(120);
        return CHECK_OUT + HOTEL_STATION + ride + HOTEL_STATION + LUGGAGE;
    }

    /** 옮기는 날 안내 한 줄 */
    public static String moveNote(TripStay from, TripStay to) {
        if (from.getCity() == to.getCity()) {
            return "숙소 이동: " + from.getName() + "에서 10시에 체크아웃하고 " + to.getName()
                    + "에 짐을 맡긴 뒤 관광을 시작해요. 체크인은 보통 15시부터예요.";
        }
        return MoveRoute.between(from.getCity(), to.getCity()).map(l -> "숙소 이동: " + from.getName() + " 10시 체크아웃 → "
                        + l.from().name() + " → " + l.label() + " 약 " + l.minutes() + "분 → " + l.to().name() + " → "
                        + to.getName() + "에 짐 맡기기 (편도 " + String.format("%,d", l.fareYen()) + "엔, 1인"
                        + (l.verified() ? "" : ", 운임 확인 중") + "). 체크인은 보통 15시부터예요."
                        + (l.label().contains("예약") ? " 고속버스는 미리 예약해 두세요." : ""))
                .orElse("숙소 이동: " + from.getCity().label() + " → " + to.getCity().label());
    }

    /** 옮기는 날 일정표 앞에 붙는 단계: 체크아웃 → 이동 → 새 숙소에 짐 맡기기 (공항 단계와 같은 모양) */
    public static List<AirportPlan.Step> moveSteps(Trip trip, LocalDate date) {
        Optional<TripStay> from = movingFrom(trip, date);
        Optional<TripStay> to = stayOn(trip, date);
        if (from.isEmpty() || to.isEmpty()) return List.of();
        TripStay a = from.get(), b = to.get();
        List<AirportPlan.Step> steps = new java.util.ArrayList<>();
        steps.add(new AirportPlan.Step(AirportPlan.time(CHECK_OUT), "STAY_CHECKOUT", a.getName() + " 체크아웃", "BEFORE"));
        if (a.getCity() != b.getCity()) {
            MoveRoute.between(a.getCity(), b.getCity()).ifPresent(l -> steps.add(new AirportPlan.Step(
                    AirportPlan.time(CHECK_OUT + HOTEL_STATION), "STAY_MOVE",
                    l.from().name() + " → " + l.to().name() + " (" + l.label() + " 약 " + l.minutes() + "분, 편도 "
                            + String.format("%,d", l.fareYen()) + "엔)", "BEFORE")));
        }
        steps.add(new AirportPlan.Step(AirportPlan.time(moveArrival(a, b) - LUGGAGE), "STAY_DROP",
                b.getName() + "에 짐 맡기기 (체크인은 보통 15시)", "BEFORE"));
        return steps;
    }
}

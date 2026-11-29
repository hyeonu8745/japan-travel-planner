package com.example.japantravelplanner.trip.service;

import com.example.japantravelplanner.global.exception.BadRequestException;
import com.example.japantravelplanner.trip.dto.StayDto;
import com.example.japantravelplanner.trip.dto.TripRequestDto;
import com.example.japantravelplanner.trip.entity.Airport;
import com.example.japantravelplanner.trip.entity.TripStay;
import com.example.japantravelplanner.trip.region.City;
import com.example.japantravelplanner.trip.region.DayTripRoute;
import com.example.japantravelplanner.trip.region.MoveRoute;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 숙소 여러 곳 검사 (11-26 사용자 결정, 11-29 구현). 여행을 만들 때와 고칠 때 같은 규칙.
 *
 * - 2~3곳. 날짜가 여행을 빈틈없이 덮는다: 첫 체크인 = 시작일, 마지막 체크아웃 = 종료일, 앞 체크아웃 = 다음 체크인, 한 곳에 1박 이상
 * - 숙소 도시: 고른 도시, 없으면 이름·주소로 짐작 (못 하면 400). 고른 도시와 주소 도시가 다르면 400
 * - 이어지는 두 숙소가 다른 도시면 옮기는 길이 있어야 (MoveRoute: 당일치기 경로 + 옮기는 날 전용 11개)
 * - 권역이 바뀌는 이동은 한 번만, 그런 여행은 4일 이상 (3일 이하는 이동만 하다 끝난다)
 * - 공항: 도착은 첫 숙소 권역, 출발은 마지막 숙소 권역
 * - 당일치기 도시는 숙소마다 그 숙소 도시에서 갈 수 있는 곳만 (DayTripRoute)
 */
public final class TripStays {

    public static final int MAX_STAYS = 3;
    static final int MIN_DAYS_CROSS_REGION = 4;

    private TripStays() {
    }

    /**
     * 장소 정하기: 숙소가 2곳 이상이면 숙소 목록으로 (첫 숙소 = 여행의 숙소·기준 도시·당일치기), 아니면 예전처럼 TripPlaces.
     * 고칠 때 요청에 stays 가 없으면(null) 지금 숙소 목록을 그대로 쓴다 (날짜가 바뀌었으면 다시 검사).
     * 숙소가 2곳 이상이면 요청의 accommodationName·Address 를 첫 숙소로 맞춘다
     */
    public static Prepared prepare(TripRequestDto request, com.example.japantravelplanner.trip.entity.Trip current) {
        if (request.getStays() == null && current != null && current.hasManyStays()) {
            request.setStays(current.getStays().stream().map(s -> new StayDto(s.getName(), s.getAddress(),
                    s.getCity().name(), s.getCheckIn(), s.getCheckOut(),
                    s.getDayTripCities().stream().map(Enum::name).toList())).toList());
        }
        List<TripStay> stays = resolve(request);
        if (stays.isEmpty()) {
            TripPlaces places = current == null ? TripPlaces.resolve(request, null)
                    : TripPlaces.resolve(request, current.getBaseCity(), current.getDayTripCities());
            return new Prepared(places, List.of());
        }
        TripStay first = stays.get(0);
        request.setAccommodationName(first.getName());
        request.setAccommodationAddress(first.getAddress() == null ? first.getName() : first.getAddress());
        if (current != null) keepLocations(stays, current.getStays());
        return new Prepared(new TripPlaces(first.getCity(), first.getDayTripCities()), stays);
    }

    /** 같은 숙소(이름·주소·도시)면 찾아 둔 좌표를 그대로 쓴다 */
    private static void keepLocations(List<TripStay> stays, List<TripStay> old) {
        if (old == null) return;
        for (TripStay s : stays) {
            old.stream().filter(o -> java.util.Objects.equals(o.getName(), s.getName())
                            && java.util.Objects.equals(o.getAddress(), s.getAddress()) && o.getCity() == s.getCity())
                    .findFirst().ifPresent(o -> s.setLocation(o.getLocation()));
        }
    }

    /** 정한 장소와 숙소 목록 (숙소 하나면 빈 목록) */
    public record Prepared(TripPlaces places, List<TripStay> stays) {
    }

    /** 요청의 숙소 목록 → 검사한 숙소 (2곳 미만이면 빈 목록 = 숙소 하나 여행) */
    public static List<TripStay> resolve(TripRequestDto request) {
        List<StayDto> stays = request.getStays();
        if (stays == null || stays.size() < 2) return List.of();
        if (stays.size() > MAX_STAYS) throw new BadRequestException("숙소는 " + MAX_STAYS + "곳까지 넣을 수 있어요.");

        List<TripStay> result = new ArrayList<>();
        for (int i = 0; i < stays.size(); i++) {
            StayDto s = stays.get(i);
            if (!s.checkOut().isAfter(s.checkIn())) {
                throw new BadRequestException((i + 1) + "번째 숙소의 체크아웃은 체크인 다음 날 이후여야 해요.");
            }
            if (i == 0 && !s.checkIn().equals(request.getStartDate())) {
                throw new BadRequestException("첫 숙소 체크인은 여행 시작일(" + request.getStartDate() + ")이어야 해요.");
            }
            if (i > 0 && !s.checkIn().equals(stays.get(i - 1).checkOut())) {
                throw new BadRequestException((i + 1) + "번째 숙소 체크인은 앞 숙소 체크아웃 날(" + stays.get(i - 1).checkOut() + ")이어야 해요.");
            }
            if (i == stays.size() - 1 && !s.checkOut().equals(request.getEndDate())) {
                throw new BadRequestException("마지막 숙소 체크아웃은 여행 종료일(" + request.getEndDate() + ")이어야 해요.");
            }
            City city = cityOf(s, i);
            result.add(TripStay.builder().name(s.name().strip()).address(blank(s.address())).city(city)
                    .checkIn(s.checkIn()).checkOut(s.checkOut()).dayTripCities(dayTrips(s.dayTripCities(), city)).build());
        }

        int crossings = 0;
        for (int i = 1; i < result.size(); i++) {
            City from = result.get(i - 1).getCity();
            City to = result.get(i).getCity();
            if (from == to) continue;
            if (MoveRoute.between(from, to).isEmpty()) {
                throw new BadRequestException(from.label() + "에서 " + to.label() + "(으)로 숙소를 옮기는 길은 아직 지원하지 않아요.");
            }
            if (from.region() != to.region()) crossings++;
        }
        if (crossings > 1) throw new BadRequestException("다른 권역으로 숙소를 옮기는 건 한 번만 할 수 있어요.");
        long days = java.time.temporal.ChronoUnit.DAYS.between(request.getStartDate(), request.getEndDate()) + 1;
        if (crossings == 1 && days < MIN_DAYS_CROSS_REGION) {
            throw new BadRequestException("다른 권역으로 숙소를 옮기려면 여행이 " + MIN_DAYS_CROSS_REGION + "일 이상이어야 해요.");
        }
        checkAirport(request.getArrivalAirport(), result.get(0).getCity(), "도착");
        checkAirport(request.getDepartureAirport(), result.get(result.size() - 1).getCity(), "출발");
        return result;
    }

    private static City cityOf(StayDto s, int index) {
        City chosen = City.of(s.city()).orElse(null);
        java.util.Optional<City> guessed = City.guess(s.name(), s.address());
        if (chosen != null && guessed.isPresent() && guessed.get() != chosen) {
            throw new BadRequestException((index + 1) + "번째 숙소 주소는 " + guessed.get().label() + "인데 숙소 도시를 "
                    + chosen.label() + "(으)로 골랐어요. 숙소 도시나 주소를 확인해주세요.");
        }
        if (chosen != null) return chosen;
        return guessed.orElseThrow(() -> new BadRequestException((index + 1) + "번째 숙소의 도시를 골라주세요."));
    }

    private static List<City> dayTrips(List<String> codes, City base) {
        List<City> result = new ArrayList<>();
        if (codes == null) return result;
        for (String code : codes) {
            City target = City.of(code).orElse(null);
            if (target == null || target == base || result.contains(target)) continue;
            if (DayTripRoute.between(base, target).isEmpty()) {
                List<City> reachable = DayTripRoute.targets(base);
                throw new BadRequestException(reachable.isEmpty()
                        ? base.label() + " 숙소에서는 당일치기로 다녀올 도시가 없어요."
                        : base.label() + " 숙소에서 당일치기로 갈 수 있는 도시는 "
                          + reachable.stream().map(City::label).collect(Collectors.joining(", ")) + "예요.");
            }
            result.add(target);
        }
        return result;
    }

    private static void checkAirport(String code, City stayCity, String kind) {
        Airport.of(code).filter(a -> a.region() != stayCity.region()).ifPresent(a -> {
            String allowed = Airport.inRegion(stayCity.region()).stream()
                    .map(x -> x.label() + "(" + x.name() + ")").collect(Collectors.joining(", "));
            throw new BadRequestException(kind + " 공항은 " + (kind.equals("도착") ? "첫" : "마지막") + " 숙소(" + stayCity.label()
                    + ") 권역의 공항이어야 해요: " + allowed);
        });
    }

    private static String blank(String v) {
        return v == null || v.isBlank() ? null : v.strip();
    }
}

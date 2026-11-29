package com.example.japantravelplanner.weather;

import com.example.japantravelplanner.trip.entity.Trip;
import com.example.japantravelplanner.trip.repository.TripRepository;
import com.example.japantravelplanner.trip.service.TripAccess;
import lombok.extern.slf4j.Slf4j;
import org.locationtech.jts.geom.Point;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 여행 날짜별 날씨. 저장하지 않고 메모리에 잠깐 캐시한다.
 * - 오늘(일본 날짜) − 92일 ~ 오늘 + 15일: 예보 API (지나간 날도 같은 API가 실제 값을 준다)
 * - 그 밖(보통 한 달 뒤 여행): 작년 같은 날의 실제 날씨 (archive API) — "이맘때는 이랬어요" 참고용
 * 위치는 숙소 좌표, 아직 없으면(일정을 만들기 전) 도쿄역. Open-Meteo 호출은 트랜잭션 밖.
 */
@Slf4j
@Service
public class WeatherService {

    static final ZoneId JST = ZoneId.of("Asia/Tokyo");

    private final TripRepository tripRepository;
    private final WeatherClient client;
    private final WeatherProperties props;
    private final Clock clock;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    /** @param clock 서버 시계 (ClockConfig). "오늘"은 일본 날짜로 본다 */
    public WeatherService(TripRepository tripRepository, WeatherClient client, WeatherProperties props, Clock clock) {
        this.tripRepository = tripRepository;
        this.client = client;
        this.props = props;
        this.clock = clock.withZone(JST);
    }

    private org.springframework.transaction.support.TransactionTemplate readTransaction;
    private com.example.japantravelplanner.itinerary.repository.ItineraryRepository itineraryRepository;

    /** 날마다 그곳 날씨 (숙소 여러 곳·당일치기, 11-29). 없으면 숙소 하나 좌표로 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setPlaces(org.springframework.transaction.PlatformTransactionManager transactionManager,
                   com.example.japantravelplanner.itinerary.repository.ItineraryRepository itineraryRepository) {
        this.readTransaction = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        this.readTransaction.setReadOnly(true);
        this.itineraryRepository = itineraryRepository;
    }

    /** 그날 날씨를 볼 곳 */
    record Place(String label, double lat, double lng) {
        String key() {
            return WeatherClient.round(lat) + "," + WeatherClient.round(lng);
        }
    }

    /**
     * 여행 날짜별 날씨. 날마다 그날 있을 곳의 날씨 (11-29):
     * 그날 숙소(숙소 여러 곳이면 그날 밤 숙소), 일정에서 당일치기 날이면 그 도시 중심. 숙소 좌표가 없으면 그 도시 중심.
     * 같은 곳이 이어지는 날끼리 한 번에 받는다 (Open-Meteo 호출은 트랜잭션 밖)
     */
    public WeatherResponseDto get(Long userId, Long tripId) {
        java.util.function.Supplier<Map<LocalDate, Place>> load = () -> places(TripAccess.owned(tripRepository, userId, tripId));
        Map<LocalDate, Place> places = readTransaction == null ? load.get() : readTransaction.execute(status -> load.get());
        List<LocalDate> dates = new ArrayList<>(places.keySet());
        dates.sort(null);
        if (dates.isEmpty()) return build(tripId, null, null, 0, 0);

        List<WeatherResponseDto.DayDto> days = new ArrayList<>();
        java.util.Set<String> sources = new java.util.HashSet<>();
        int from = 0;
        while (from < dates.size()) {
            Place place = places.get(dates.get(from));
            int to = from;
            while (to + 1 < dates.size() && places.get(dates.get(to + 1)).key().equals(place.key())) to++;
            WeatherResponseDto part = build(tripId, dates.get(from), dates.get(to), place.lat(), place.lng());
            sources.add(part.source());
            for (WeatherResponseDto.DayDto d : part.days()) days.add(d.withPlace(days.size() + 1, place.label()));
            from = to + 1;
        }
        sources.remove("NONE");
        String source = sources.isEmpty() ? "NONE" : sources.size() == 1 ? sources.iterator().next() : "MIXED";
        return new WeatherResponseDto(tripId, source, message(source), days, WeatherResponseDto.ATTRIBUTION);
    }

    /** 날짜 → 그날 날씨를 볼 곳 (트랜잭션 안: 숙소 목록·일정 지역을 읽는다) */
    Map<LocalDate, Place> places(Trip trip) {
        Map<LocalDate, Place> result = new java.util.LinkedHashMap<>();
        if (trip.getStartDate() == null || trip.getEndDate() == null) return result;
        Map<LocalDate, com.example.japantravelplanner.trip.region.City> dayTrips = new HashMap<>();
        if (itineraryRepository != null) {
            itineraryRepository.findFirstByTripIdOrderByVersionNoDesc(trip.getId()).ifPresent(it -> it.getDays().forEach(day -> {
                if (day.getZone() != null && day.getDate() != null
                        && com.example.japantravelplanner.itinerary.planner.DayTrips.routeOf(trip, day.getZone(), day.getDate()).isPresent()) {
                    dayTrips.put(day.getDate(), day.getZone().getCity());
                }
            }));
        }
        for (LocalDate d = trip.getStartDate(); !d.isAfter(trip.getEndDate()); d = d.plusDays(1)) {
            var dayTrip = dayTrips.get(d);
            if (dayTrip != null) {
                result.put(d, new Place(dayTrip.label(), dayTrip.centerLat(), dayTrip.centerLng()));
                continue;
            }
            var city = com.example.japantravelplanner.itinerary.planner.StayDays.cityOn(trip, d);
            Point hotel = com.example.japantravelplanner.itinerary.planner.StayDays.stayOn(trip, d)
                    .map(com.example.japantravelplanner.trip.entity.TripStay::getLocation)
                    .orElse(trip.hasManyStays() ? null : trip.getAccommodationLocation());
            result.put(d, hotel == null ? new Place(city.label(), city.centerLat(), city.centerLng())
                    : new Place(city.label(), hotel.getY(), hotel.getX()));
        }
        return result;
    }

    /** 날짜 구간을 예보 구간과 작년 날씨 구간으로 나눠 받아 날마다 합친다 */
    WeatherResponseDto build(Long tripId, LocalDate start, LocalDate end, double lat, double lng) {
        if (!props.isEnabled() || start == null || end == null) {
            return new WeatherResponseDto(tripId, "NONE", "날씨 정보를 불러오지 못했어요.", List.of(), WeatherResponseDto.ATTRIBUTION);
        }
        LocalDate today = LocalDate.now(clock.withZone(JST));
        LocalDate forecastFrom = today.minusDays(props.getPastDays());
        LocalDate forecastTo = today.plusDays(props.getForecastDays());

        List<LocalDate> dates = new ArrayList<>();
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) dates.add(d);
        List<LocalDate> forecastDates = dates.stream().filter(d -> !d.isBefore(forecastFrom) && !d.isAfter(forecastTo)).toList();
        List<LocalDate> archiveDates = dates.stream().filter(d -> !forecastDates.contains(d)).toList();

        Map<LocalDate, DailyWeather> forecast = forecastDates.isEmpty() ? Map.of()
                : fetch("F", lat, lng, forecastDates.get(0), forecastDates.get(forecastDates.size() - 1), true);
        // 작년 같은 날 (2월 29일은 28일로)
        Map<LocalDate, DailyWeather> lastYear = archiveDates.isEmpty() ? Map.of()
                : fetch("A", lat, lng, archiveDates.get(0).minusYears(1),
                archiveDates.get(archiveDates.size() - 1).minusYears(1), false);

        List<WeatherResponseDto.DayDto> days = new ArrayList<>();
        int forecastCount = 0, archiveCount = 0;
        for (int i = 0; i < dates.size(); i++) {
            LocalDate date = dates.get(i);
            boolean isForecast = forecastDates.contains(date);
            DailyWeather w = isForecast ? forecast.get(date) : lastYear.get(date.minusYears(1));
            if (w == null) {
                days.add(new WeatherResponseDto.DayDto(i + 1, date, "NONE", null, null, WeatherCondition.UNKNOWN.name(),
                        WeatherCondition.UNKNOWN.label(), null, null, null, null, false, false));
                continue;
            }
            if (isForecast) forecastCount++; else archiveCount++;
            days.add(toDay(i + 1, date, w, isForecast));
        }
        String source = forecastCount + archiveCount == 0 ? "NONE"
                : archiveCount == 0 ? "FORECAST" : forecastCount == 0 ? "LAST_YEAR" : "MIXED";
        return new WeatherResponseDto(tripId, source, message(source), days, WeatherResponseDto.ATTRIBUTION);
    }

    /** 하루 날씨 → 응답 (예보면 강수 확률, 작년이면 실제 강수량으로 비 여부) */
    WeatherResponseDto.DayDto toDay(int dayNumber, LocalDate date, DailyWeather w, boolean forecast) {
        WeatherCondition condition = WeatherCondition.of(w.weatherCode());
        boolean rainy = forecast
                ? (w.rainProbability() != null && w.rainProbability() >= props.getRainProbabilityPercent())
                  || (condition.wet() && condition != WeatherCondition.SNOW)
                : (w.rainMm() != null && w.rainMm() >= props.getRainMillimeters())
                  || condition == WeatherCondition.RAIN || condition == WeatherCondition.THUNDER;
        return new WeatherResponseDto.DayDto(dayNumber, date, forecast ? "FORECAST" : "LAST_YEAR", w.date(),
                w.weatherCode(), condition.name(), condition.label(), w.tempMax(), w.tempMin(),
                forecast ? w.rainProbability() : null, w.rainMm(), rainy, forecast && rainy);
    }

    /** 날씨 출처에 맞는 화면 안내 한 줄 */
    static String message(String source) {
        return switch (source) {
            case "FORECAST" -> "일기예보예요. 날씨는 바뀔 수 있으니 출발 전에 다시 확인해 주세요.";
            case "LAST_YEAR" -> "아직 예보가 없어 작년 같은 날 날씨를 보여드려요. 출발 16일 전부터 실제 예보로 바뀌어요.";
            case "MIXED" -> "앞쪽 날짜는 일기예보, 뒤쪽 날짜는 작년 같은 날 날씨예요.";
            default -> "날씨 정보를 불러오지 못했어요. 잠시 후 다시 확인해 주세요.";
        };
    }

    /** 한 구간 날씨를 받아온다 (같은 요청은 메모리에 잠깐 캐시) */
    private Map<LocalDate, DailyWeather> fetch(String kind, double lat, double lng, LocalDate from, LocalDate to,
                                               boolean forecast) {
        String key = kind + ":" + WeatherClient.round(lat) + "," + WeatherClient.round(lng) + ":" + from + ":" + to;
        Instant now = clock.instant();
        Cached hit = cache.get(key);
        if (hit != null && hit.expiresAt().isAfter(now)) return hit.byDate();

        Optional<List<DailyWeather>> result = forecast
                ? client.forecast(lat, lng, from, to) : client.archive(lat, lng, from, to);
        if (result.isEmpty()) return Map.of();   // 실패는 캐시하지 않는다 (다음 조회 때 다시)
        Map<LocalDate, DailyWeather> byDate = new HashMap<>();
        result.orElseThrow().forEach(w -> byDate.put(w.date(), w));
        Duration ttl = forecast ? Duration.ofMinutes(props.getForecastCacheMinutes())
                : Duration.ofHours(props.getArchiveCacheHours());
        cache.put(key, new Cached(Map.copyOf(byDate), now.plus(ttl)));
        if (cache.size() > 2000) cache.entrySet().removeIf(e -> e.getValue().expiresAt().isBefore(now));
        return byDate;
    }

    private record Cached(Map<LocalDate, DailyWeather> byDate, Instant expiresAt) {
    }
}

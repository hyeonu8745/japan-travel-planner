package com.example.japantravelplanner.itinerary.dto;

import com.example.japantravelplanner.itinerary.transit.TransitPlan;
import com.example.japantravelplanner.attraction.entity.Attraction;
import com.example.japantravelplanner.global.util.GeoUtils;
import com.example.japantravelplanner.itinerary.entity.DroppedPlace;
import com.example.japantravelplanner.itinerary.entity.Itinerary;
import com.example.japantravelplanner.itinerary.entity.ItineraryDay;
import com.example.japantravelplanner.itinerary.entity.ItinerarySource;
import com.example.japantravelplanner.itinerary.entity.ItineraryStop;
import com.example.japantravelplanner.itinerary.meal.RegularHoliday;
import com.example.japantravelplanner.itinerary.naming.GenreLabels;
import com.example.japantravelplanner.itinerary.planner.AirportPlan;
import com.example.japantravelplanner.itinerary.planner.DropReason;
import com.example.japantravelplanner.itinerary.planner.StopType;
import com.example.japantravelplanner.itinerary.reason.ReasonContext;
import com.example.japantravelplanner.itinerary.reason.StopReason;
import com.example.japantravelplanner.itinerary.reason.StopReasons;
import com.example.japantravelplanner.itinerary.travel.LegMode;
import com.example.japantravelplanner.itinerary.zone.TripZone;
import com.example.japantravelplanner.restaurant.entity.Restaurant;
import com.example.japantravelplanner.trip.entity.Trip;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** 완성된 일정 한 벌 (화면의 타임라인, 지도, 장소 상세에 필요한 값). 엔티티를 열어둔 트랜잭션 안에서 만든다 */
public record ItineraryResponseDto(
        Long id,
        Long tripId,
        int version,
        ItinerarySource source,
        String changeNote,
        double krwPerYen,
        LocalDateTime createdAt,
        AccommodationDto accommodation,
        List<DayDto> days,
        ExchangeRateDto exchangeRate    // 이 일정의 환율 기준일·출처 (예전 일정은 date·source가 null)

) {

    /**
     * @param krwPerYen   1엔당 원 (위 krwPerYen과 같은 값)
     * @param date        환율 기준일 (null이면 고정값 또는 예전 일정)
     * @param source      KOREAEXIM / FRANKFURTER / FIXED, 예전 일정은 null
     * @param sourceLabel 화면 표시용 ("한국수출입은행", "Frankfurter(유럽중앙은행 등)", "고정 환율")
     */
    public record ExchangeRateDto(double krwPerYen, LocalDate date, String source, String sourceLabel) {

        /** 환율 응답 (출처 이름 포함) */
        static ExchangeRateDto of(double krwPerYen, LocalDate date, String source) {
            String label = source == null ? "고정 환율" : switch (source) {
                case "KOREAEXIM" -> "한국수출입은행";
                case "FRANKFURTER" -> "Frankfurter(유럽중앙은행 등)";
                default -> "고정 환율";
            };
            return new ExchangeRateDto(krwPerYen, date, source, label);
        }
    }

    /** 숙소 (지도의 숙소 핀, 하루의 출발점). 좌표는 일정을 만들 때 주소로 찾아 저장한 값 */
    public record AccommodationDto(String name, String address, Double lat, Double lng) {
    }

    public record DayDto(
            int dayNumber,
            LocalDate date,
            TripZone zone,
            String zoneLabel,
            LocalTime windowStart,
            LocalTime windowEnd,
            String description,
            List<StopDto> stops,
            List<DroppedDto> dropped,
            List<String> warnings,
            List<TripZone> zones,     // 그날 실제로 도는 지역 (중심 지역 먼저, 관광지 위치로 계산). 하루에 두 지역일 수 있다
            String zonesLabel,        // zones를 한 줄로 ("아사쿠사·우에노 + 아키하바라·간다")
            List<TransferDto> transfers,  // 공항 이동 (첫날·마지막 날, 비행기 시각이 있을 때만. 없으면 빈 목록)
            String title              // 사용자가 정한 날 제목 (11-30, 없으면 null). 있으면 zoneLabel·zonesLabel 도 이 제목
    ) {
    }

    /**
     * 공항 이동 한 단계 (일정 항목이 아니라 서버가 여행 조건으로 계산해 붙이는 안내).
     *
     * @param kind     FLIGHT_ARRIVAL, AIRPORT_TO_HOTEL, HOTEL_DROP / CHECKOUT, HOTEL_PICKUP, HOTEL_TO_AIRPORT, FLIGHT_DEPARTURE / DAY_TRIP_GO, DAY_TRIP_BACK (당일치기 날, 11-22)
     * @param position BEFORE = 그날 첫 장소 앞에, AFTER = 마지막 장소 뒤에 보여준다
     * @param route    당일치기 날 숙소 ↔ 출발역 대중교통 경로 (11-29, DAY_TRIP_GO = 숙소 → 역, DAY_TRIP_BACK = 역 → 숙소).
     *                 못 찾거나(걸어가는 거리 등) 다른 단계면 null
     * @param mapsUrl  route 와 같은 구간의 Google 지도 길찾기 링크 (당일치기 단계만, 없으면 null)
     */
    public record TransferDto(LocalTime time, String kind, String label, String position,
                              TransitPlan route, String mapsUrl, List<RouteOptionDto> routeOptions, String routeKey,
                              TrainLegDto train) {
        /** 경로 없이 (공항 이동 등) */
        public TransferDto(LocalTime time, String kind, String label, String position) {
            this(time, kind, label, position, null, null, List.of(), null, null);
        }

        /** 경로 하나만 (고를 것 없이) */
        public TransferDto(LocalTime time, String kind, String label, String position, TransitPlan route, String mapsUrl) {
            this(time, kind, label, position, route, mapsUrl, List.of(), route == null ? null : route.key(), null);
        }
    }

    /**
     * 열차 구간 노선 카드는 안내 문구와 맞을 때만 (12-02, 15개 경로 확인).
     * 고속버스로 가는 길(가와구치코·유후인·벳푸·다카야마)은 철도 경로가 나와도 붙이지 않고,
     * 안내는 직통인데 데이터에 급행 직통이 없어 갈아타는 길이 나오면(교토 → 나라 긴테쓰 급행) 붙이지 않는다
     */
    static TransitPlan trainRoute(String label, TransitPlan route) {
        if (route == null || label == null) return null;
        if (label.contains("버스")) return null;
        if (route.segments().size() > 1 && !label.contains("환승")) return null;
        return route;
    }

    /**
     * 당일치기 도시 사이 열차 구간 (12-02). transfers 의 DAY_TRIP_GO·BACK 에 붙는다.
     * 화면 순서: route(숙소 ↔ 숙소 도시 역, 시내 경로) → train(역 ↔ 역) → 그 도시. route 는 숙소 쪽 구간만이라 따로 보여 준다
     *
     * @param from    타는 역 (DAY_TRIP_GO = 숙소 도시 역, BACK = 당일치기 도시 역), to 내리는 역
     * @param label   타는 열차 (예: JR 신쾌속), minutes 편도 분, fareYen 편도 1인 운임
     * @param mapsUrl 두 역 사이 Google 지도 대중교통 길찾기
     */
    public record TrainLegDto(String from, String to, String label, int minutes, int fareYen, String mapsUrl,
                              TransitPlan route) {
        /**
         * route = 두 역 사이 노선 카드·지도 선 (12-02, 우메다 카드 다음에 열차 구간 경로가 없었다). 시간·운임은 위 값(공식 운임표)이고
         * route 는 보여 주기만 한다. 특급·신칸센은 노선 데이터에서 빼므로 보통·쾌속 노선으로 나오고, 못 찾으면 null
         */
        public TrainLegDto(String from, String to, String label, int minutes, int fareYen, String mapsUrl) {
            this(from, to, label, minutes, fareYen, mapsUrl, null);
        }
    }

    /**
     * @param reasons 이곳을 고른 이유 (화면의 칩, 최대 3개, 없으면 빈 목록). 서버가 고른 기준에서 매번 계산한다
     */
    public record StopDto(
            Long id,
            int order,
            StopType type,
            String name,
            LocalTime arrival,
            LocalTime departure,
            int stayMinutes,
            int waitMinutes,
            TravelDto travel,
            Double lat,
            Double lng,
            AttractionDto attraction,
            RestaurantDto restaurant,
            List<AlternativeDto> alternatives,
            List<StopReason> reasons,
            String nameKo,            // 한국어 이름 (없으면 null → 화면은 name). 화면은 "한국어 + 작게 원래 이름"
            GooglePlaceDto place      // 구글 지도 링크로 넣은 곳이면 장소 정보 (attraction·restaurant 는 null, 11-29)
    ) {

        /** Google 장소 없이 (예전 모양) */
        public StopDto(Long id, int order, StopType type, String name, LocalTime arrival, LocalTime departure,
                       int stayMinutes, int waitMinutes, TravelDto travel, Double lat, Double lng,
                       AttractionDto attraction, RestaurantDto restaurant, List<AlternativeDto> alternatives,
                       List<StopReason> reasons, String nameKo) {
            this(id, order, type, name, arrival, departure, stayMinutes, waitMinutes, travel, lat, lng,
                    attraction, restaurant, alternatives, reasons, nameKo, null);
        }

        /** 한국어 이름만 바꾼 복사본 */
        StopDto withNameKo(String value) {
            return new StopDto(id, order, type, name, arrival, departure, stayMinutes, waitMinutes, travel, lat, lng,
                    attraction, restaurant, alternatives, reasons, value, place);
        }

        /** 식당 대안 목록만 바꾼 복사본 */
        StopDto withAlternatives(List<AlternativeDto> value) {
            return new StopDto(id, order, type, name, arrival, departure, stayMinutes, waitMinutes, travel, lat, lng,
                    attraction, restaurant, value, reasons, nameKo, place);
        }
    }

    /**
     * 구글 지도 링크로 넣은 장소 (11-29). 상세(평점·사진·영업시간)는 화면에서 placeId 로 볼 때 받는다.
     * @param category Google 대표 종류 (예: cafe, museum)
     * @param mapsUrl  Google 지도에서 이 장소 열기
     */
    public record GooglePlaceDto(String placeId, String category, String mapsUrl) {
    }

    /**
     * 앞 장소 → 이 장소 이동
     * @param route   대중교통 구간이면 대강의 경로 (가까운 역·탈 노선, 정차역 순서로 찾은 참고용, 11-22). 못 찾으면 null
     * @param mapsUrl Google 지도 길찾기 링크 (앞 장소 좌표가 있을 때). 정확한 경로·시간은 여기서 확인
     */
    public record TravelDto(LegMode mode, int minutes, int distanceMeters, boolean estimated,
                            TransitPlan route, String mapsUrl, List<RouteOptionDto> routeOptions, String routeKey) {
        /** 경로 안내 없이 (교체 후보 미리보기 등) */
        public TravelDto(LegMode mode, int minutes, int distanceMeters, boolean estimated) {
            this(mode, minutes, distanceMeters, estimated, null, null, List.of(), null);
        }

        /** 고를 경로 없이 */
        public TravelDto(LegMode mode, int minutes, int distanceMeters, boolean estimated, TransitPlan route, String mapsUrl) {
            this(mode, minutes, distanceMeters, estimated, route, mapsUrl, List.of(), route == null ? null : route.key());
        }
    }

    /**
     * 고를 수 있는 대중교통 경로 (11-29, 7·8단계 A). travel.route 는 이 중 고른 것(고르지 않았으면 맨 앞 추천).
     * @param key   고를 때 보내는 값 (PUT /stops/{stopId}/transit-route)
     * @param kind  RECOMMENDED 추천 · LESS_WALK 덜 걷는 길 · RAIL_ONLY 전철만 · WITH_BUS 버스 포함 · FASTER 더 빠른 길
     * @param label 화면 이름표 (예: "추천 · 직통", "덜 걷는 길 · 1번 환승")
     */
    public record RouteOptionDto(String key, String kind, String label, TransitPlan route) {
    }

    /** 구간 대중교통 경로 찾기 (TransitGuide.plan). 응답을 만들 때만 쓰고 저장하지 않는다 */
    @FunctionalInterface
    public interface TransitLookup {
        java.util.Optional<TransitPlan> plan(double fromLat, double fromLng, double toLat, double toLng);

        /** 여행의 전철 우선·버스 우선을 붙인 찾기 (11-29). 기본은 우선 없이 그대로 */
        default TransitLookup with(com.example.japantravelplanner.trip.entity.TransitPreference preference) {
            return this;
        }

        /** 고를 수 있는 경로들 (11-29). 기본은 plan 하나를 추천으로 */
        default List<com.example.japantravelplanner.itinerary.transit.TransitGuide.RouteOption> options(
                double fromLat, double fromLng, double toLat, double toLng) {
            return plan(fromLat, fromLng, toLat, toLng)
                    .map(p -> List.of(new com.example.japantravelplanner.itinerary.transit.TransitGuide.RouteOption(
                            com.example.japantravelplanner.itinerary.transit.TransitGuide.RECOMMENDED, "추천", p)))
                    .orElse(List.of());
        }

        TransitLookup NONE = (a, b, c, d) -> java.util.Optional.empty();
    }

    /**
     * @param rating      Google 평점. 확장 데이터 관광지는 없을 수 있다 (null)
     * @param mustSee     그 도시에서 꼭 가는 대표 관광지 (11-18 추가)
     * @param photo       위키미디어 대표 사진 (없으면 null → 화면은 Google 사진). 작가·라이선스를 사진과 함께 표시해야 한다 (11-18 추가)
     * @param historyNote 역사 배경 안내 한 줄 (민감하지만 대표 관광지라 빼지 않은 곳, 없으면 null, 11-18 추가)
     * @param info        운영 정보: 운영 시간·휴관일·입장료·예약·공식 링크·야경 (VisitInfo, 정보가 없으면 null, 11-29 추가)
     */
    public record AttractionDto(Long id, List<String> labels, Double rating, Integer reviewCount, String address,
                                String ward, String placeId, boolean mustSee, PhotoDto photo, String historyNote,
                                com.example.japantravelplanner.attraction.info.VisitInfo info) {

        /** 예전 필드만 (사진·꼭 가는 곳 없이) */
        public AttractionDto(Long id, List<String> labels, Double rating, Integer reviewCount, String address,
                             String ward, String placeId) {
            this(id, labels, rating, reviewCount, address, ward, placeId, false, null, null, null);
        }

        /** 운영 정보 없이 (11-29 전) */
        public AttractionDto(Long id, List<String> labels, Double rating, Integer reviewCount, String address,
                             String ward, String placeId, boolean mustSee, PhotoDto photo, String historyNote) {
            this(id, labels, rating, reviewCount, address, ward, placeId, mustSee, photo, historyNote, null);
        }
    }

    /**
     * 관광지 대표 사진 (위키미디어 공용).
     * @param url        썸네일 주소
     * @param artist     작가 (HTML 이 섞여 있을 수 있어 글자만 보여 줄 것)
     * @param license    라이선스 이름 (예: CC BY-SA 4.0)
     * @param licenseUrl 라이선스 주소
     * @param credit     출처 표시 문구
     */
    public record PhotoDto(String url, Integer width, Integer height, String artist, String license,
                           String licenseUrl, String credit) {

        /** 엔티티 사진 → 응답 (주소가 없으면 null) */
        public static PhotoDto of(com.example.japantravelplanner.attraction.entity.AttractionPhoto photo) {
            if (photo == null || photo.getThumb() == null || photo.getThumb().isBlank()) return null;
            return new PhotoDto(photo.getThumb(), photo.getWidth(), photo.getHeight(), photo.getArtist(),
                    photo.getLicense(), photo.getLicenseUrl(), photo.getCredit());
        }
    }

    /**
     * @param holiday         정기 휴일 (타베로그 원본 문구 그대로. 임시 휴무는 반영되지 않음)
     * @param closedOnVisitDay 방문하는 날이 정기 휴일 요일인지 (문구가 애매하면 false. 공휴일은 판단하지 않음)
     */
    public record RestaurantDto(Long id, String genre, Double rating, String budget, String address,
                                boolean budgetRelaxed, boolean genreRepeated,
                                Integer reviewCount, String nearestStation, Integer nearestDistance, String holiday,
                                boolean closedOnVisitDay,
                                List<String> genreLabels) {   // 장르 한국어 이름 (GenreLabels, 예: [츠케멘, 라멘])
    }

    /** 고른 식당 대신 선택할 수 있는 다음 후보 (식당 항목에만 있고, 관광지 항목은 빈 목록) */
    public record AlternativeDto(Long id, String name, String genre, Double rating, String budget, String address,
                                 Double lat, Double lng, String holiday, boolean closedOnVisitDay,
                                 String nameKo, List<String> genreLabels) {   // 추가

        /** 한국어 이름만 바꾼 복사본 */
        AlternativeDto withNameKo(String value) {
            return new AlternativeDto(id, name, genre, rating, budget, address, lat, lng, holiday, closedOnVisitDay,
                    value, genreLabels);
        }
    }

    public record DroppedDto(String name, DropReason reason, String reasonLabel) {
    }

    /**
     * 한국어 이름이 비어 있던 항목에 새로 만든 이름을 채운 복사본 (KoreanNameService.fill).
     * 이미 이름이 있는 항목은 그대로 둔다
     * @param attractionNames 관광지 id → 한국어 이름
     * @param restaurantNames 식당 id → 한국어 이름 (고른 식당과 다음 후보 모두)
     */
    public ItineraryResponseDto withKoreanNames(Map<Long, String> attractionNames, Map<Long, String> restaurantNames) {
        List<DayDto> newDays = days.stream().map(day -> new DayDto(day.dayNumber(), day.date(), day.zone(),
                day.zoneLabel(), day.windowStart(), day.windowEnd(), day.description(),
                day.stops().stream().map(stop -> {
                    StopDto s = stop;
                    if (s.nameKo() == null) {
                        String found = s.attraction() != null ? attractionNames.get(s.attraction().id())
                                : s.restaurant() != null ? restaurantNames.get(s.restaurant().id()) : null;
                        if (found != null) s = s.withNameKo(found);
                    }
                    return s.withAlternatives(s.alternatives().stream()
                            .map(alt -> alt.nameKo() == null && restaurantNames.containsKey(alt.id())
                                    ? alt.withNameKo(restaurantNames.get(alt.id())) : alt)
                            .toList());
                }).toList(),
                day.dropped(), day.warnings(), day.zones(), day.zonesLabel(), day.transfers(), day.title())).toList();
        return new ItineraryResponseDto(id, tripId, version, source, changeNote, krwPerYen, createdAt, accommodation, newDays,
                exchangeRate);
    }

    /** 식당 대안 후보를 조회하지 않는 형태 (대안은 빈 목록) */
    public static ItineraryResponseDto from(Itinerary itinerary, Function<String, List<String>> typeLabels) {
        return from(itinerary, typeLabels, Map.of());
    }

    /**
     * @param typeLabels   Google type 문자열 → 화면에 보이는 한국어 이름
     * @param alternatives 식당 id → 식당 (대안 후보를 풀어서 보여주기 위해 미리 한꺼번에 조회한 것)
     */
    public static ItineraryResponseDto from(Itinerary itinerary, Function<String, List<String>> typeLabels,
                                            Map<Long, Restaurant> alternatives) {
        return from(itinerary, typeLabels, alternatives, ReasonContext.NONE);
    }

    /**
     * @param reasons 고른 이유를 계산할 여행 조건 (관심사, 음식 조건). null이면 관심사·좋아하는 음식 이유 없이
     */
    public static ItineraryResponseDto from(Itinerary itinerary, Function<String, List<String>> typeLabels,
                                            Map<Long, Restaurant> alternatives, ReasonContext reasons) {
        return from(itinerary, typeLabels, alternatives, reasons, TransitLookup.NONE);
    }

    /** @param transit 대중교통 구간의 대강의 경로 찾기 (11-22) */
    public static ItineraryResponseDto from(Itinerary itinerary, Function<String, List<String>> typeLabels,
                                            Map<Long, Restaurant> alternatives, ReasonContext reasons,
                                            TransitLookup transit) {
        ReasonContext context = ReasonContext.orNone(reasons);
        Trip trip = itinerary.getTrip();
        int lastDay = itinerary.getDays().stream().mapToInt(ItineraryDay::getDayNumber).max().orElse(1);
        TransitLookup lookup = (transit == null ? TransitLookup.NONE : transit)
                .with(trip == null ? null : trip.transitPreferenceOrAny());
        List<DayDto> days = itinerary.getDays().stream()
                .map(day -> toDay(day, typeLabels, alternatives, context, transfersOf(trip, day, lastDay, lookup),
                        travels(trip, day, lookup))).toList();
        AccommodationDto accommodation = new AccommodationDto(trip.getAccommodationName(),
                trip.getAccommodationAddress(), GeoUtils.lat(trip.getAccommodationLocation()), GeoUtils.lng(trip.getAccommodationLocation()));
        return new ItineraryResponseDto(itinerary.getId(), trip.getId(), itinerary.getVersionNo(), itinerary.getSource(),
                itinerary.getChangeNote(), itinerary.getKrwPerYen(), itinerary.getCreatedAt(), accommodation, days,
                ExchangeRateDto.of(itinerary.getKrwPerYen(), itinerary.getExchangeRateDate(), itinerary.getExchangeRateSource()));
    }

    /** 일정 전체에서 대안 후보로 쓰인 식당 id (한 번에 조회하려고 모은다) */
    public static Set<Long> alternativeRestaurantIds(Itinerary itinerary) {
        Set<Long> ids = new LinkedHashSet<>();
        itinerary.getDays().forEach(day -> day.getStops().forEach(stop -> ids.addAll(stop.getAlternativeRestaurantIds())));
        return ids;
    }

    /** 첫날은 공항 → 숙소, 마지막 날은 체크아웃 … 숙소 → 공항 (하루짜리 여행이면 둘 다), 당일치기 날은 숙소 ↔ 그 도시 */
    static List<TransferDto> transfersOf(Trip trip, ItineraryDay day, int lastDay) {
        return transfersOf(trip, day, lastDay, TransitLookup.NONE);
    }

    /** @param transit 당일치기 날 숙소 ↔ 출발역 경로 찾기 (11-29) */
    static List<TransferDto> transfersOf(Trip trip, ItineraryDay day, int lastDay, TransitLookup transit) {
        if (trip == null) return List.of();
        List<AirportPlan.Step> steps = new java.util.ArrayList<>();
        if (day.getDayNumber() == 1) steps.addAll(AirportPlan.arrivalSteps(trip));
        // 숙소를 옮기는 날 (11-29): 체크아웃 → 이동 → 새 숙소에 짐 맡기기
        steps.addAll(com.example.japantravelplanner.itinerary.planner.StayDays.moveSteps(trip, day.getDate()));
        if (day.getDayNumber() == lastDay) {
            steps.addAll(AirportPlan.departureSteps(trip, day.getWindowStart(), day.getLuggageName(), day.getLuggageAirportMinutes()));
        }
        // 당일치기 날: 숙소 → 역 → 그 도시 / 마지막 장소 → 역 → 숙소 (11-22)
        java.time.LocalTime lastDeparture = day.getStops().stream()
                .max(java.util.Comparator.comparingInt(ItineraryStop::getStopOrder))
                .map(ItineraryStop::getDepartureTime).orElse(day.getWindowEnd());
        steps.addAll(com.example.japantravelplanner.itinerary.planner.DayTrips.steps(trip, day.getZone(), day.getDate(),
                day.getWindowStart(), lastDeparture));
        var dayTrip = com.example.japantravelplanner.itinerary.planner.DayTrips.routeOf(trip, day.getZone(), day.getDate());
        org.locationtech.jts.geom.Point hotel = com.example.japantravelplanner.itinerary.planner.StayDays.stayOn(trip, day.getDate())
                .map(com.example.japantravelplanner.trip.entity.TripStay::getLocation)
                .orElse(trip.getAccommodationLocation());
        return steps.stream().map(st -> {
            // 공항 ↔ 숙소(짐 맡긴 곳)도 경로·길찾기 (12-05: 첫날·마지막 날 공항 가는 길이 글자만 있었다)
            if (hotel != null && (st.kind().equals("AIRPORT_TO_HOTEL") || st.kind().equals("HOTEL_TO_AIRPORT"))) {
                return airportTransfer(trip, day, st, hotel, transit);
            }
            if (dayTrip.isEmpty() || hotel == null
                    || !(st.kind().equals("DAY_TRIP_GO") || st.kind().equals("DAY_TRIP_BACK"))) {
                return new TransferDto(st.time(), st.kind(), st.label(), st.position());
            }
            // 숙소 ↔ 숙소 도시 출발역 (예: 난바 숙소 → 오사카역). 그 도시 도착역 → 첫 장소는 첫 항목의 이동에 이미 나온다
            var station = dayTrip.get().stationOf(com.example.japantravelplanner.itinerary.planner.DayTrips.baseOn(trip, day.getDate()));
            boolean go = st.kind().equals("DAY_TRIP_GO");
            double fromLat = go ? hotel.getY() : station.lat(), fromLng = go ? hotel.getX() : station.lng();
            double toLat = go ? station.lat() : hotel.getY(), toLng = go ? station.lng() : hotel.getX();
            // 고를 수 있는 경로 (맨 앞이 추천). 사용자가 고른 것이 아직 후보에 있으면 그것 (12-02, 항목 구간과 같은 방식)
            List<RouteOptionDto> options = (transit == null ? TransitLookup.NONE : transit)
                    .options(fromLat, fromLng, toLat, toLng).stream()
                    .map(o -> new RouteOptionDto(o.route().key(), o.kind(), o.label(), o.route())).toList();
            String chosen = go ? day.getGoTransitChoice() : day.getBackTransitChoice();
            TransitPlan route = options.stream().filter(o -> o.key().equals(chosen)).findFirst()
                    .or(() -> options.stream().findFirst()).map(RouteOptionDto::route).orElse(null);
            var other = dayTrip.get().stationOf(dayTrip.get().other(
                    com.example.japantravelplanner.itinerary.planner.DayTrips.baseOn(trip, day.getDate())));
            var trainFrom = go ? station : other;
            var trainTo = go ? other : station;
            TransitPlan trainRoute = trainRoute(dayTrip.get().label(), (transit == null ? TransitLookup.NONE : transit)
                    .plan(trainFrom.lat(), trainFrom.lng(), trainTo.lat(), trainTo.lng()).orElse(null));
            TrainLegDto train = new TrainLegDto(trainFrom.name(), trainTo.name(), dayTrip.get().label(),
                    dayTrip.get().minutes(), dayTrip.get().fareYen(),
                    mapsUrl(trainFrom.lat(), trainFrom.lng(), trainTo.lat(), trainTo.lng(), LegMode.TRANSIT), trainRoute);
            return new TransferDto(st.time(), st.kind(), st.label(), st.position(), route,
                    mapsUrl(fromLat, fromLng, toLat, toLng, LegMode.TRANSIT), options, route == null ? null : route.key(), train);
        }).toList();
    }

    /**
     * 공항 → 숙소(첫날) · 숙소 또는 짐 맡긴 곳 → 공항(마지막 날) 단계에 대중교통 경로 후보와 길찾기 링크를 붙인다.
     * 고른 경로는 당일치기와 같은 칸 (공항 → 숙소 = go, → 공항 = back)
     */
    private static TransferDto airportTransfer(Trip trip, ItineraryDay day, AirportPlan.Step st,
                                               org.locationtech.jts.geom.Point hotel, TransitLookup transit) {
        boolean arrival = st.kind().equals("AIRPORT_TO_HOTEL");
        var airport = arrival ? trip.arrivalAirportInfo() : trip.departureAirportInfo();
        if (airport.isEmpty()) return new TransferDto(st.time(), st.kind(), st.label(), st.position());
        double placeLat = hotel.getY(), placeLng = hotel.getX();
        if (!arrival && day.getLuggageLat() != null && day.getLuggageLng() != null) {
            placeLat = day.getLuggageLat();
            placeLng = day.getLuggageLng();
        }
        double fromLat = arrival ? airport.get().lat() : placeLat, fromLng = arrival ? airport.get().lng() : placeLng;
        double toLat = arrival ? placeLat : airport.get().lat(), toLng = arrival ? placeLng : airport.get().lng();
        List<RouteOptionDto> options = (transit == null ? TransitLookup.NONE : transit)
                .options(fromLat, fromLng, toLat, toLng).stream()
                .map(o -> new RouteOptionDto(o.route().key(), o.kind(), o.label(), o.route())).toList();
        String chosen = arrival ? day.getGoTransitChoice() : day.getBackTransitChoice();
        TransitPlan route = options.stream().filter(o -> o.key().equals(chosen)).findFirst()
                .or(() -> options.stream().findFirst()).map(RouteOptionDto::route).orElse(null);
        return new TransferDto(st.time(), st.kind(), st.label(), st.position(), route,
                mapsUrl(fromLat, fromLng, toLat, toLng, LegMode.TRANSIT), options, route == null ? null : route.key(), null);
    }

    /**
     * 그날 항목마다 이동 (앞 장소 → 이 장소). 첫 항목의 앞 장소는 숙소, 당일치기 날은 그 도시 도착역.
     * 대중교통 구간은 대강의 경로, 모든 구간에 Google 지도 길찾기 링크
     */
    static Map<ItineraryStop, TravelDto> travels(Trip trip, ItineraryDay day, TransitLookup transit) {
        Map<ItineraryStop, TravelDto> result = new java.util.IdentityHashMap<>();
        com.example.japantravelplanner.itinerary.travel.TravelPoint previous = null;
        if (trip != null && trip.getAccommodationLocation() != null) {
            previous = com.example.japantravelplanner.itinerary.planner.DayTrips.startPoint(trip, day.getZone(), day.getDate(),
                    com.example.japantravelplanner.itinerary.travel.TravelPoint.of(trip.getAccommodationName(), trip.getAccommodationLocation()));
        }
        List<ItineraryStop> ordered = day.getStops().stream()
                .sorted(java.util.Comparator.comparingInt(ItineraryStop::getStopOrder)).toList();
        for (ItineraryStop stop : ordered) {
            org.locationtech.jts.geom.Point at = stop.placeLocation();
            TransitPlan route = null;
            String url = null;
            List<RouteOptionDto> options = List.of();
            // 넓은 곳(USJ 등)은 입구 좌표로 길을 찾는다
            double[] point = at == null ? null : com.example.japantravelplanner.itinerary.transit.Entrances
                    .of(stop.getAttraction() != null ? stop.getAttraction().getName() : null)
                    .orElse(new double[]{at.getY(), at.getX()});
            if (previous != null && point != null) {
                url = mapsUrl(previous.lat(), previous.lng(), point[0], point[1], stop.getTravelMode());
                if (stop.getTravelMode() == LegMode.TRANSIT) {
                    // 고를 수 있는 경로 (맨 앞이 추천). 사용자가 고른 것이 있고 아직 후보에 있으면 그것 (11-29)
                    options = transit.options(previous.lat(), previous.lng(), point[0], point[1]).stream()
                            .map(o -> new RouteOptionDto(o.route().key(), o.kind(), o.label(), o.route())).toList();
                    List<RouteOptionDto> found = options;
                    route = found.stream().filter(o -> o.key().equals(stop.getTransitChoice())).findFirst()
                            .or(() -> found.stream().findFirst()).map(RouteOptionDto::route).orElse(null);
                }
            }
            result.put(stop, new TravelDto(stop.getTravelMode(), stop.getTravelMinutes(),
                    stop.getTravelDistanceMeters(), stop.isTravelEstimated(), route, url, options,
                    route == null ? null : route.key()));
            if (point != null) previous = new com.example.japantravelplanner.itinerary.travel.TravelPoint(null, point[0], point[1]);
        }
        return result;
    }

    /** Google 지도 길찾기 링크 (대중교통·도보·자동차) */
    static String mapsUrl(double fromLat, double fromLng, double toLat, double toLng, LegMode mode) {
        String travelMode = mode == LegMode.WALK ? "walking" : mode == LegMode.DRIVE ? "driving" : "transit";
        return String.format(java.util.Locale.ROOT,
                "https://www.google.com/maps/dir/?api=1&origin=%.6f,%.6f&destination=%.6f,%.6f&travelmode=%s",
                fromLat, fromLng, toLat, toLng, travelMode);
    }

    /** 하루 엔티티 → 응답 (항목, 지역, 빠진 장소, 안내, 공항 이동) */
    private static DayDto toDay(ItineraryDay day, Function<String, List<String>> typeLabels,
                                Map<Long, Restaurant> alternatives, ReasonContext reasons, List<TransferDto> transfers,
                                Map<ItineraryStop, TravelDto> travels) {
        List<TripZone> zones = zonesOf(day);
        List<String> outside = outsidePlaces(day);
        boolean onlyOutside = !outside.isEmpty() && !hasZoneAttraction(day);
        String zonesLabel = onlyOutside ? String.join("·", outside)
                : outside.isEmpty() ? TripZone.labelOf(zones) : TripZone.labelOf(zones) + " + " + String.join("·", outside);
        String custom = day.getTitle();
        if (custom != null) zonesLabel = custom;
        return new DayDto(day.getDayNumber(), day.getDate(), day.getZone(),
                custom != null ? custom : onlyOutside ? String.join("·", outside) : day.getZone().getLabel(),
                day.getWindowStart(), day.getWindowEnd(), day.getDescription(),
                day.getStops().stream().map(stop -> toStop(stop, day.getDate(), typeLabels, alternatives, reasons,
                        travels.get(stop))).toList(),
                day.getDropped().stream().map(ItineraryResponseDto::toDropped).toList(),
                List.copyOf(day.getWarnings()), zones, zonesLabel, transfers, custom);
    }

    /**
     * 그날 관광지(구글 장소·우리 데이터) 중 어느 지역 반경에도 없는 곳의 이름 (11-30: 지브리 파크만 가는 날 제목이 예전 지역 이름 그대로였다).
     * 지역 반경 안에 있는 구글 장소는 zonesOf 가 그 지역으로 센다
     */
    static List<String> outsidePlaces(ItineraryDay day) {
        List<String> names = new java.util.ArrayList<>();
        for (ItineraryStop stop : day.getStops()) {
            if (stop.getType() != StopType.ATTRACTION) continue;
            // 우리 데이터 관광지도 지역 밖일 수 있다 (12-05: 지브리 파크 가는 날 제목이 "나고야항·레고랜드"로 남던 것)
            var a = stop.getAttraction();
            if (!stop.isGooglePlace() && a == null) continue;
            org.locationtech.jts.geom.Point p = stop.isGooglePlace() ? stop.placeLocation() : a.getLocation();
            if (p == null || TripZone.nearest(p.getY(), p.getX()).isPresent()) continue;
            String name = stop.isGooglePlace()
                    ? (stop.getPlaceNameKo() != null && !stop.getPlaceNameKo().isBlank() ? stop.getPlaceNameKo() : stop.getPlaceName())
                    : (a.getNameKo() != null && !a.getNameKo().isBlank() ? a.getNameKo() : a.getName());
            if (name != null && !names.contains(name)) names.add(name);
        }
        return names;
    }

    /** 그날 지역 안 관광지가 하나라도 있는지 (우리 데이터 관광지 또는 지역 반경 안 구글 장소) */
    private static boolean hasZoneAttraction(ItineraryDay day) {
        return day.getStops().stream().filter(stop -> stop.getType() == StopType.ATTRACTION).anyMatch(stop -> {
            if (stop.isGooglePlace()) {
                org.locationtech.jts.geom.Point p = stop.placeLocation();
                return p != null && TripZone.nearest(p.getY(), p.getX()).isPresent();
            }
            if (stop.getAttraction() == null) return false;
            org.locationtech.jts.geom.Point p = stop.getAttraction().getLocation();
            return p == null || TripZone.nearest(p.getY(), p.getX()).isPresent();
        });
    }

    /** 그날 도는 지역: 관광지 위치의 지역 (중심 지역에 관광지가 있으면 맨 앞, 관광지가 없으면 중심 지역) */
    static List<TripZone> zonesOf(ItineraryDay day) {
        List<TripZone> stopZones = new java.util.ArrayList<>();
        day.getStops().stream()
                .filter(stop -> stop.getType() == StopType.ATTRACTION)
                .forEach(stop -> {
                    org.locationtech.jts.geom.Point p = stop.isGooglePlace() ? stop.placeLocation()
                            : stop.getAttraction() == null ? null : stop.getAttraction().getLocation();
                    if (p != null) TripZone.nearest(p.getY(), p.getX()).ifPresent(stopZones::add);
                });
        return TripZone.visited(day.getZone(), stopZones);
    }

    /** 항목 엔티티 → 응답 (관광지면 종류·이유, 식당이면 장르·예산·대안·이유, 이동) */
    private static StopDto toStop(ItineraryStop stop, LocalDate date, Function<String, List<String>> typeLabels,
                                  Map<Long, Restaurant> alternatives, ReasonContext reasons, TravelDto computed) {
        TravelDto travel = computed != null ? computed : new TravelDto(stop.getTravelMode(), stop.getTravelMinutes(),
                stop.getTravelDistanceMeters(), stop.isTravelEstimated());

        if (stop.isGooglePlace()) {
            org.locationtech.jts.geom.Point p = stop.placeLocation();
            return new StopDto(stop.getId(), stop.getStopOrder(), stop.getType(), stop.getPlaceName(),
                    stop.getArrivalTime(), stop.getDepartureTime(), stop.getStayMinutes(), stop.getWaitMinutes(),
                    travel, GeoUtils.lat(p), GeoUtils.lng(p), null, null, List.of(), List.of(), stop.getPlaceNameKo(),
                    new GooglePlaceDto(stop.getPlaceId(), stop.getPlaceCategory(),
                            "https://www.google.com/maps/search/?api=1&query=" + java.net.URLEncoder.encode(
                                    stop.getPlaceName() == null ? "" : stop.getPlaceName(), java.nio.charset.StandardCharsets.UTF_8)
                                    + "&query_place_id=" + stop.getPlaceId()));
        }
        if (stop.getType() == StopType.ATTRACTION) {
            Attraction a = stop.getAttraction();
            return new StopDto(stop.getId(), stop.getStopOrder(), stop.getType(), a.getName(),
                    stop.getArrivalTime(), stop.getDepartureTime(), stop.getStayMinutes(), stop.getWaitMinutes(),
                    travel, GeoUtils.lat(a.getLocation()), GeoUtils.lng(a.getLocation()),
                    new AttractionDto(a.getId(), typeLabels.apply(a.typesOrKind()), a.getRating(), a.getReviewCnt(),
                            a.getAddress(), a.getWard(), a.getPlaceId(), a.isMustSee(), PhotoDto.of(a.getPhoto()),
                            a.getHistoryNote(), com.example.japantravelplanner.attraction.info.VisitInfo.of(a)),
                    null, List.of(), StopReasons.of(stop, reasons), a.getNameKo());
        }

        Restaurant r = stop.getRestaurant();
        return new StopDto(stop.getId(), stop.getStopOrder(), stop.getType(), r.getName(),
                stop.getArrivalTime(), stop.getDepartureTime(), stop.getStayMinutes(), stop.getWaitMinutes(),
                travel, GeoUtils.lat(r.getLocation()), GeoUtils.lng(r.getLocation()),
                null,
                new RestaurantDto(r.getId(), r.genreOrBrand(), r.getRatingVal(), budgetOf(r, stop.getType()), r.getAddress(),
                        stop.isBudgetRelaxed(), stop.isGenreRepeated(),
                        r.getReviewCnt(), r.getNearestStation(), r.getNearestDistance(), r.getHoliday(),
                        RegularHoliday.isClosedOn(r.getHoliday(), date), GenreLabels.of(r.genreOrBrand())),
                toAlternatives(stop, date, alternatives), StopReasons.of(stop, reasons), r.getNameKo());
    }

    // 저장된 순서(점수 높은 순)를 지키고, 그 사이에 사라진 식당은 건너뛴다
    private static List<AlternativeDto> toAlternatives(ItineraryStop stop, LocalDate date, Map<Long, Restaurant> alternatives) {
        return stop.getAlternativeRestaurantIds().stream()
                .map(alternatives::get)
                .filter(java.util.Objects::nonNull)
                .map(r -> new AlternativeDto(r.getId(), r.getName(), r.genreOrBrand(), r.getRatingVal(),
                        budgetOf(r, stop.getType()), r.getAddress(), GeoUtils.lat(r.getLocation()), GeoUtils.lng(r.getLocation()),
                        r.getHoliday(), RegularHoliday.isClosedOn(r.getHoliday(), date),
                        r.getNameKo(), GenreLabels.of(r.genreOrBrand())))
                .toList();
    }

    // 점심이면 점심 예산, 저녁이면 저녁 예산, 쉬는 시간 카페는 낮 예산 → 없으면 저녁 예산.
    // 체인점은 예산 글자가 없어서 브랜드 예산을 같은 모양으로 ("￥500～￥1,000")
    private static String budgetOf(Restaurant r, StopType type) {
        if (r.isChain() && r.getBudgetLunch() == null && r.getBudgetDinner() == null) {
            Integer min = r.getBrand().getBudgetMin();
            Integer max = r.getBrand().getBudgetMax();
            if (min == null || max == null) return null;
            return String.format(java.util.Locale.ROOT, "￥%,d～￥%,d", min, max);
        }
        if (type == StopType.CAFE) {
            return r.getBudgetLunch() != null && !r.getBudgetLunch().isBlank() && !"-".equals(r.getBudgetLunch().strip())
                    ? r.getBudgetLunch() : r.getBudgetDinner();
        }
        return type == StopType.LUNCH ? r.getBudgetLunch() : r.getBudgetDinner();
    }

    /** 빠진 장소 → 응답 (이유 코드와 한국어 설명) */
    private static DroppedDto toDropped(DroppedPlace dropped) {
        return new DroppedDto(dropped.getName(), dropped.getReason(), dropped.getReason().label());
    }

}

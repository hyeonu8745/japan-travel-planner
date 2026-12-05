package com.example.japantravelplanner.itinerary.service;

import com.example.japantravelplanner.itinerary.planner.ManualDays;
import com.example.japantravelplanner.itinerary.planner.StayDays;
import com.example.japantravelplanner.itinerary.planner.DayWindow;

import com.example.japantravelplanner.itinerary.planner.DayTrips;
import com.example.japantravelplanner.attraction.entity.Attraction;
import com.example.japantravelplanner.attraction.repository.AttractionRepository;
import com.example.japantravelplanner.global.exception.BadRequestException;
import com.example.japantravelplanner.global.exception.ConflictException;
import com.example.japantravelplanner.global.util.GeoUtils;
import com.example.japantravelplanner.itinerary.candidate.AttractionScorer;
import com.example.japantravelplanner.itinerary.candidate.ScoredAttraction;
import com.example.japantravelplanner.itinerary.dictionary.PlaceTypeLabels;
import com.example.japantravelplanner.itinerary.dto.AddAttractionCandidatesResponseDto;
import com.example.japantravelplanner.itinerary.dto.AttractionCandidatesResponseDto.CandidateDto;
import com.example.japantravelplanner.itinerary.dto.ItineraryResponseDto;
import com.example.japantravelplanner.itinerary.entity.DroppedPlace;
import com.example.japantravelplanner.itinerary.entity.Itinerary;
import com.example.japantravelplanner.itinerary.entity.ItineraryDay;
import com.example.japantravelplanner.itinerary.entity.ItinerarySource;
import com.example.japantravelplanner.itinerary.entity.ItineraryStop;
import com.example.japantravelplanner.itinerary.planner.DayScheduler;
import com.example.japantravelplanner.itinerary.planner.DayScheduler.RetimeItem;
import com.example.japantravelplanner.itinerary.planner.DayScheduler.Retimed;
import com.example.japantravelplanner.itinerary.planner.StayTimes;
import com.example.japantravelplanner.itinerary.planner.StopType;
import com.example.japantravelplanner.itinerary.planner.TravelOptions;
import com.example.japantravelplanner.itinerary.reason.ReasonContextLoader;
import com.example.japantravelplanner.itinerary.repository.ItineraryRepository;
import com.example.japantravelplanner.itinerary.repository.ItineraryStopRepository;
import com.example.japantravelplanner.itinerary.travel.TravelLeg;
import com.example.japantravelplanner.itinerary.travel.TravelMatrix;
import com.example.japantravelplanner.itinerary.travel.TravelPoint;
import com.example.japantravelplanner.itinerary.travel.TravelProperties;
import com.example.japantravelplanner.itinerary.travel.TravelTimeService;
import com.example.japantravelplanner.restaurant.entity.Restaurant;
import com.example.japantravelplanner.restaurant.repository.RestaurantRepository;
import com.example.japantravelplanner.trip.entity.Trip;
import com.example.japantravelplanner.trip.entity.TripPreference;
import com.example.japantravelplanner.trip.repository.TripPreferenceRepository;
import com.example.japantravelplanner.trip.repository.TripRepository;
import com.example.japantravelplanner.trip.service.TripAccess;
import lombok.extern.slf4j.Slf4j;
import org.locationtech.jts.geom.Point;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Duration;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * 하루 일정의 항목을 지우고, 순서를 바꾸고, 관광지를 끼워 넣는다.
 *
 * 교체와 같은 방식이다. 일정 전체를 복사해서 새 버전(EDITED)으로 저장하고, 바뀐 날만 정해진 순서대로 시각을 다시
 * 계산한다. 시간이 넘쳐도 항목을 빼지 않고 안내 문장으로만 알린다 (사용자가 고른 일정을 서버가 줄이지 않는다).
 * AI를 부르지 않으므로 하루 생성 횟수 제한에 들어가지 않는다. 바뀐 날의 AI 설명은 장소·순서가 달라져서 비운다.
 *
 * 관광지 추가 후보는 관광지 교체 후보와 같은 기준이다 (ItineraryAttractionEditService와 겹치는 작은 도우미가 있다).
 */
@Slf4j
@Service
public class ItineraryStopEditService {

    /** 추가 후보로 보여주는 관광지 수 */
    static final int CANDIDATE_LIMIT = 10;

    private final TripRepository tripRepository;
    private final TripPreferenceRepository preferenceRepository;
    private final ItineraryRepository itineraryRepository;
    private final ItineraryStopRepository stopRepository;
    private final AttractionRepository attractionRepository;
    private final RestaurantRepository restaurantRepository;
    private final AccommodationLocator accommodationLocator;
    private final AttractionScorer attractionScorer;
    private final TravelTimeService travelTimeService;
    private final TravelProperties travelProperties;
    private final DayScheduler dayScheduler;
    private final PlaceTypeLabels typeLabels;
    private final ItineraryVersions versions;
    /** 좌표 → 지역 (직접 짜기에서 그날 지역을 정할 때, 11-29) */
    private java.util.function.BiFunction<Double, Double, java.util.Optional<com.example.japantravelplanner.itinerary.zone.TripZone>> zoneOf =
            com.example.japantravelplanner.itinerary.zone.TripZone::nearest;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setZoneAssigner(com.example.japantravelplanner.itinerary.zone.ZoneAssigner zoneAssigner) {
        this.zoneOf = zoneAssigner::assign;
    }

    /** 버전 저장 공통 흐름(ItineraryVersions)을 자기 의존성으로 만들어 쓴다 */
    public ItineraryStopEditService(TripRepository tripRepository,
                                    TripPreferenceRepository preferenceRepository,
                                    ItineraryRepository itineraryRepository,
                                    ItineraryStopRepository stopRepository,
                                    AttractionRepository attractionRepository,
                                    RestaurantRepository restaurantRepository,
                                    AccommodationLocator accommodationLocator,
                                    AttractionScorer attractionScorer,
                                    TravelTimeService travelTimeService,
                                    TravelProperties travelProperties,
                                    DayScheduler dayScheduler,
                                    PlaceTypeLabels typeLabels,
                                    GenerationLock lock,
                                    ReasonContextLoader reasonContextLoader,
                                    PlatformTransactionManager transactionManager) {
        this.tripRepository = tripRepository;
        this.preferenceRepository = preferenceRepository;
        this.itineraryRepository = itineraryRepository;
        this.stopRepository = stopRepository;
        this.attractionRepository = attractionRepository;
        this.restaurantRepository = restaurantRepository;
        this.accommodationLocator = accommodationLocator;
        this.attractionScorer = attractionScorer;
        this.travelTimeService = travelTimeService;
        this.travelProperties = travelProperties;
        this.dayScheduler = dayScheduler;
        this.typeLabels = typeLabels;
        this.versions = new ItineraryVersions(itineraryRepository, stopRepository, restaurantRepository, typeLabels,
                reasonContextLoader, lock, transactionManager);
    }

    /** 대중교통 구간의 대강의 경로를 응답에 붙인다 (11-22, 생성자를 늘리지 않으려고 따로 넣는다) */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setTransitGuide(com.example.japantravelplanner.itinerary.transit.TransitGuide transitGuide) {
        versions.useTransit(transitGuide.lookup());
    }

    /** 링크로 찾은 Google 장소 (넣을 때 서버가 확인한 값을 쓴다, 11-29) */
    private com.example.japantravelplanner.place.LinkPlaceCache linkPlaces;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setLinkPlaces(com.example.japantravelplanner.place.LinkPlaceCache linkPlaces) {
        this.linkPlaces = linkPlaces;
    }

    // ===================== 장소 넣기·바꾸기·옮기기 (11-29, 7·8단계 공통) =====================

    /** 장소 찾기·링크에서 고른 곳(관광지·식당·카페·Google 장소)을 그날 position 자리에 넣는다 */
    public ItineraryResponseDto addPlace(Long userId, Long tripId, int dayNumber,
                                         com.example.japantravelplanner.itinerary.dto.PlaceStopRequestDto request) {
        return versions.locked(tripId, () -> {
            Trip trip = TripAccess.owned(tripRepository, userId, tripId);
            Itinerary latest = versions.latest(tripId);
            ItineraryVersions.checkVersion(latest, request.version());
            ItineraryDay day = ItineraryVersions.dayOf(latest, dayNumber);
            int position = request.position() == null ? day.getStops().size() : request.position();
            checkPosition(day, position);
            Context ctx = context(trip, latest, day);
            Picked picked = pick(userId, ctx, request, null);
            List<Slot> slots = inserted(day.getStops().stream().map(Slot::of).toList(), position, picked.slot());
            String note = "DAY" + dayNumber + " " + kindLabel(picked.slot().type()) + " 추가: " + picked.slot().name();
            ItineraryResponseDto response = saveEdited(ctx, slots, note, w -> true, picked.slot().name(), picked.warnings());
            log.info("[Itinerary] 장소 추가 tripId={} 새 버전 {} DAY{} {}번째 {} ({})", tripId, response.version(),
                    dayNumber, position + 1, picked.slot().name(), request.source());
            return response;
        });
    }

    /** 항목을 장소 찾기·링크에서 고른 곳으로 바꾼다 (역할·자리는 그대로) */
    public ItineraryResponseDto replacePlace(Long userId, Long tripId, Long stopId,
                                             com.example.japantravelplanner.itinerary.dto.PlaceStopRequestDto request) {
        return versions.locked(tripId, () -> {
            Trip trip = TripAccess.owned(tripRepository, userId, tripId);
            ItineraryVersions.LatestStop found = versions.latestStop(tripId, stopId);
            ItineraryVersions.checkVersion(found.latest(), request.version());
            ItineraryDay day = found.day();
            ItineraryStop stop = found.stop();
            Context ctx = context(trip, found.latest(), day);
            Picked picked = pick(userId, ctx, request, stop);
            List<Slot> slots = day.getStops().stream().map(s -> s == stop ? picked.slot() : Slot.of(s)).toList();
            if (stop.getRestaurant() != null) trip.excludeRestaurant(stop.getRestaurant().getId());   // 바꾼 식당은 다시 추천하지 않는다
            String note = "DAY" + day.getDayNumber() + " " + kindLabel(stop.getType()) + ": " + stop.placeDisplayName()
                    + " → " + picked.slot().name();
            Predicate<String> keep = w -> !w.startsWith(stop.placeDisplayName() + "은(는)")
                    && !(stop.getPlaceNameKo() != null && w.startsWith(stop.getPlaceNameKo() + "은(는)"));
            ItineraryResponseDto response = saveEdited(ctx, slots, note, keep, picked.slot().name(), picked.warnings());
            log.info("[Itinerary] 장소 바꾸기 tripId={} 새 버전 {} {}", tripId, response.version(), note);
            return response;
        });
    }

    /** 항목을 다른 날(또는 같은 날 다른 자리)로 옮긴다. 두 날 모두 시각을 다시 계산한다 */
    public ItineraryResponseDto moveStop(Long userId, Long tripId, Long stopId, int dayNumber, int position, Integer version) {
        return versions.locked(tripId, () -> {
            Trip trip = TripAccess.owned(tripRepository, userId, tripId);
            ItineraryVersions.LatestStop found = versions.latestStop(tripId, stopId);
            Itinerary latest = found.latest();
            ItineraryVersions.checkVersion(latest, version);
            ItineraryDay from = found.day();
            ItineraryStop stop = found.stop();
            ItineraryDay to = ItineraryVersions.dayOf(latest, dayNumber);
            Slot moving = Slot.of(stop);

            List<Slot> fromSlots = from.getStops().stream().filter(s -> s != stop).map(Slot::of).collect(Collectors.toCollection(ArrayList::new));
            if (from == to) {
                if (position > fromSlots.size()) throw new BadRequestException("옮길 자리가 올바르지 않습니다.");
                fromSlots.add(position, moving);
                Context ctx = context(trip, latest, from);
                String note = "DAY" + from.getDayNumber() + " 순서 변경: " + moving.name();
                return saveEdited(ctx, fromSlots, note, w -> true, null);
            }
            if (fromSlots.isEmpty() && !trip.isManual()) {   // 직접 짜기는 빈 날을 허용한다 (11-29)
                throw new BadRequestException("하루에 일정이 하나는 있어야 해요. 다른 장소를 먼저 넣은 뒤 옮겨 주세요.");
            }
            if (position > to.getStops().size()) throw new BadRequestException("옮길 자리가 올바르지 않습니다.");
            List<Slot> toSlots = inserted(to.getStops().stream().map(Slot::of).toList(), position, moving);

            Context fromCtx = context(trip, latest, from);
            Context toCtx = context(trip, latest, to);
            List<String> warnings = closedWarnings(moving, to.getDate());
            String name = moving.name();
            Map<ItineraryDay, DayEdit> edits = new java.util.LinkedHashMap<>();
            edits.put(from, new DayEdit(fromCtx, fromSlots,
                    w -> !w.startsWith(name + "은(는)"), null, List.of()));
            edits.put(to, new DayEdit(toCtx, toSlots, w -> true, name, warnings));
            String note = "DAY" + from.getDayNumber() + " → DAY" + to.getDayNumber() + " 옮기기: " + name;
            ItineraryResponseDto response = saveEditedDays(fromCtx, edits, note);
            log.info("[Itinerary] 옮기기 tripId={} 새 버전 {} {}", tripId, response.version(), note);
            return response;
        });
    }

    /** 고른 장소 → 자리와 그날 안내 */
    private record Picked(Slot slot, List<String> warnings) {
    }

    /**
     * 요청 → 자리. 우리 데이터는 여행 권역·민감 장소·폐업·이미 넣은 곳을 검사하고, Google 장소는 링크로 찾을 때 검사한 결과를 쓴다.
     * @param replacing 바꾸는 항목 (넣기면 null). 역할(관광지·끼니·카페)이 같아야 한다
     */
    private Picked pick(Long userId, Context ctx, com.example.japantravelplanner.itinerary.dto.PlaceStopRequestDto r,
                        ItineraryStop replacing) {
        String source = r.source().toUpperCase(java.util.Locale.ROOT);
        String kind = r.kind().toUpperCase(java.util.Locale.ROOT);
        StopType type = replacing != null ? replacing.getType() : roleOf(kind, r.stopType());
        checkRole(type, kind);
        List<String> warnings = new ArrayList<>();
        Slot slot;
        if (source.equals(com.example.japantravelplanner.place.PlaceItem.OUR_DATA)) {
            if (r.id() == null) throw new BadRequestException("장소를 골라주세요.");
            if (kind.equals(com.example.japantravelplanner.place.PlaceItem.ATTRACTION)) {
                Attraction a = attractionRepository.findById(r.id()).orElseThrow(() -> new BadRequestException("없는 관광지예요."));
                checkOurPlace(ctx, a.getName(), a.getCity() == null ? null : a.getCity().name(), a.getGoogleMatchStatus() != null && "CLOSED".equals(a.getGoogleMatchStatus().name()));
                boolean used = ctx.latest().getDays().stream().flatMap(d -> d.getStops().stream())
                        .anyMatch(s -> s != replacing && s.getAttraction() != null && Objects.equals(s.getAttraction().getId(), a.getId()));
                if (used) throw new BadRequestException("이미 일정에 있는 관광지예요.");
                slot = Slot.attraction(a, r.stayMinutes() != null ? r.stayMinutes() : stayOf(a, ctx.trip()));
            } else {
                Restaurant rest = restaurantRepository.findById(r.id()).orElseThrow(() -> new BadRequestException("없는 식당이에요."));
                checkOurPlace(ctx, rest.getName(), rest.getCity() == null ? null : rest.getCity().name(), rest.isExcludedByGoogleMatch());
                if (replacing != null && replacing.getRestaurant() != null && Objects.equals(replacing.getRestaurant().getId(), rest.getId())) {
                    throw new BadRequestException("이미 이 식당으로 정해져 있어요.");
                }
                slot = Slot.restaurant(type, rest, r.stayMinutes() != null ? r.stayMinutes() : mealStay(type));
            }
        } else if (source.equals(com.example.japantravelplanner.place.PlaceItem.GOOGLE)) {
            var found = r.placeId() == null || linkPlaces == null ? java.util.Optional.<com.example.japantravelplanner.place.PlaceLinkService.LinkPlace>empty()
                    : linkPlaces.get(userId, r.placeId());
            var link = found.orElseThrow(() -> new BadRequestException("링크 확인 시간이 지났어요. 구글 지도 링크를 다시 붙여 주세요."));
            if (!link.check().allowed()) throw new BadRequestException(String.join(" ", link.check().blocks()));
            warnings.addAll(link.check().warnings().stream().map(w -> link.place().name() + ": " + w).toList());
            var p = link.place();
            GooglePlace place = new GooglePlace(p.placeId(), p.name(), p.nameKo(), p.category(), p.lat(), p.lng(),
                    java.time.LocalDate.now());
            int stay = r.stayMinutes() != null ? r.stayMinutes()
                    : type == StopType.ATTRACTION ? (int) Math.round(60 * ctx.trip().getTravelPace().getStayMultiplier()) : mealStay(type);
            slot = Slot.google(type, place, stay);
        } else {
            throw new BadRequestException("장소 출처가 올바르지 않아요.");
        }
        warnings.addAll(closedWarnings(slot, ctx.day().getDate()));
        return new Picked(slot, warnings);
    }

    /** 우리 데이터 장소: 여행 권역 도시·민감 장소·폐업 */
    private static void checkOurPlace(Context ctx, String name, String city, boolean closed) {
        if (com.example.japantravelplanner.attraction.policy.SensitivePlaces.isExcluded(name)) {
            throw new BadRequestException("추천하지 않는 장소라 일정에 넣을 수 없어요.");
        }
        if (closed) throw new BadRequestException("폐업했거나 찾을 수 없는 곳이에요.");
        if (city == null || !com.example.japantravelplanner.place.PlaceSearchService.cities(ctx.trip()).contains(city)) {
            throw new BadRequestException("여행 권역 밖의 장소예요.");
        }
    }

    /** 그날 휴관·정기 휴일·예약 안내 (넣은 곳만) */
    private static List<String> closedWarnings(Slot slot, java.time.LocalDate date) {
        List<String> warnings = new ArrayList<>();
        if (slot.attraction() != null) {
            Attraction a = slot.attraction();
            String name = a.getNameKo() != null && !a.getNameKo().isBlank() ? a.getNameKo() : a.getName();
            if (com.example.japantravelplanner.itinerary.candidate.SeasonalClosures.closedOn(a, date)) {
                warnings.add(name + "은(는) 이 날 휴관일이에요. 다른 날로 옮기는 걸 추천해요.");
            }
            var info = com.example.japantravelplanner.attraction.info.VisitInfo.of(a);
            if (info != null && com.example.japantravelplanner.attraction.info.VisitInfo.REQUIRED.equals(info.reservationLevel())) {
                warnings.add(name + "은(는) 예약이 필요해요: " + info.reservation());
            }
        }
        if (slot.restaurant() != null && com.example.japantravelplanner.itinerary.meal.RegularHoliday
                .isClosedOn(slot.restaurant().getHoliday(), date)) {
            Restaurant rest = slot.restaurant();
            String name = rest.getNameKo() != null && !rest.getNameKo().isBlank() ? rest.getNameKo() : rest.getName();
            warnings.add(name + "은(는) 이 날이 정기 휴일이에요. 영업하는지 확인해주세요.");
        }
        return warnings;
    }

    /** 고른 종류 → 일정에서의 역할 (식당은 점심·저녁을 정해야 한다) */
    static StopType roleOf(String kind, String stopType) {
        if (stopType != null && !stopType.isBlank()) {
            try {
                return StopType.valueOf(stopType.toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new BadRequestException("역할이 올바르지 않아요 (ATTRACTION·LUNCH·DINNER·CAFE).");
            }
        }
        return switch (kind) {
            case "ATTRACTION" -> StopType.ATTRACTION;
            case "CAFE" -> StopType.CAFE;
            default -> throw new BadRequestException("식당은 점심인지 저녁인지 정해주세요.");
        };
    }

    /** 관광지 자리에는 관광지, 끼니·카페 자리에는 식당·카페 */
    static void checkRole(StopType type, String kind) {
        boolean attractionKind = kind.equals("ATTRACTION");
        if ((type == StopType.ATTRACTION) != attractionKind) {
            throw new BadRequestException(type == StopType.ATTRACTION
                    ? "관광지 자리에는 관광지를 넣어주세요." : "식당·카페 자리에는 식당이나 카페를 넣어주세요.");
        }
    }

    /** 끼니·카페 기본 머무는 시간 */
    static int mealStay(StopType type) {
        return switch (type) {
            case LUNCH -> 60;
            case DINNER -> 90;
            case CAFE -> 40;
            default -> 60;
        };
    }

    private static String kindLabel(StopType type) {
        return switch (type) {
            case ATTRACTION -> "관광지";
            case LUNCH -> "점심";
            case DINNER -> "저녁";
            case CAFE -> "카페";
        };
    }

    // ===================== 대중교통 경로 고르기 =====================

    /**
     * 앞 장소 → 이 항목 구간의 대중교통 경로를 고른다 (11-29, 7·8단계 A).
     * 시각·이동 시간은 그대로라 새 버전을 만들지 않고 지금 버전에 바로 저장한다 (사용자 결정).
     * key 는 지금 응답의 routeOptions 중 하나여야 하고, 비우면 추천으로 되돌린다
     */
    public ItineraryResponseDto chooseTransit(Long userId, Long tripId, Long stopId, String key) {
        return versions.locked(tripId, () -> {
            TripAccess.owned(tripRepository, userId, tripId);
            ItineraryVersions.LatestStop found = versions.latestStop(tripId, stopId);
            ItineraryStop stop = found.stop();
            if (stop.getTravelMode() != com.example.japantravelplanner.itinerary.travel.LegMode.TRANSIT) {
                throw new BadRequestException("이 구간은 대중교통으로 가지 않아서 경로를 고를 수 없어요.");
            }
            String choice = key == null || key.isBlank() ? null : key.trim();
            stop.chooseTransit(choice);
            ItineraryResponseDto response = versions.toResponse(found.latest());
            if (choice != null && !hasOption(response, stopId, choice)) {
                // 트랜잭션이 되돌려 저장하지 않는다
                throw new BadRequestException("고를 수 있는 경로가 아니에요. 일정을 새로 불러온 뒤 다시 골라 주세요.");
            }
            log.info("[Itinerary] 경로 고르기 tripId={} stopId={} {}", tripId, stopId, choice == null ? "추천으로" : choice);
            return response;
        });
    }

    /**
     * 당일치기 날 숙소 ↔ 출발역 구간 경로 고르기 (12-02). kind = DAY_TRIP_GO(숙소 → 역) · DAY_TRIP_BACK(역 → 숙소).
     * 항목 구간 고르기처럼 지금 버전에 바로 저장한다 (새 버전 아님). key 가 비면 추천으로
     */
    public ItineraryResponseDto chooseTransfer(Long userId, Long tripId, int dayNumber, String kind, String key) {
        boolean go;
        // 공항 ↔ 숙소도 (12-05). 공항 → 숙소 는 go 칸, → 공항 은 back 칸에 둔다
        if ("DAY_TRIP_GO".equals(kind) || "AIRPORT_TO_HOTEL".equals(kind)) go = true;
        else if ("DAY_TRIP_BACK".equals(kind) || "HOTEL_TO_AIRPORT".equals(kind)) go = false;
        else throw new BadRequestException("경로를 고를 수 있는 이동이 아니에요. (DAY_TRIP_GO · DAY_TRIP_BACK · AIRPORT_TO_HOTEL · HOTEL_TO_AIRPORT)");
        return versions.locked(tripId, () -> {
            TripAccess.owned(tripRepository, userId, tripId);
            Itinerary latest = versions.latest(tripId);
            ItineraryDay day = ItineraryVersions.dayOf(latest, dayNumber);
            String choice = key == null || key.isBlank() ? null : key.trim();
            day.chooseTransfer(go, choice);
            ItineraryResponseDto response = versions.toResponse(latest);
            boolean known = response.days().stream().filter(d -> d.dayNumber() == dayNumber)
                    .flatMap(d -> d.transfers().stream()).filter(t -> kind.equals(t.kind()))
                    .anyMatch(t -> choice == null || t.routeOptions().stream().anyMatch(o -> o.key().equals(choice)));
            if (!known) {
                // 트랜잭션이 되돌려 저장하지 않는다
                throw new BadRequestException(choice == null ? "이 날에는 그 이동이 없어요."
                        : "고를 수 있는 경로가 아니에요. 일정을 새로 불러온 뒤 다시 골라 주세요.");
            }
            log.info("[Itinerary] 당일치기 경로 고르기 tripId={} DAY{} {} {}", tripId, dayNumber, kind, choice == null ? "추천으로" : choice);
            return response;
        });
    }

    /** 응답의 그 항목 이동에 이 경로 후보가 있는지 */
    static boolean hasOption(ItineraryResponseDto response, Long stopId, String key) {
        return response.days().stream().flatMap(d -> d.stops().stream())
                .filter(s -> stopId.equals(s.id()) && s.travel() != null)
                .anyMatch(s -> s.travel().routeOptions().stream().anyMatch(o -> o.key().equals(key)));
    }

    // ===================== 삭제 =====================

    /** 항목 하나(관광지·점심·저녁)를 지운다. 그날에 항목이 하나뿐이면 지울 수 없다 */
    public ItineraryResponseDto deleteStop(Long userId, Long tripId, Long stopId) {
        return versions.locked(tripId, () -> doDelete(userId, tripId, stopId));
    }

    /** 항목 빼기 → 새 버전 (그날 마지막 항목은 뺄 수 없다) */
    private ItineraryResponseDto doDelete(Long userId, Long tripId, Long stopId) {
        Trip trip = TripAccess.owned(tripRepository, userId, tripId);
        ItineraryVersions.LatestStop found = versions.latestStop(tripId, stopId);
        Itinerary latest = found.latest();
        ItineraryDay day = found.day();
        ItineraryStop stop = found.stop();
        if (day.getStops().size() <= 1 && !trip.isManual()) {   // 직접 짜기는 빈 날을 허용한다 (11-29)
            throw new BadRequestException("하루에 일정이 하나는 있어야 해요. 다른 장소로 바꾸거나 새 장소를 넣은 뒤 지워주세요.");
        }

        List<Slot> slots = day.getStops().stream().filter(s -> s != stop).map(Slot::of).toList();
        String note = "DAY" + day.getDayNumber() + " " + kindOf(stop) + " 삭제: " + nameOf(stop);
        // 지운 식당의 정기 휴일 안내는 더 이상 맞지 않으므로 함께 지운다
        Predicate<String> keepWarning = stop.getRestaurant() == null
                ? w -> true
                : w -> !w.startsWith(stop.getRestaurant().getName() + "은(는)");

        ItineraryResponseDto response = saveEdited(context(trip, latest, day), slots, note, keepWarning, null);
        log.info("[Itinerary] 항목 삭제 tripId={} 새 버전 {} DAY{} {}", tripId, response.version(),
                day.getDayNumber(), nameOf(stop));
        return response;
    }

    // ===================== 머무는 시간·동선 정리 (직접 짜기, 11-29) =====================

    /** 항목 머무는 시간 바꾸기 (10~600분) → 그날 시각 다시 계산, 새 버전 */
    public ItineraryResponseDto setStay(Long userId, Long tripId, Long stopId, int minutes, Integer version) {
        if (minutes < 10 || minutes > 600) throw new BadRequestException("머무는 시간은 10분에서 600분 사이로 정해 주세요.");
        return versions.locked(tripId, () -> {
            Trip trip = TripAccess.owned(tripRepository, userId, tripId);
            ItineraryVersions.LatestStop found = versions.latestStop(tripId, stopId);
            ItineraryVersions.checkVersion(found.latest(), version);
            List<Slot> slots = found.day().getStops().stream()
                    .map(st -> st == found.stop() ? Slot.of(st).withStay(minutes) : Slot.of(st)).toList();
            String note = "DAY" + found.day().getDayNumber() + " 머무는 시간: " + nameOf(found.stop()) + " " + minutes + "분";
            return saveEdited(context(trip, found.latest(), found.day()), slots, note, w -> true, null);
        });
    }

    /** 출발 시각으로 받을 수 있는 가장 이른 시각 */
    static final java.time.LocalTime EARLIEST_START = java.time.LocalTime.of(6, 0);

    /**
     * 그날 출발 시각 바꾸기 (12-05, 채팅 "그날 다시 짜기") → 그날 시각 다시 계산, 새 버전. 항목은 그대로.
     * 첫날은 도착 시각에 맞춘 시간보다 앞당길 수 없다. 직접 짜기 여행은 그날 장소로 시간대를 정하므로 받지 않는다
     */
    public ItineraryResponseDto setDayStart(Long userId, Long tripId, int dayNumber, java.time.LocalTime start, Integer version) {
        return versions.locked(tripId, () -> {
            Trip trip = TripAccess.owned(tripRepository, userId, tripId);
            if (trip.isManual()) throw new BadRequestException("직접 짜는 여행은 출발 시각을 따로 정하지 않아요. 첫 장소를 넣으면 그에 맞춰 계산해요.");
            Itinerary latest = versions.latest(tripId);
            ItineraryVersions.checkVersion(latest, version);
            ItineraryDay day = ItineraryVersions.dayOf(latest, dayNumber);
            if (day.getWindowStart() == null || day.getWindowEnd() == null) {
                throw new BadRequestException("이 날은 일정을 넣을 수 없는 날이에요.");
            }
            if (start.isBefore(EARLIEST_START) || !start.isBefore(day.getWindowEnd().minusHours(1))) {
                throw new BadRequestException("출발 시각은 6시부터 그날 끝나기 1시간 전까지로 정해 주세요.");
            }
            if (dayNumber == 1 && start.isBefore(day.getWindowStart())) {
                throw new BadRequestException("첫날은 도착 시각에 맞춘 " + day.getWindowStart() + "보다 일찍 시작할 수 없어요.");
            }
            Context ctx = context(trip, latest, day);
            List<Slot> slots = day.getStops().stream().map(Slot::of).toList();
            Map<ItineraryDay, DayEdit> edits = new java.util.LinkedHashMap<>();
            edits.put(day, new DayEdit(ctx, slots, w -> true, null, List.of(), start, null, null));
            return saveEditedDays(ctx, edits, "DAY" + dayNumber + " 출발 시각: " + start);
        });
    }

    /** 짐 맡긴 곳 (12-05) */
    private record Luggage(String name, double lat, double lng, Integer airportMinutes) {
    }

    /**
     * 짐을 숙소가 아닌 곳에 맡기기 (12-05, "산노미야역 코인로커에 짐 맡기고 거기서 공항으로"). 마지막 날 + 비행기 출발 정보가 있으면
     * 그곳 → 공항 이동을 계산해서 관광을 끝낼 시각을 다시 정하고 공항 단계 문구를 바꾼다. 다른 날은 그날 안내 한 줄만
     */
    public ItineraryResponseDto setLuggage(Long userId, Long tripId, int dayNumber, String name, double lat, double lng,
                                           Integer version) {
        String n = name == null ? "" : name.strip();
        if (n.isEmpty()) throw new BadRequestException("짐 맡길 곳을 알려주세요.");
        String label = n.length() > 60 ? n.substring(0, 60) : n;
        return versions.locked(tripId, () -> {
            Trip trip = TripAccess.owned(tripRepository, userId, tripId);
            Itinerary latest = versions.latest(tripId);
            ItineraryVersions.checkVersion(latest, version);
            ItineraryDay day = ItineraryVersions.dayOf(latest, dayNumber);
            Context ctx = context(trip, latest, day);
            List<Slot> slots = day.getStops().stream().map(Slot::of).toList();
            int lastDay = latest.getDays().stream().mapToInt(ItineraryDay::getDayNumber).max().orElse(dayNumber);
            var airport = trip.departureAirportInfo();
            Map<ItineraryDay, DayEdit> edits = new java.util.LinkedHashMap<>();
            if (dayNumber != lastDay || airport.isEmpty() || day.getWindowEnd() == null) {
                edits.put(day, new DayEdit(ctx, slots, w -> true, null, List.of("짐: " + label + "에 맡기기")));
                return saveEditedDays(ctx, edits, "DAY" + dayNumber + " 짐: " + label);
            }
            TravelPoint from = new TravelPoint(label, lat, lng);
            TravelPoint to = new TravelPoint(airport.get().label(), airport.get().lat(), airport.get().lng());
            int minutes = Math.max(10, travelTimeService.buildMatrix(List.of(from, to), ctx.options().mode(),
                    ctx.options().walkThresholdMinutes()).get(0, 1).minutes());
            Integer endMinutes = com.example.japantravelplanner.itinerary.planner.AirportPlan.lastDayEndFromLuggage(trip, minutes);
            java.time.LocalTime end = endMinutes == null || endMinutes <= 0 ? null
                    : java.time.LocalTime.of(Math.min(23, endMinutes / 60), endMinutes % 60);
            if (end != null && day.getWindowStart() != null && !end.isAfter(day.getWindowStart())) end = null;
            edits.put(day, new DayEdit(ctx, slots, w -> true, null, List.of(), null, end,
                    new Luggage(label, lat, lng, minutes)));
            return saveEditedDays(ctx, edits, "DAY" + dayNumber + " 짐: " + label + " (공항까지 " + minutes + "분)");
        });
    }

    /**
     * 그날이 끝 시각을 넘기면 뒤쪽 관광지부터 뺀다 (12-05, 채팅 "그날 다시 짜기"로 넣은 곳이 시간을 넘길 때).
     * keepAttractionIds(사용자가 말한 곳)는 빼지 않는다. 넘기지 않으면 바꾸지 않는다 (예외: 400 "이미 시간 안에 들어와요")
     */
    public ItineraryResponseDto trimOverflow(Long userId, Long tripId, int dayNumber, java.util.Set<Long> keepAttractionIds,
                                             Integer version) {
        return versions.locked(tripId, () -> {
            Trip trip = TripAccess.owned(tripRepository, userId, tripId);
            Itinerary latest = versions.latest(tripId);
            ItineraryVersions.checkVersion(latest, version);
            ItineraryDay day = ItineraryVersions.dayOf(latest, dayNumber);
            Context ctx = context(trip, latest, day);
            List<Slot> slots = new ArrayList<>(day.getStops().stream().map(Slot::of).toList());
            List<String> removed = new ArrayList<>();
            while (overflows(retime(ctx, slots))) {
                int drop = -1;
                for (int i = slots.size() - 1; i >= 0; i--) {
                    Slot sl = slots.get(i);
                    if (sl.type() == StopType.ATTRACTION && (sl.attraction() == null || !keepAttractionIds.contains(sl.attraction().getId()))) {
                        drop = i;
                        break;
                    }
                }
                if (drop < 0) break;
                removed.add(slots.remove(drop).name());
            }
            if (removed.isEmpty()) throw new BadRequestException("이미 시간 안에 들어와요.");
            return saveEdited(ctx, slots, "DAY" + dayNumber + " 시간이 모자라 뺌: " + String.join(", ", removed), w -> true, null);
        });
    }

    private static boolean overflows(Retimed retimed) {
        return retimed.warnings().stream().anyMatch(w -> w.startsWith("일정이 ") && w.contains("넘겨 끝나요"));
    }

    static final int NOTE_MAX = 100;

    /** 그날 안내 한 줄 더하기 (12-05: "산노미야역 코인로커에 짐 맡기기" 같은 사용자 계획). 항목·시각은 그대로, 새 버전 */
    public ItineraryResponseDto addNote(Long userId, Long tripId, int dayNumber, String note, Integer version) {
        String n = note == null ? "" : note.strip();
        if (n.isEmpty()) throw new BadRequestException("안내 내용이 비어 있어요.");
        String text = n.length() > NOTE_MAX ? n.substring(0, NOTE_MAX) : n;
        return versions.locked(tripId, () -> {
            Trip trip = TripAccess.owned(tripRepository, userId, tripId);
            Itinerary latest = versions.latest(tripId);
            ItineraryVersions.checkVersion(latest, version);
            ItineraryDay day = ItineraryVersions.dayOf(latest, dayNumber);
            List<Slot> slots = day.getStops().stream().map(Slot::of).toList();
            return saveEdited(context(trip, latest, day), slots, "DAY" + dayNumber + " 안내: " + text, w -> true, null,
                    List.of(text));
        });
    }

    /** 그날 출발 지점 (숙소, 당일치기 날은 그 도시 역). 채팅에서 "근처" 기준을 정할 때 (12-05) */
    public TravelPoint dayStartPoint(Long userId, Long tripId, int dayNumber) {
        return versions.read(() -> {
            Trip trip = TripAccess.owned(tripRepository, userId, tripId);
            Itinerary latest = versions.latest(tripId);
            return context(trip, latest, ItineraryVersions.dayOf(latest, dayNumber)).hotel();
        });
    }

    static final int TITLE_MAX = 30;

    /** 날 제목 바꾸기 (11-30). 비우면 지역 이름으로 되돌린다. 항목·시각은 그대로, 새 버전 */
    public ItineraryResponseDto renameDay(Long userId, Long tripId, int dayNumber, String title, Integer version) {
        String t = title == null || title.isBlank() ? null : title.strip();
        if (t != null && t.length() > TITLE_MAX) throw new BadRequestException("제목은 " + TITLE_MAX + "자까지예요.");
        return versions.locked(tripId, () -> {
            Trip trip = TripAccess.owned(tripRepository, userId, tripId);
            Itinerary latest = versions.latest(tripId);
            ItineraryVersions.checkVersion(latest, version);
            ItineraryDay target = ItineraryVersions.dayOf(latest, dayNumber);
            if (Objects.equals(target.getTitle(), t)) throw new BadRequestException("이미 그 제목이에요.");
            Itinerary next = ItineraryVersions.next(trip, latest, ItinerarySource.EDITED,
                    "DAY" + dayNumber + " 제목: " + (t == null ? "지역 이름으로" : t));
            for (ItineraryDay d : latest.getDays()) {
                ItineraryDay copy = DayCopies.copyDay(d, Map.of());
                if (d.getDayNumber() == dayNumber) copy.rename(t);
                next.addDay(copy);
            }
            versions.save(next);
            trip.markEdited();
            return versions.toResponse(next);
        });
    }

    /**
     * 동선 정리: 식당·카페 자리는 그대로 두고, 그 사이 관광지 순서만 가장 짧게 (직선 거리, 7곳까지 모든 순서, 넘으면 가까운 곳부터).
     * 바뀐 것이 없으면 400
     */
    public ItineraryResponseDto optimize(Long userId, Long tripId, int dayNumber, Integer version) {
        return versions.locked(tripId, () -> {
            Trip trip = TripAccess.owned(tripRepository, userId, tripId);
            Itinerary latest = versions.latest(tripId);
            ItineraryVersions.checkVersion(latest, version);
            ItineraryDay day = ItineraryVersions.dayOf(latest, dayNumber);
            Context ctx = context(trip, latest, day);
            List<Slot> current = day.getStops().stream()
                    .sorted(java.util.Comparator.comparingInt(ItineraryStop::getStopOrder)).map(Slot::of).toList();
            List<Slot> ordered = shortestOrder(current, ctx.hotel());
            if (ordered.equals(current)) throw new BadRequestException("이미 가장 짧은 순서예요.");
            return saveEdited(ctx, ordered, "DAY" + dayNumber + " 동선 정리", w -> true, null);
        });
    }

    /** 식당·카페는 제자리, 그 사이 관광지 구간마다 가장 짧은 순서 */
    static <T> List<T> shortestOrder(List<T> slots, TravelPoint start, java.util.function.Predicate<T> fixed,
                                     java.util.function.Function<T, TravelPoint> point) {
        List<T> result = new ArrayList<>();
        TravelPoint from = start;
        List<T> segment = new ArrayList<>();
        for (T slot : slots) {
            if (!fixed.test(slot)) {
                segment.add(slot);
                continue;
            }
            result.addAll(bestSegment(segment, from, point.apply(slot), point));
            result.add(slot);
            from = point.apply(slot);
            segment = new ArrayList<>();
        }
        result.addAll(bestSegment(segment, from, null, point));
        return result;
    }

    private List<Slot> shortestOrder(List<Slot> slots, TravelPoint start) {
        return shortestOrder(slots, start, s -> s.type() != StopType.ATTRACTION, ItineraryStopEditService::pointOf);
    }

    /** 구간 하나: 앞 지점에서 시작해(끝 지점이 있으면 거기로) 가장 짧은 순서 */
    private static <T> List<T> bestSegment(List<T> items, TravelPoint from, TravelPoint to,
                                           java.util.function.Function<T, TravelPoint> point) {
        if (items.size() <= 1) return items;
        if (items.size() <= 7) {
            List<T> best = null;
            double bestCost = Double.MAX_VALUE;
            for (List<T> perm : permutations(items)) {
                double cost = 0;
                TravelPoint at = from;
                for (T t : perm) {
                    cost += distance(at, point.apply(t));
                    at = point.apply(t);
                }
                if (to != null) cost += distance(at, to);
                if (cost < bestCost - 1e-6) {
                    bestCost = cost;
                    best = perm;
                }
            }
            return best;
        }
        List<T> left = new ArrayList<>(items);
        List<T> result = new ArrayList<>();
        TravelPoint at = from;
        while (!left.isEmpty()) {
            TravelPoint here = at;
            T next = left.stream().min(java.util.Comparator.comparingDouble(t -> distance(here, point.apply(t)))).orElseThrow();
            result.add(next);
            left.remove(next);
            at = point.apply(next);
        }
        return result;
    }

    private static double distance(TravelPoint a, TravelPoint b) {
        if (a == null || b == null) return 0;
        return com.example.japantravelplanner.global.util.GeoUtils.distanceMeters(a.lat(), a.lng(), b.lat(), b.lng());
    }

    private static <T> List<List<T>> permutations(List<T> items) {
        if (items.size() <= 1) return List.of(new ArrayList<>(items));
        List<List<T>> result = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            List<T> rest = new ArrayList<>(items);
            T head = rest.remove(i);
            for (List<T> p : permutations(rest)) {
                List<T> withHead = new ArrayList<>();
                withHead.add(head);
                withHead.addAll(p);
                result.add(withHead);
            }
        }
        return result;
    }

    // ===================== 순서 변경 =====================

    /** 같은 날 안에서 항목 순서를 바꾼다. stopIds는 그날의 모든 항목 id를 원하는 순서대로 */
    public ItineraryResponseDto reorder(Long userId, Long tripId, int dayNumber, List<Long> stopIds, Integer version) {
        return versions.locked(tripId, () -> doReorder(userId, tripId, dayNumber, stopIds, version));
    }

    /** 같은 날 순서 바꾸기 → 새 버전 (그날 항목을 빠짐없이 한 번씩 보내야 한다) */
    private ItineraryResponseDto doReorder(Long userId, Long tripId, int dayNumber, List<Long> stopIds, Integer version) {
        Trip trip = TripAccess.owned(tripRepository, userId, tripId);
        Itinerary latest = versions.latest(tripId);
        ItineraryVersions.checkVersion(latest, version);
        ItineraryDay day = ItineraryVersions.dayOf(latest, dayNumber);

        List<ItineraryStop> current = day.getStops();
        Map<Long, ItineraryStop> byId = current.stream()
                .collect(Collectors.toMap(ItineraryStop::getId, Function.identity()));
        boolean sameSet = stopIds.size() == current.size()
                && new HashSet<>(stopIds).size() == stopIds.size()
                && byId.keySet().containsAll(stopIds);
        if (!sameSet) {
            if (stopIds.stream().anyMatch(id -> !byId.containsKey(id) && versions.isInOldVersion(tripId, latest, id))) {
                throw new ConflictException("일정이 바뀌었어요. 화면을 새로고침해주세요.");
            }
            throw new BadRequestException("이 날의 항목을 빠짐없이 한 번씩 보내주세요.");
        }
        if (current.stream().map(ItineraryStop::getId).toList().equals(stopIds)) {
            throw new BadRequestException("이미 이 순서예요.");
        }

        List<Slot> slots = stopIds.stream().map(byId::get).map(Slot::of).toList();
        String note = "DAY" + dayNumber + " 순서 변경";
        ItineraryResponseDto response = saveEdited(context(trip, latest, day), slots, note, w -> true, null);
        log.info("[Itinerary] 순서 변경 tripId={} 새 버전 {} DAY{} {}", tripId, response.version(), dayNumber,
                slots.stream().map(Slot::name).toList());
        return response;
    }

    // ===================== 관광지 추가 =====================

    /** position 자리에 넣을 수 있는 관광지 후보 (교체 후보와 같은 기준) */
    public AddAttractionCandidatesResponseDto addCandidates(Long userId, Long tripId, int dayNumber, int position) {
        return addCandidates(userId, tripId, dayNumber, position, null);
    }

    /** named 가 있으면 그날 도시 전체에서 이름이 맞는 관광지만 (12-04, 관광지 교체의 같은 이름 메서드와 같다) */
    public AddAttractionCandidatesResponseDto addCandidates(Long userId, Long tripId, int dayNumber, int position,
                                                            java.util.function.Predicate<Attraction> named) {
        return versions.read(() -> {
            Trip trip = TripAccess.owned(tripRepository, userId, tripId);
            Itinerary latest = versions.latest(tripId);
            ItineraryDay day = ItineraryVersions.dayOf(latest, dayNumber);
            checkPosition(day, position);
            Context ctx = context(trip, latest, day);

            List<ScoredAttraction> near = findCandidates(ctx, anchor(ctx, position));
            List<ScoredAttraction> found = named != null
                    ? eligible(ctx).stream().filter(c -> named.test(c.attraction()))
                        .limit(ItineraryAttractionEditService.NAMED_LIMIT).toList()
                    : ItineraryAttractionEditService.browse(near, eligible(ctx),
                        CANDIDATE_LIMIT, ItineraryAttractionEditService.BROWSE_LIMIT);
            boolean broadened = near.stream().limit(CANDIDATE_LIMIT).anyMatch(c -> c.zone() != day.getZone());
            List<Slot> currentSlots = day.getStops().stream().map(Slot::of).toList();
            int baselineEnd = lastDepartureMinutes(retime(ctx, currentSlots), day.getWindowStart());

            // 앞 장소(맨 앞이면 숙소)에서 각 후보까지의 이동 (이동 시간 표는 한 번만 만든다)
            TravelPoint previous = position > 0 ? pointOf(currentSlots.get(position - 1)) : ctx.hotel();
            List<TravelPoint> points = new ArrayList<>();
            points.add(previous);
            found.forEach(c -> points.add(TravelPoint.of(c.attraction())));
            TravelMatrix matrix = travelTimeService.buildMatrix(points,
                    ctx.options().mode(), ctx.options().walkThresholdMinutes());

            List<CandidateDto> candidates = new ArrayList<>();
            for (int i = 0; i < found.size(); i++) {
                Attraction a = found.get(i).attraction();
                int stay = stayOf(a, trip);
                Retimed retimed = retime(ctx, inserted(currentSlots, position, Slot.attraction(a, stay)));
                TravelLeg leg = matrix.get(0, i + 1);
                candidates.add(new CandidateDto(a.getId(), a.getName(), typeLabels.toVisibleLabels(a.typesOrKind()),
                        a.getRating(), a.getReviewCnt(), a.getAddress(), a.getWard(), a.getPlaceId(),
                        GeoUtils.lat(a.getLocation()), GeoUtils.lng(a.getLocation()), stay,
                        new ItineraryResponseDto.TravelDto(leg.mode(), leg.minutes(), leg.distanceMeters(), leg.estimated()),
                        lastDepartureMinutes(retimed, day.getWindowStart()) - baselineEnd, retimed.warnings().isEmpty(),
                        found.get(i).zone() == day.getZone(), a.getNameKo(),
                    a.isMustSee(), ItineraryResponseDto.PhotoDto.of(a.getPhoto())));
            }
            return new AddAttractionCandidatesResponseDto(dayNumber, position, broadened, candidates);
        });
    }

    /** position 자리에 관광지를 넣는다 (후보 목록에 있는 관광지만) */
    public ItineraryResponseDto addAttraction(Long userId, Long tripId, int dayNumber, Long attractionId,
                                              int position, Integer version) {
        return versions.locked(tripId, () -> doAdd(userId, tripId, dayNumber, attractionId, position, version));
    }

    /** 관광지 끼워 넣기 → 새 버전 (추가 후보에 있는 곳만) */
    private ItineraryResponseDto doAdd(Long userId, Long tripId, int dayNumber, Long attractionId,
                                       int position, Integer version) {
        Trip trip = TripAccess.owned(tripRepository, userId, tripId);
        Itinerary latest = versions.latest(tripId);
        ItineraryVersions.checkVersion(latest, version);
        ItineraryDay day = ItineraryVersions.dayOf(latest, dayNumber);
        checkPosition(day, position);
        Context ctx = context(trip, latest, day);

        Attraction added = eligible(ctx).stream()   // 목록에 보이는 먼 곳도 고를 수 있게 그날 도시 전체 (12-02)
                .map(ScoredAttraction::attraction)
                .filter(a -> Objects.equals(a.getId(), attractionId))
                .findFirst()
                .orElseThrow(() -> new BadRequestException("이 자리에 넣을 수 없는 관광지예요. 후보 목록에서 골라주세요."));

        List<Slot> slots = inserted(day.getStops().stream().map(Slot::of).toList(), position,
                Slot.attraction(added, stayOf(added, trip)));
        String note = "DAY" + dayNumber + " 관광지 추가: " + added.getName();
        ItineraryResponseDto response = saveEdited(ctx, slots, note, w -> true, added.getName());
        log.info("[Itinerary] 관광지 추가 tripId={} 새 버전 {} DAY{} {}번째 자리에 {}", tripId, response.version(),
                dayNumber, position + 1, added.getName());
        return response;
    }

    /** 자리 목록의 position 에 하나 끼운 새 목록 */
    private static List<Slot> inserted(List<Slot> slots, int position, Slot slot) {
        List<Slot> result = new ArrayList<>(slots);
        result.add(position, slot);
        return result;
    }

    /**
     * 일정에 아직 안 쓴 관광지 (같은 지역이 먼저, 각각 점수 높은 순).
     * 같은 지역 후보가 적으면(3곳 미만) 넣을 자리 근처(앞 장소, 맨 앞이면 첫 장소) 3km 안의 다른 지역 관광지도 넣는다.
     * 기준 숫자는 관광지 교체와 같은 값을 쓴다.
     */
    private List<ScoredAttraction> findCandidates(Context ctx, TravelPoint anchor) {
        List<ScoredAttraction> eligible = eligible(ctx);
        List<ScoredAttraction> sameZone = eligible.stream()
                .filter(c -> c.zone() == ctx.day().getZone())
                .toList();
        if (sameZone.size() >= ItineraryAttractionEditService.MIN_SAME_ZONE_CANDIDATES) {
            return sameZone;
        }
        List<ScoredAttraction> result = new ArrayList<>(sameZone);
        eligible.stream()
                .filter(c -> c.zone() != ctx.day().getZone())
                .filter(c -> GeoUtils.distanceMeters(anchor.lat(), anchor.lng(), c.lat(), c.lng())
                        <= ItineraryAttractionEditService.NEARBY_METERS)
                .forEach(result::add);
        return result;
    }

    /** 그날 도시에서 일정에 아직 안 쓴, 그날 열린 관광지 (점수 순) */
    private List<ScoredAttraction> eligible(Context ctx) {
        Set<Long> used = ctx.latest().getDays().stream()
                .flatMap(d -> d.getStops().stream())
                .filter(s -> s.getAttraction() != null)
                .map(s -> s.getAttraction().getId())
                .collect(Collectors.toSet());
        return attractionScorer
                .score(attractionRepository.findAll(), ItineraryPlanner.interestsOf(ctx.trip()), java.util.Set.of(),
                        ctx.day().getZone().getCity(), ctx.trip().tasteOrNone())   // 그날 도시 (당일치기 날은 그 도시)
                .stream()
                .filter(c -> !used.contains(c.attraction().getId()))
                .filter(c -> !com.example.japantravelplanner.itinerary.candidate.SeasonalClosures
                        .closedOn(c.attraction(), ctx.day().getDate()))   // 그날 닫는 곳 (11-22)
                .sorted(Comparator.comparingDouble(ScoredAttraction::score).reversed())
                .toList();
    }

    /** 다른 지역 후보를 찾을 기준점: 넣을 자리 앞 장소, 맨 앞이면 그날 첫 장소 */
    private static TravelPoint anchor(Context ctx, int position) {
        List<ItineraryStop> stops = ctx.day().getStops();
        if (position > 0) {
            return pointOf(Slot.of(stops.get(position - 1)));
        }
        return stops.isEmpty() ? ctx.hotel() : pointOf(Slot.of(stops.get(0)));
    }

    // ===================== 새 버전 만들기 =====================

    /**
     * 바뀐 날을 slots 순서대로 다시 계산하고, 나머지 날은 그대로 복사해서 새 버전으로 저장한다.
     * @param keepWarning 그날의 기존 안내 중 남길 것 (시간 안내는 항상 새로 계산한다)
     * @param addedName   새로 넣은 관광지 이름. "시간이 부족해서 뺀 곳"에 있으면 지운다
     */
    private ItineraryResponseDto saveEdited(Context ctx, List<Slot> slots, String note,
                                            Predicate<String> keepWarning, String addedName) {
        return saveEdited(ctx, slots, note, keepWarning, addedName, List.of());
    }

    /** @param extraWarnings 그날 안내에 더할 것 (넣은 곳의 휴무·예약·먼 곳, 11-29) */
    private ItineraryResponseDto saveEdited(Context ctx, List<Slot> slots, String note,
                                            Predicate<String> keepWarning, String addedName, List<String> extraWarnings) {
        Map<ItineraryDay, DayEdit> edits = new java.util.LinkedHashMap<>();
        edits.put(ctx.day(), new DayEdit(ctx, slots, keepWarning, addedName, extraWarnings));
        return saveEditedDays(ctx, edits, note);
    }

    /** 바뀐 날 하나 (옮기기는 두 날) */
    private record DayEdit(Context ctx, List<Slot> slots, Predicate<String> keepWarning, String addedName,
                           List<String> extraWarnings, java.time.LocalTime start, java.time.LocalTime end, Luggage luggage) {
        DayEdit(Context ctx, List<Slot> slots, Predicate<String> keepWarning, String addedName, List<String> extraWarnings) {
            this(ctx, slots, keepWarning, addedName, extraWarnings, null, null, null);
        }
    }

    /** 바뀐 날들을 각각 slots 순서대로 다시 계산하고, 나머지 날은 그대로 복사해서 새 버전으로 저장한다 */
    private ItineraryResponseDto saveEditedDays(Context base, Map<ItineraryDay, DayEdit> edits, String note) {
        // "같은 음식" 표시는 바뀐 날 모두를 반영해서 한 번에 (같은 IdentityHashMap 열쇠: 자리)
        Map<ItineraryDay, List<?>> editedKeys = new java.util.IdentityHashMap<>();
        edits.forEach((day, edit) -> editedKeys.put(day, edit.slots()));
        Map<Object, Boolean> repeated = DayCopies.genreRepeatedFlags(base.latest(), editedKeys,
                key -> key instanceof Slot slot ? slot.restaurant() : ((ItineraryStop) key).getRestaurant());
        Itinerary latest = base.latest();
        Itinerary next = ItineraryVersions.next(base.trip(), latest, ItinerarySource.EDITED, note);
        for (ItineraryDay d : latest.getDays()) {
            DayEdit edit = edits.get(d);
            if (edit == null) {
                next.addDay(DayCopies.copyDay(d, repeated));
                continue;
            }
            // 직접 짜기: 그날 장소로 지역·당일치기·시간대를 다시 정한다 (11-29)
            ManualDays.Frame frame = base.trip().isManual() ? manualFrame(edit.ctx(), edit.slots()) : null;
            Retimed retimed = frame != null
                    ? dayScheduler.retime(items(edit.slots()), frame.window().start(), frame.window().end(),
                    frame.start(), edit.ctx().options())
                    : edit.start() != null || edit.end() != null   // 출발·끝 시각을 바꾼 날 (12-05)
                    ? dayScheduler.retime(items(edit.slots()), edit.start() != null ? edit.start() : d.getWindowStart(),
                    edit.end() != null ? edit.end() : d.getWindowEnd(), edit.ctx().hotel(), edit.ctx().options())
                    : retime(edit.ctx(), edit.slots());
            List<String> warnings = d.getWarnings().stream()
                    .filter(w -> !DayCopies.isTimeWarning(w) && edit.keepWarning().test(w))
                    .filter(w -> frame == null || !ManualDays.isManualNote(w))
                    .collect(Collectors.toCollection(ArrayList::new));
            if (frame != null) warnings.addAll(0, frame.notes());
            // 테마파크를 뺐으면 "이날은 이곳만" 안내도 뺀다 (12-05)
            if (edit.slots().stream().noneMatch(sl -> sl.attraction() != null
                    && com.example.japantravelplanner.itinerary.candidate.FullDayParks.isFullDay(sl.attraction()))) {
                warnings.remove(com.example.japantravelplanner.itinerary.candidate.FullDayParks.NOTE);
            }
            warnings.addAll(retimed.warnings());
            edit.extraWarnings().stream().filter(w -> !warnings.contains(w)).forEach(warnings::add);
            List<DroppedPlace> dropped = d.getDropped().stream()
                    .filter(x -> edit.addedName() == null || !Objects.equals(x.getName(), edit.addedName()))
                    .collect(Collectors.toCollection(ArrayList::new));
            ItineraryDay edited = editedDay(d, edit.slots(), retimed, warnings, dropped, repeated, frame);
            if (frame == null) {
                edited.changeWindowStart(edit.start());
                edited.changeWindowEnd(edit.end());
            }
            if (edit.luggage() != null) {
                edited.keepLuggageAt(edit.luggage().name(), edit.luggage().lat(), edit.luggage().lng(), edit.luggage().airportMinutes());
            }
            next.addDay(edited);
        }

        versions.save(next);
        base.trip().markEdited();
        return versions.toResponse(next);
    }

    /** 바뀐 날: slots 순서대로, 다시 계산한 시각으로. 장소·순서가 달라졌으니 AI 설명은 비운다 */
    private static ItineraryDay editedDay(ItineraryDay day, List<Slot> slots, Retimed retimed, List<String> warnings,
                                          List<DroppedPlace> dropped, Map<Object, Boolean> repeated, ManualDays.Frame frame) {
        ItineraryDay copy = frame == null ? DayCopies.emptyCopy(day, null, dropped, warnings)
                : ItineraryDay.create(day.getDayNumber(), day.getDate(), frame.zone(), frame.window().start(),
                frame.window().end(), null, dropped, warnings);
        if (frame != null) {
            copy.rename(day.getTitle());
            copy.chooseTransfer(true, day.getGoTransitChoice());
            copy.chooseTransfer(false, day.getBackTransitChoice());
            copy.keepLuggageAt(day.getLuggageName(), day.getLuggageLat(), day.getLuggageLng(), day.getLuggageAirportMinutes());
        }
        for (int i = 0; i < slots.size(); i++) {
            Slot slot = slots.get(i);
            ItineraryStop source = slot.source();
            copy.addStop(DayCopies.timed(ItineraryStop.builder(), retimed.stops().get(i))
                    .stopOrder(i + 1)
                    .type(slot.type())
                    .attraction(slot.attraction())
                    .restaurant(slot.restaurant())
                    .stayMinutes(slot.stayMinutes())
                    .budgetRelaxed(source != null && source.isBudgetRelaxed())
                    .genreRepeated(repeated.getOrDefault(slot, false))
                    .alternativeRestaurantIds(source == null ? new ArrayList<>() : source.getAlternativeRestaurantIds())
                    .transitChoice(source == null ? null : source.getTransitChoice())
                    .placeId(slot.google() == null ? null : slot.google().placeId())
                    .placeName(slot.google() == null ? null : slot.google().name())
                    .placeNameKo(slot.google() == null ? null : slot.google().nameKo())
                    .placeCategory(slot.google() == null ? null : slot.google().category())
                    .placeLat(slot.google() == null ? null : slot.google().lat())
                    .placeLng(slot.google() == null ? null : slot.google().lng())
                    .placeCachedAt(slot.google() == null ? null : slot.google().cachedAt())
                    .build());
        }
        return copy;
    }

    /** 바뀐 순서로 그날 시각을 다시 계산한다 */
    private Retimed retime(Context ctx, List<Slot> slots) {
        ItineraryDay day = ctx.day();
        return dayScheduler.retime(items(slots), day.getWindowStart(), day.getWindowEnd(), ctx.hotel(), ctx.options());
    }

    private static List<RetimeItem> items(List<Slot> slots) {
        return slots.stream().map(s -> new RetimeItem(s.type(), pointOf(s), s.stayMinutes())).toList();
    }

    /** 직접 짜기 하루 틀: 그날 기본 시간대 + 장소로 정한 지역·당일치기 (11-29) */
    private ManualDays.Frame manualFrame(Context ctx, List<Slot> slots) {
        Trip trip = ctx.trip();
        List<com.example.japantravelplanner.trip.entity.Interest> interests = ItineraryPlanner.interestsOf(trip);
        DayWindow base = ManualDays.window(trip, ctx.preference(), ctx.day().getDate(), interests,
                ItineraryPlanner.nightViewOf(trip, interests));
        List<double[]> places = slots.stream().map(ItineraryStopEditService::pointOf)
                .map(p -> new double[]{p.lat(), p.lng()}).toList();
        // 숙소 좌표가 아직 없으면 찾아 둔다 (여러 숙소면 그날 숙소)
        Point located = trip.getAccommodationLocation() != null ? trip.getAccommodationLocation() : accommodationLocator.locate(trip);
        TravelPoint hotel = StayDays.hotelOn(trip, ctx.day().getDate(),
                located == null ? ctx.hotel() : TravelPoint.of(trip.getAccommodationName(), located));
        return ManualDays.frame(trip, ctx.day().getDate(), base, places, hotel, zoneOf);
    }

    // ===================== 불러오기·검사 =====================

    /** 넣을 자리가 0 ~ 항목 수 사이인지 */
    private static void checkPosition(ItineraryDay day, int position) {
        if (position < 0 || position > day.getStops().size()) {
            throw new BadRequestException("넣을 자리가 올바르지 않습니다.");
        }
    }

    /** 편집에 필요한 것: 이동 방식, 숙소 위치 */
    private Context context(Trip trip, Itinerary latest, ItineraryDay day) {
        TripPreference preference = preferenceRepository.findByTripId(trip.getId()).orElse(null);
        TravelOptions options = TravelOptions.of(trip, ItineraryPlanner.constraintsOf(preference), travelProperties);
        Point hotel = accommodationLocator.locate(trip);
        // 당일치기 날은 그 도시 도착역이 출발·도착 지점 (11-22)
        TravelPoint start = DayTrips.startPoint(trip, day == null ? null : day.getZone(), day == null ? null : day.getDate(),
                TravelPoint.of(trip.getAccommodationName(), hotel));
        return new Context(trip, latest, day, options, start, preference);
    }

    // ===================== 작은 도우미 =====================

    /** 항목 종류 → 한국어 (변경 메모용) */
    private static String kindOf(ItineraryStop stop) {
        return switch (stop.getType()) {
            case ATTRACTION -> "관광지";
            case LUNCH -> "점심";
            case DINNER -> "저녁";
            case CAFE -> "카페";
        };
    }

    /** 항목의 장소 이름 */
    private static String nameOf(ItineraryStop stop) {
        return stop.placeDisplayName();
    }

    /** 관광지 체류 시간 (종류별 기본 × 여행 속도 배율) */
    private static int stayOf(Attraction attraction, Trip trip) {
        return StayTimes.of(attraction, trip.getTravelPace().getStayMultiplier());
    }

    /** 마지막 항목을 떠나는 시각(하루 분). 빈 날(직접 짜기)이면 그날 시작 시각 (11-30: 빈 날 추천에서 500 이던 것) */
    private static int lastDepartureMinutes(Retimed retimed, LocalTime emptyDay) {
        if (retimed.stops().isEmpty()) {
            return emptyDay == null ? 0 : (int) Duration.between(LocalTime.MIDNIGHT, emptyDay).toMinutes();
        }
        LocalTime last = retimed.stops().get(retimed.stops().size() - 1).departure();
        return (int) Duration.between(LocalTime.MIDNIGHT, last).toMinutes();
    }

    /** 자리의 위치 (관광지 또는 식당) */
    private static TravelPoint pointOf(Slot slot) {
        if (slot.google() != null) return new TravelPoint(slot.name(), slot.google().lat(), slot.google().lng());
        Point p = slot.attraction() != null ? slot.attraction().getLocation() : slot.restaurant().getLocation();
        return TravelPoint.of(slot.name(), p);
    }

    // ===================== 내부 자료 =====================

    /** 고칠 날과 그 여행의 이동 방식·숙소 */
    private record Context(Trip trip, Itinerary latest, ItineraryDay day, TravelOptions options, TravelPoint hotel,
                           TripPreference preference) {
    }

    /**
     * 새로 만들 하루의 한 자리. 기존 항목이면 source에 원래 항목(예산 초과·대안 식당을 이어받는다), 새로 넣은 관광지면 null.
     * "같은 음식" 표시를 자리마다 따로 기억하려고 IdentityHashMap의 열쇠로 쓴다 (record의 equals와 상관없이 자리 자체로 구분).
     */
    private record Slot(StopType type, Attraction attraction, Restaurant restaurant, GooglePlace google, int stayMinutes,
                        ItineraryStop source) {

        /** 기존 항목 → 자리 */
        static Slot of(ItineraryStop stop) {
            GooglePlace google = stop.isGooglePlace()
                    ? new GooglePlace(stop.getPlaceId(), stop.getPlaceName(), stop.getPlaceNameKo(), stop.getPlaceCategory(),
                    stop.getPlaceLat(), stop.getPlaceLng(), stop.getPlaceCachedAt())
                    : null;
            return new Slot(stop.getType(), stop.getAttraction(), stop.getRestaurant(), google, stop.getStayMinutes(), stop);
        }

        /** 새로 넣을 관광지 → 자리 */
        static Slot attraction(Attraction attraction, int stayMinutes) {
            return new Slot(StopType.ATTRACTION, attraction, null, null, stayMinutes, null);
        }

        /** 새로 넣을 식당·카페 → 자리 (11-29) */
        static Slot restaurant(StopType type, Restaurant restaurant, int stayMinutes) {
            return new Slot(type, null, restaurant, null, stayMinutes, null);
        }

        /** 링크로 찾은 Google 장소 → 자리 (11-29) */
        static Slot google(StopType type, GooglePlace place, int stayMinutes) {
            return new Slot(type, null, null, place, stayMinutes, null);
        }

        /** 머무는 시간만 바꾼 자리 */
        Slot withStay(int minutes) {
            return new Slot(type, attraction, restaurant, google, minutes, source);
        }

        /** 같은 장소를 다른 자리·역할로 (옮기기) */
        Slot keep() {
            return this;
        }

        /** 장소 이름 (관광지, 식당, Google 장소) */
        String name() {
            if (attraction != null) return attraction.getName();
            if (restaurant != null) return restaurant.getName();
            return google.name();
        }
    }

    /** 링크로 넣은 Google 장소 (항목에 저장하는 값) */
    private record GooglePlace(String placeId, String name, String nameKo, String category, Double lat, Double lng,
                               java.time.LocalDate cachedAt) {
    }
}

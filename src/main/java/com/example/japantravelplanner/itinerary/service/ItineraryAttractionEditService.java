package com.example.japantravelplanner.itinerary.service;

import com.example.japantravelplanner.itinerary.planner.DayTrips;
import com.example.japantravelplanner.attraction.entity.Attraction;
import com.example.japantravelplanner.attraction.repository.AttractionRepository;
import com.example.japantravelplanner.global.exception.BadRequestException;
import com.example.japantravelplanner.global.exception.NotFoundException;
import com.example.japantravelplanner.global.util.GeoUtils;
import com.example.japantravelplanner.itinerary.candidate.AttractionScorer;
import com.example.japantravelplanner.itinerary.candidate.NightSpots;
import com.example.japantravelplanner.itinerary.candidate.ScoredAttraction;
import com.example.japantravelplanner.itinerary.candidate.Shelter;
import com.example.japantravelplanner.itinerary.dictionary.PlaceTypeLabels;
import com.example.japantravelplanner.itinerary.dto.AttractionCandidatesResponseDto;
import com.example.japantravelplanner.itinerary.dto.AttractionCandidatesResponseDto.CandidateDto;
import com.example.japantravelplanner.itinerary.dto.ItineraryResponseDto;
import com.example.japantravelplanner.itinerary.dto.RainPlanDto;
import com.example.japantravelplanner.itinerary.entity.DroppedPlace;
import com.example.japantravelplanner.itinerary.entity.Itinerary;
import com.example.japantravelplanner.itinerary.entity.ItineraryDay;
import com.example.japantravelplanner.itinerary.entity.ItinerarySource;
import com.example.japantravelplanner.itinerary.entity.ItineraryStop;
import com.example.japantravelplanner.itinerary.planner.DayScheduler;
import com.example.japantravelplanner.itinerary.planner.DayScheduler.RetimeItem;
import com.example.japantravelplanner.itinerary.planner.DayScheduler.Retimed;
import com.example.japantravelplanner.itinerary.planner.DayScheduler.RetimedStop;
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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 만들어진 일정의 관광지(낮 관광지 또는 저녁 뒤 야경 장소)를 다른 관광지로 바꾼다.
 *
 * 식당 교체(ItineraryEditService)와 같은 방식이다. 일정 전체를 복사해서 새 버전(EDITED)으로 저장하고,
 * 바뀐 날은 순서를 그대로 두고 시각만 다시 계산한다. 시간이 넘쳐도 항목을 빼지 않고 안내 문장으로만 알린다.
 * AI를 부르지 않으므로 하루 생성 횟수 제한(GENERATED만 센다)에 들어가지 않는다.
 *
 * 관광지는 식당과 달리 장소마다 머무는 시간이 다르므로, 새 장소의 종류로 체류 시간을 다시 계산한다.
 * (식당 교체 서비스와 겹치는 작은 도우미가 몇 개 있다. 나중에 한 곳으로 정리할 수 있다)
 */
@Slf4j
@Service
public class ItineraryAttractionEditService {

    /** 후보로 보여주는 가까운 관광지 수 (같은 지역 · 3km 안) */
    static final int CANDIDATE_LIMIT = 10;

    /** 후보 목록 전체 수: 가까운 곳 뒤에 그날 도시의 다른 지역 관광지를 점수 순으로 채운다 (12-02, 직접 짤 때 멀리도 고르게) */
    static final int BROWSE_LIMIT = 20;
    /** 이름으로 찾을 때 보여줄 수 (12-04) */
    public static final int NAMED_LIMIT = 3;

    /** 같은 지역의 후보가 이 수보다 적으면 가까운 다른 지역 관광지도 후보에 넣는다 */
    static final int MIN_SAME_ZONE_CANDIDATES = 3;

    /** 바꾸려는 장소에서 이 거리(미터) 안이면 다른 지역이라도 후보가 된다 (지역을 나눌 때 쓰는 기준과 같다) */
    static final double NEARBY_METERS = 3000;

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

    /** 버전 저장 공통 흐름(ItineraryVersions)을 자기 의존성으로 만들어 쓴다 */
    public ItineraryAttractionEditService(TripRepository tripRepository,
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
    void setTransitGuide(com.example.japantravelplanner.itinerary.transit.TransitGuide transitGuide) {
        versions.useTransit(transitGuide.lookup());
    }

    // ===================== 후보 조회 =====================

    /** 관광지 항목 하나를 바꿀 때의 후보 (같은 지역 먼저, 점수 순, 넣었을 때 하루가 얼마나 밀리는지) */
    public AttractionCandidatesResponseDto candidates(Long userId, Long tripId, Long stopId) {
        return candidates(userId, tripId, stopId, null);
    }

    /**
     * named 가 있으면 그날 도시 전체에서 이름이 맞는 관광지만 (점수 순 최대 {@link #NAMED_LIMIT}곳, 12-04).
     * 채팅에서 "니조성을 후시미 이나리로"처럼 가까운 후보 20곳 밖의 곳을 이름으로 말할 때
     */
    public AttractionCandidatesResponseDto candidates(Long userId, Long tripId, Long stopId,
                                                      java.util.function.Predicate<Attraction> named) {
        return versions.read(() -> {
            Target target = load(userId, tripId, stopId);
            List<ScoredAttraction> near = findCandidates(target);
            List<ScoredAttraction> found = named != null
                    ? eligible(target).stream().filter(c -> named.test(c.attraction())).limit(NAMED_LIMIT).toList()
                    : browse(near, eligible(target), CANDIDATE_LIMIT, BROWSE_LIMIT);
            boolean broadened = near.stream().limit(CANDIDATE_LIMIT).anyMatch(c -> c.zone() != target.day().getZone());
            return toCandidatesResponse(target, found, broadened);
        });
    }

    /** 후보 → 응답 (앞 장소에서의 이동, 하루 끝이 얼마나 바뀌는지, 시간 안에 들어가는지) */
    private AttractionCandidatesResponseDto toCandidatesResponse(Target target, List<ScoredAttraction> found,
                                                                 boolean broadened) {
        // 앞 장소에서 각 후보까지의 이동 (이동 시간 표는 한 번만 만든다)
        List<TravelPoint> points = new ArrayList<>();
        points.add(target.previous());
        found.forEach(c -> points.add(TravelPoint.of(c.attraction())));
        TravelMatrix matrix = travelTimeService.buildMatrix(points,
                target.options().mode(), target.options().walkThresholdMinutes());

        // 지금 일정이 끝나는 시각을 기준으로, 후보로 바꾸면 얼마나 달라지는지 비교한다
        int baselineEnd = lastDepartureMinutes(retimeDay(target, null, 0));

        List<CandidateDto> candidates = new ArrayList<>();
        for (int i = 0; i < found.size(); i++) {
            Attraction a = found.get(i).attraction();
            int stay = stayOf(a, target);
            Retimed retimed = retimeDay(target, a, stay);
            TravelLeg leg = matrix.get(0, i + 1);
            candidates.add(new CandidateDto(a.getId(), a.getName(), typeLabels.toVisibleLabels(a.typesOrKind()),
                    a.getRating(), a.getReviewCnt(), a.getAddress(), a.getWard(), a.getPlaceId(),
                    GeoUtils.lat(a.getLocation()), GeoUtils.lng(a.getLocation()), stay,
                    new ItineraryResponseDto.TravelDto(leg.mode(), leg.minutes(), leg.distanceMeters(), leg.estimated()),
                    lastDepartureMinutes(retimed) - baselineEnd, retimed.warnings().isEmpty(),
                    found.get(i).zone() == target.day().getZone(), a.getNameKo(),
                    a.isMustSee(), ItineraryResponseDto.PhotoDto.of(a.getPhoto())));
        }
        return new AttractionCandidatesResponseDto(target.stop().getId(), target.night(), broadened, candidates);
    }

    // ===================== 교체 =====================

    /** 관광지 바꾸기 → 새 버전 (같은 여행을 고치는 중이면 409) */
    public ItineraryResponseDto replace(Long userId, Long tripId, Long stopId, Long attractionId) {
        return versions.locked(tripId, () -> doReplace(userId, tripId, stopId, attractionId));
    }

    /** 바꾸기: 후보에 있는 관광지만, 바뀐 날 시각만 다시 계산해서 저장 */
    private ItineraryResponseDto doReplace(Long userId, Long tripId, Long stopId, Long attractionId) {
        Target target = load(userId, tripId, stopId);
        ItineraryStop stop = target.stop();

        if (Objects.equals(stop.getAttraction().getId(), attractionId)) {
            throw new BadRequestException("이미 이 관광지로 정해져 있어요.");
        }
        Attraction replacement = eligible(target).stream()   // 목록에 보이는 먼 곳도 고를 수 있게 그날 도시 전체 (12-02)
                .map(ScoredAttraction::attraction)
                .filter(a -> Objects.equals(a.getId(), attractionId))
                .findFirst()
                .orElseThrow(() -> new BadRequestException("이 자리에 넣을 수 없는 관광지예요. 후보 목록에서 골라주세요."));
        int stay = stayOf(replacement, target);

        Itinerary latest = target.latest();
        Itinerary next = ItineraryVersions.next(target.trip(), latest, ItinerarySource.EDITED,
                replaceNote(target, replacement));
        for (ItineraryDay day : latest.getDays()) {
            boolean edited = day.getDayNumber() == target.day().getDayNumber();
            next.addDay(edited ? retimedDay(target, replacement, stay) : DayCopies.copyDay(day, Map.of()));
        }

        versions.save(next);
        target.trip().markEdited();

        log.info("[Itinerary] 관광지 교체 tripId={} version={} DAY{} {} → {}", tripId, next.getVersionNo(),
                target.day().getDayNumber(), stop.getAttraction().getName(), replacement.getName());
        return versions.toResponse(next);
    }

    /** 변경 이력에 보여줄 한 줄: "DAY2 관광지: なだれ坂 → 旧芝離宮" (저녁 뒤 장소면 "야경") */
    private static String replaceNote(Target target, Attraction replacement) {
        String kind = target.night() ? "야경" : "관광지";
        return "DAY" + target.day().getDayNumber() + " " + kind + ": " + target.stop().getAttraction().getName()
                + " → " + replacement.getName();
    }

    // ===================== 새 버전 만들기 =====================

    /** 관광지가 바뀐 날: 순서는 그대로, 시각만 다시 계산하고 설명은 비운다 */
    private ItineraryDay retimedDay(Target target, Attraction replacement, int stay) {
        return retimedDay(target, swapOf(target.stop(), replacement, stay));
    }

    /** 여러 곳을 한 번에 바꾼 날 (비 오는 날 대안). 바꾸지 않는 항목은 그대로 */
    private ItineraryDay retimedDay(Target target, Map<ItineraryStop, Swap> swaps) {
        ItineraryDay day = target.day();
        Retimed retimed = retimeDay(target, swaps);
        Set<String> replacedNames = swaps.values().stream().map(sw -> sw.attraction().getName()).collect(Collectors.toSet());

        // 시간 안내는 새로 계산한 것으로 바꾸고, 나머지 안내(휴일 등)는 그대로 둔다
        List<String> warnings = day.getWarnings().stream()
                .filter(w -> !DayCopies.isTimeWarning(w))
                .collect(Collectors.toCollection(ArrayList::new));
        warnings.addAll(retimed.warnings());

        // 시간이 부족해서 뺐던 곳을 사용자가 직접 골랐다면, 이제 일정에 들어 있으므로 "뺀 곳"에서 지운다
        List<DroppedPlace> dropped = day.getDropped().stream()
                .filter(d -> !replacedNames.contains(d.getName()))
                .collect(Collectors.toCollection(ArrayList::new));

        ItineraryDay copy = DayCopies.emptyCopy(day, null, dropped, warnings);

        List<ItineraryStop> stops = day.getStops();
        for (int i = 0; i < stops.size(); i++) {
            ItineraryStop s = stops.get(i);
            var stop = DayCopies.timed(DayCopies.sameAs(s), retimed.stops().get(i));
            Swap swap = swaps.get(s);
            if (swap != null) {
                stop.attraction(swap.attraction()).stayMinutes(swap.stay());
            }
            copy.addStop(stop.build());
        }
        return copy;
    }

    /**
     * 그날 순서 그대로 시각을 다시 계산한다.
     * @param replacement 대상 항목 자리에 넣어볼 관광지. null이면 지금 그대로 (비교 기준용)
     */
    private Retimed retimeDay(Target target, Attraction replacement, int replacementStay) {
        return retimeDay(target, replacement == null ? Map.of() : swapOf(target.stop(), replacement, replacementStay));
    }

    /** 바뀐 관광지로 그날 시각을 다시 계산한다 (순서는 그대로) */
    private Retimed retimeDay(Target target, Map<ItineraryStop, Swap> swaps) {
        ItineraryDay day = target.day();
        List<RetimeItem> items = new ArrayList<>();
        for (ItineraryStop s : day.getStops()) {
            Swap swap = swaps.get(s);
            if (swap != null) {
                items.add(new RetimeItem(StopType.ATTRACTION, TravelPoint.of(swap.attraction()), swap.stay()));
            } else {
                items.add(new RetimeItem(s.getType(), TravelPoint.of(s), s.getStayMinutes()));
            }
        }
        return dayScheduler.retime(items, day.getWindowStart(), day.getWindowEnd(), target.hotel(), target.options());
    }

    /** 마지막 항목을 떠나는 시각(하루 분) */
    private static int lastDepartureMinutes(Retimed retimed) {
        var last = retimed.stops().get(retimed.stops().size() - 1).departure();
        return (int) Duration.between(java.time.LocalTime.MIDNIGHT, last).toMinutes();
    }

    // ===================== 비 오는 날 대안 =====================

    /**
     * 그날 실외 관광지(Shelter.OUTDOOR)를 같은 지역(모자라면 3km 안)의 실내 관광지로 바꾼 일정 미리보기.
     * 후보는 교체 후보와 같은 규칙(findCandidates: 점수순, 일정에 없는 곳, 야경 자리는 야경 장소)에서 실내인 곳 중 첫째.
     * 식당과 순서는 그대로, 시각만 다시 계산한다. 저장하지 않는다
     */
    public RainPlanDto rainPlan(Long userId, Long tripId, int dayNumber) {
        return versions.read(() -> toRainPlanDto(planRain(userId, tripId, dayNumber)));
    }

    /** 미리보기와 같은 계산으로 새 버전(EDITED) 하나를 만든다. version이 지금 일정과 다르면 409 */
    public ItineraryResponseDto applyRainPlan(Long userId, Long tripId, int dayNumber, Integer version) {
        return versions.locked(tripId, () -> {
            RainPlan plan = planRain(userId, tripId, dayNumber);
            ItineraryVersions.checkVersion(plan.latest(), version);
            if (plan.swaps().isEmpty()) {
                throw new BadRequestException("이 날은 실내로 바꿀 관광지가 없어요.");
            }
            Itinerary latest = plan.latest();
            Itinerary next = ItineraryVersions.next(plan.trip(), latest, ItinerarySource.EDITED,
                    rainNote(dayNumber, plan.swaps()));
            for (ItineraryDay day : latest.getDays()) {
                next.addDay(day.getDayNumber() == dayNumber
                        ? retimedDay(plan.base(), plan.swaps()) : DayCopies.copyDay(day, Map.of()));
            }
            versions.save(next);
            plan.trip().markEdited();
            log.info("[Itinerary] 비 오는 날 대안 적용 tripId={} version={} DAY{} {}곳", tripId, next.getVersionNo(),
                    dayNumber, plan.swaps().size());
            return versions.toResponse(next);
        });
    }

    /** 비 오는 날 대안 계산: 그날 실외 관광지마다 근처 실내 관광지로 바꾸고 시각을 다시 계산한다 (저장하지 않음) */
    private RainPlan planRain(Long userId, Long tripId, int dayNumber) {
        Trip trip = TripAccess.owned(tripRepository, userId, tripId);
        Itinerary latest = versions.latest(tripId);
        ItineraryDay day = latest.getDays().stream().filter(d -> d.getDayNumber() == dayNumber).findFirst()
                .orElseThrow(() -> new NotFoundException(dayNumber + "일차 일정이 없어요."));

        Map<ItineraryStop, Swap> swaps = new java.util.LinkedHashMap<>();
        List<String> kept = new ArrayList<>();
        Set<Long> chosen = new java.util.HashSet<>();
        Target base = null;
        int outdoor = 0;
        for (ItineraryStop stop : day.getStops()) {
            if (stop.getType() != StopType.ATTRACTION || stop.getAttraction() == null
                    || Shelter.of(stop.getAttraction()) != Shelter.OUTDOOR) continue;
            outdoor++;
            Target target = targetFor(trip, latest, day, stop);
            if (base == null) base = target;
            Attraction indoor = findCandidates(target).stream()
                    .map(ScoredAttraction::attraction)
                    .filter(a -> Shelter.of(a) == Shelter.INDOOR && !chosen.contains(a.getId()))
                    .findFirst().orElse(null);
            if (indoor == null) {
                kept.add(stop.getAttraction().getName());
                continue;
            }
            chosen.add(indoor.getId());
            swaps.put(stop, new Swap(indoor, stayOf(indoor, target)));
        }
        Retimed retimed = swaps.isEmpty() ? null : retimeDay(base, swaps);
        return new RainPlan(trip, latest, day, base, swaps, kept, outdoor, retimed);
    }

    /** 비 오는 날 대안 → 미리보기 응답 */
    private RainPlanDto toRainPlanDto(RainPlan plan) {
        List<RainPlanDto.SwapDto> swaps = plan.swaps().entrySet().stream()
                .map(e -> new RainPlanDto.SwapDto(e.getKey().getId(), e.getKey().getStopOrder(),
                        place(e.getKey().getAttraction(), e.getKey().getStayMinutes()),
                        place(e.getValue().attraction(), e.getValue().stay())))
                .toList();
        List<RainPlanDto.PreviewStopDto> stops = new ArrayList<>();
        List<ItineraryStop> dayStops = plan.day().getStops();
        for (int i = 0; i < dayStops.size(); i++) {
            ItineraryStop s = dayStops.get(i);
            Swap swap = plan.swaps().get(s);
            String name = swap != null ? swap.attraction().getName()
                    : s.placeDisplayName();
            String nameKo = swap != null ? swap.attraction().getNameKo()
                    : s.placeDisplayNameKo();
            RetimedStop timed = plan.retimed() == null ? null : plan.retimed().stops().get(i);
            stops.add(new RainPlanDto.PreviewStopDto(s.getStopOrder(), s.getType(), name, nameKo,
                    timed == null ? s.getArrivalTime() : timed.arrival(),
                    timed == null ? s.getDepartureTime() : timed.departure(), swap != null));
        }
        return new RainPlanDto(plan.trip().getId(), plan.latest().getVersionNo(), plan.day().getDayNumber(),
                !swaps.isEmpty(), rainMessage(plan.outdoor(), swaps.size(), plan.kept()), swaps, List.copyOf(plan.kept()),
                plan.retimed() == null ? List.of() : List.copyOf(plan.retimed().warnings()), stops);
    }

    /** 비 오는 날 대안 안내 문구 (실외가 없음 / 바꿀 곳 없음 / N곳 바꿈) */
    static String rainMessage(int outdoor, int swapped, List<String> kept) {
        if (outdoor == 0) return "이 날은 실외 관광지가 없어 비가 와도 그대로 다니면 돼요.";
        if (swapped == 0) return "근처에 바꿀 만한 실내 장소가 없어요. 우산을 챙겨 그대로 다니거나 다른 날과 바꿔 보세요.";
        String result = "실외 관광지 " + swapped + "곳을 근처 실내 장소로 바꿨어요.";
        if (!kept.isEmpty()) result += " " + String.join(", ", kept) + "은(는) 바꿀 곳이 없어 그대로 두었어요.";
        return result;
    }

    /** 변경 이력: "DAY2 비 오는 날 일정: 新宿御苑 → 東京都庁展望室, 代々木公園 → ルミネ新宿" */
    private static String rainNote(int dayNumber, Map<ItineraryStop, Swap> swaps) {
        return "DAY" + dayNumber + " 비 오는 날 일정: " + swaps.entrySet().stream()
                .map(e -> e.getKey().getAttraction().getName() + " → " + e.getValue().attraction().getName())
                .collect(Collectors.joining(", "));
    }

    /** 관광지 → 미리보기의 장소 한 칸 */
    private RainPlanDto.PlaceDto place(Attraction a, int stay) {
        return new RainPlanDto.PlaceDto(a.getId(), a.getName(), a.getNameKo(), typeLabels.toVisibleLabels(a.typesOrKind()),
                GeoUtils.lat(a.getLocation()), GeoUtils.lng(a.getLocation()), stay);
    }

    /** 항목 하나만 바꾸는 표 */
    private static Map<ItineraryStop, Swap> swapOf(ItineraryStop stop, Attraction attraction, int stay) {
        Map<ItineraryStop, Swap> map = new java.util.IdentityHashMap<>();
        map.put(stop, new Swap(attraction, stay));
        return map;
    }

    // ===================== 후보 찾기 =====================

    /**
     * 일정에 아직 안 쓴 관광지 (같은 지역이 먼저, 각각 점수 높은 순).
     * 점수·리뷰 100개 이상·같은 장소(150m) 합치기는 일정을 만들 때와 같은 AttractionScorer가 처리한다.
     * 저녁 뒤 야경 장소를 바꾸는 경우에는 야경 장소(전망대 + 대표 야경 명소, NightSpots)만 후보가 된다.
     *
     * 같은 지역에 남은 후보가 적으면(3곳 미만) 바꾸려는 장소에서 3km 안의 다른 지역 관광지도 넣는다.
     * 지역마다 리뷰 기준을 통과하는 관광지가 몇 곳뿐이라, 일정이 그 지역 관광지를 거의 다 쓰고 있으면
     * 바꿀 곳이 하나도 없는 막다른 길이 되기 때문이다.
     */
    private List<ScoredAttraction> findCandidates(Target target) {
        List<ScoredAttraction> eligible = eligible(target);

        List<ScoredAttraction> sameZone = eligible.stream()
                .filter(c -> c.zone() == target.day().getZone())
                .toList();
        if (sameZone.size() >= MIN_SAME_ZONE_CANDIDATES) {
            return sameZone;
        }

        Point here = target.stop().getAttraction().getLocation();
        List<ScoredAttraction> nearby = eligible.stream()
                .filter(c -> c.zone() != target.day().getZone())
                .filter(c -> GeoUtils.distanceMeters(here.getY(), here.getX(), c.lat(), c.lng()) <= NEARBY_METERS)
                .toList();

        List<ScoredAttraction> result = new ArrayList<>(sameZone);
        result.addAll(nearby);
        return result;
    }

    /**
     * 후보 목록: 가까운 후보(near) 앞에서 nearLimit 곳, 그 뒤에 그날 도시의 나머지 관광지를 점수 순으로 total 곳까지 (12-02).
     * 가까운 곳만 보이면 직접 일정을 짤 때 같은 도시의 먼 명소를 고를 수 없어서.
     */
    static List<ScoredAttraction> browse(List<ScoredAttraction> near, List<ScoredAttraction> all,
                                         int nearLimit, int total) {
        List<ScoredAttraction> result = new ArrayList<>(near.stream().limit(nearLimit).toList());
        Set<Long> ids = new java.util.HashSet<>();
        result.forEach(c -> ids.add(c.attraction().getId()));
        for (ScoredAttraction c : all) {
            if (result.size() >= total) break;
            if (ids.add(c.attraction().getId())) result.add(c);
        }
        return result;
    }

    /** 그날 도시에서 일정에 아직 안 쓴, 그날 열린 관광지 (점수 순. 야경 자리는 야경 장소만) */
    private List<ScoredAttraction> eligible(Target target) {
        Set<Long> used = usedAttractionIds(target.latest());
        return attractionScorer
                .score(attractionRepository.findAll(), ItineraryPlanner.interestsOf(target.trip()), java.util.Set.of(),
                        target.day().getZone().getCity(), target.trip().tasteOrNone())   // 그날 도시 (당일치기 날은 그 도시)
                .stream()
                .filter(c -> !used.contains(c.attraction().getId()))
                .filter(c -> !target.night() || NightSpots.isNightCandidate(c.attraction()))
                .filter(c -> !com.example.japantravelplanner.itinerary.candidate.SeasonalClosures
                        .closedOn(c.attraction(), target.day().getDate()))   // 그날 닫는 곳 (11-22)
                .sorted(Comparator.comparingDouble(ScoredAttraction::score).reversed())
                .toList();
    }

    /** 일정에 이미 쓴 관광지 id */
    private static Set<Long> usedAttractionIds(Itinerary itinerary) {
        return itinerary.getDays().stream()
                .flatMap(day -> day.getStops().stream())
                .filter(s -> s.getAttraction() != null)
                .map(s -> s.getAttraction().getId())
                .collect(Collectors.toSet());
    }

    // ===================== 불러오기·검사 =====================

    /** 최신 버전의 관광지 항목을 찾아 바꾸기에 필요한 것을 모은다 (식당 항목이면 400) */
    private Target load(Long userId, Long tripId, Long stopId) {
        Trip trip = TripAccess.owned(tripRepository, userId, tripId);
        ItineraryVersions.LatestStop found = versions.latestStop(tripId, stopId);
        Itinerary latest = found.latest();
        ItineraryDay day = found.day();
        ItineraryStop stop = found.stop();
        if (stop.isGooglePlace()) {
            throw new BadRequestException(ItineraryEditService.GOOGLE_PLACE_MESSAGE);
        }
        if (stop.getType() != StopType.ATTRACTION) {
            throw new BadRequestException("관광지 항목만 바꿀 수 있어요. 식당은 식당 교체를 이용해주세요.");
        }
        return targetFor(trip, latest, day, stop);
    }

    /** 바꾸기 계산에 필요한 것: 이동 방식, 숙소 위치, 앞 장소, 관광지 점수 */
    private Target targetFor(Trip trip, Itinerary latest, ItineraryDay day, ItineraryStop stop) {
        Long tripId = trip.getId();
        TripPreference preference = preferenceRepository.findByTripId(tripId).orElse(null);
        TravelOptions options = TravelOptions.of(trip, ItineraryPlanner.constraintsOf(preference), travelProperties);
        Point hotelLocation = accommodationLocator.locate(trip);
        // 당일치기 날은 그 도시 도착역이 출발·도착 지점 (11-22)
        TravelPoint hotel = DayTrips.startPoint(trip, day.getZone(), day.getDate(), TravelPoint.of(trip.getAccommodationName(), hotelLocation));

        List<ItineraryStop> stops = day.getStops();
        int index = stops.indexOf(stop);
        int dinnerIndex = -1;
        for (int i = 0; i < stops.size(); i++) {
            if (stops.get(i).getType() == StopType.DINNER) dinnerIndex = i;
        }
        boolean night = dinnerIndex >= 0 && index > dinnerIndex;   // 저녁 뒤의 관광지는 야경 장소
        TravelPoint previous = index > 0 ? TravelPoint.of(stops.get(index - 1)) : hotel;

        return new Target(trip, latest, day, stop, night, options, hotel, previous);
    }


    // ===================== 좌표·계산 =====================

    // 야경 자리는 일정을 만들 때와 같은 야경 체류 시간 (전망대가 아닌 곳은 짧게)
    private static int stayOf(Attraction attraction, Target target) {
        if (!target.night()) return StayTimes.of(attraction, target.trip().getTravelPace().getStayMultiplier());
        return StayTimes.scaled(StayTimes.nightBaseOf(attraction.typesOrKind()), target.trip().getTravelPace().getStayMultiplier());
    }

    // ===================== 내부 자료 =====================

    /**
     * 바꿀 관광지와 그 주변.
     * @param night    저녁 뒤 야경 장소인지
     * @param previous 앞 장소 (첫 항목이면 숙소)
     */
    private record Target(Trip trip, Itinerary latest, ItineraryDay day, ItineraryStop stop, boolean night,
                          TravelOptions options, TravelPoint hotel, TravelPoint previous) {
    }

    /** 한 항목을 바꿀 관광지와 체류 시간 */
    private record Swap(Attraction attraction, int stay) {
    }

    /** @param outdoor 그날 실외 관광지 수, base 시각 계산 기준(첫 실외 항목) */
    private record RainPlan(Trip trip, Itinerary latest, ItineraryDay day, Target base, Map<ItineraryStop, Swap> swaps,
                            List<String> kept, int outdoor, Retimed retimed) {
    }
}
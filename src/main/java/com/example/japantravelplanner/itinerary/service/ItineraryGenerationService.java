package com.example.japantravelplanner.itinerary.service;

import com.example.japantravelplanner.attraction.entity.Attraction;
import com.example.japantravelplanner.attraction.repository.AttractionRepository;
import com.example.japantravelplanner.chat.entity.ChatMessage;
import com.example.japantravelplanner.chat.entity.ChatRole;
import com.example.japantravelplanner.chat.repository.ChatMessageRepository;
import com.example.japantravelplanner.exchange.ExchangeRate;
import com.example.japantravelplanner.exchange.ExchangeRateService;
import com.example.japantravelplanner.global.exception.ConflictException;
import com.example.japantravelplanner.global.exception.TooManyRequestsException;
import com.example.japantravelplanner.itinerary.dictionary.PlaceTypeLabels;
import com.example.japantravelplanner.itinerary.dto.ItineraryConfirmResponseDto;
import com.example.japantravelplanner.itinerary.dto.ItineraryResponseDto;
import com.example.japantravelplanner.itinerary.entity.Itinerary;
import com.example.japantravelplanner.itinerary.entity.ItinerarySource;
import com.example.japantravelplanner.itinerary.naming.KoreanNameService;
import com.example.japantravelplanner.itinerary.narration.ItineraryNarrator;
import com.example.japantravelplanner.itinerary.narration.TripBrief;
import com.example.japantravelplanner.itinerary.planner.ScheduledDay;
import com.example.japantravelplanner.itinerary.planner.ScheduledStop;
import com.example.japantravelplanner.itinerary.reason.PlanSummary;
import com.example.japantravelplanner.itinerary.reason.ReasonContext;
import com.example.japantravelplanner.itinerary.reason.ReasonContextLoader;
import com.example.japantravelplanner.itinerary.repository.ItineraryRepository;
import com.example.japantravelplanner.restaurant.entity.Restaurant;
import com.example.japantravelplanner.restaurant.match.RestaurantMatchService;
import com.example.japantravelplanner.restaurant.repository.RestaurantRepository;
import com.example.japantravelplanner.trip.entity.PreferenceConstraint;
import com.example.japantravelplanner.trip.entity.Trip;
import com.example.japantravelplanner.trip.entity.TripPreference;
import com.example.japantravelplanner.trip.entity.TripStatus;
import com.example.japantravelplanner.trip.repository.TripPreferenceRepository;
import com.example.japantravelplanner.trip.repository.TripRepository;
import com.example.japantravelplanner.trip.service.TripAccess;
import lombok.extern.slf4j.Slf4j;
import org.locationtech.jts.geom.Point;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 일정을 만들어서 저장한다.
 *
 * 흐름은 ChatService와 같은 원칙으로 세 단계로 나눈다. (AI 호출은 수십 초가 걸릴 수 있어서 DB 연결을 붙잡지 않는다)
 *  ① 계산 (트랜잭션): 여행 확인, 횟수 제한, 숙소 좌표, 일정 계산. 외부 AI 호출 없음
 *  ①-1 식당 확인 (트랜잭션 밖): 고른 식당이 Google에 있는지 확인. 폐업 등으로 빠진 곳이 있으면 ①을 다시
 *  ② 설명 (트랜잭션 밖): Terra가 하루 설명을 쓴다. 실패해도 일정은 정상
 *  ③ 저장 (트랜잭션): 새 버전으로 저장하고 여행 상태를 GENERATED로. 채팅에 "이렇게 짰어요" 요약을 남긴다 (서버가 쓰는 글, AI 아님)
 *
 * 다시 만들면 새 버전이 쌓인다. 같은 여행을 동시에 만들 수 없고, 여행당 하루(한국 시간 자정부터)에 5번까지 만들 수 있다.
 */
@Slf4j
@Service
public class ItineraryGenerationService {

    // 관리자는 상한 없음 (11-29). 없으면(테스트) 모두 상한
    private com.example.japantravelplanner.usage.LimitExemption limitExemption;

    /** 취향 대화에서 받은 링크 장소를 일정 직후 묻기 (12-04). 테스트에서 new 로 만들면 없다 */
    private com.example.japantravelplanner.chat.edit.ItineraryChatEditService wishLinks;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setWishLinks(com.example.japantravelplanner.chat.edit.ItineraryChatEditService wishLinks) {
        this.wishLinks = wishLinks;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setLimitExemption(com.example.japantravelplanner.usage.LimitExemption limitExemption) {
        this.limitExemption = limitExemption;
    }

    private boolean exempt(Long userId) {
        return limitExemption != null && limitExemption.isExempt(userId);
    }

    static final int DAILY_GENERATION_LIMIT = 5;


    // 여행 하나당 24시간 안에 AI로 만들 수 있는 횟수 (AI 비용 대책). 요금제별로 바꿀 수 있게 설정으로 뺐다
    @Value("${app.itinerary.daily-generation-limit:5}")
    private int dailyGenerationLimit = DAILY_GENERATION_LIMIT;

    // 관리자 화면에서 바꾼 상한 (11-29). 없으면(테스트) 설정값
    private com.example.japantravelplanner.usage.PolicySettings policySettings;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setPolicySettings(com.example.japantravelplanner.usage.PolicySettings policySettings) {
        this.policySettings = policySettings;
    }

    // 하루 = 한국 시간 자정부터 (11-29, app.policy.zone). 없으면(테스트) 한국 시간
    private com.example.japantravelplanner.usage.UsagePolicy usagePolicy;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setUsagePolicy(com.example.japantravelplanner.usage.UsagePolicy usagePolicy) {
        this.usagePolicy = usagePolicy;
    }

    private final TripRepository tripRepository;
    private final TripPreferenceRepository preferenceRepository;
    private final ItineraryRepository itineraryRepository;
    private final AttractionRepository attractionRepository;
    private final RestaurantRepository restaurantRepository;
    private final AccommodationLocator accommodationLocator;
    private final ItineraryPlanner planner;
    private final ItineraryNarrator narrator;
    private final PlaceTypeLabels typeLabels;
    private final RestaurantMatchService restaurantMatchService;
    private final ReasonContextLoader reasonContextLoader;
    private final ChatMessageRepository chatMessageRepository;
    private final KoreanNameService koreanNames;
    private final ExchangeRateService exchangeRates;
    private final ItineraryVersions versions;

    /** 버전 저장 공통 흐름(ItineraryVersions)을 자기 의존성으로 만들어 쓴다 */
    public ItineraryGenerationService(TripRepository tripRepository,
                                      TripPreferenceRepository preferenceRepository,
                                      ItineraryRepository itineraryRepository,
                                      AttractionRepository attractionRepository,
                                      RestaurantRepository restaurantRepository,
                                      AccommodationLocator accommodationLocator,
                                      ItineraryPlanner planner,
                                      ItineraryNarrator narrator,
                                      PlaceTypeLabels typeLabels,
                                      GenerationLock lock,
                                      RestaurantMatchService restaurantMatchService,
                                      ReasonContextLoader reasonContextLoader,
                                      ChatMessageRepository chatMessageRepository,
                                      KoreanNameService koreanNames,
                                      ExchangeRateService exchangeRates,
                                      PlatformTransactionManager transactionManager) {
        this.tripRepository = tripRepository;
        this.preferenceRepository = preferenceRepository;
        this.itineraryRepository = itineraryRepository;
        this.attractionRepository = attractionRepository;
        this.restaurantRepository = restaurantRepository;
        this.accommodationLocator = accommodationLocator;
        this.planner = planner;
        this.narrator = narrator;
        this.typeLabels = typeLabels;
        this.restaurantMatchService = restaurantMatchService;
        this.reasonContextLoader = reasonContextLoader;
        this.chatMessageRepository = chatMessageRepository;
        this.koreanNames = koreanNames;
        this.exchangeRates = exchangeRates;
        this.versions = new ItineraryVersions(itineraryRepository, null, restaurantRepository, typeLabels,
                reasonContextLoader, lock, transactionManager);
    }

    /** 대중교통 구간의 대강의 경로를 응답에 붙인다 (11-22, 생성자를 늘리지 않으려고 따로 넣는다) */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setTransitGuide(com.example.japantravelplanner.itinerary.transit.TransitGuide transitGuide) {
        versions.useTransit(transitGuide.lookup());
    }

    // ===================== 생성 =====================

    /** 일정 만들기 (잠금): ① 계산 → ①-1 고른 식당 Google 확인(폐업이면 빼고 다시 계산) → ①-2 한국어 이름 → ② AI 설명 → ③ 저장 */
    public ItineraryResponseDto generate(Long userId, Long tripId) {
        return versions.locked(tripId, "이미 일정을 만들고 있어요. 잠시만 기다려주세요.", () -> {
            // ⓪ 환율: 오늘 값이 없으면 외부 API (트랜잭션 밖). 실패해도 마지막 값·고정값으로 계속
            ExchangeRate rate = exchangeRates.current();

            // ① 계산 (숙소 좌표를 처음 찾으면 여행에 저장하므로 쓰기 트랜잭션)
            Planned planned = versions.write(() -> plan(userId, tripId, rate));

            // ①-1 고른 식당을 Google에서 확인 (트랜잭션 밖). 찾지 못함·폐업이 나오면 그 식당은 후보에서 빠지므로 다시 계산한다.
            // 마지막으로 다시 계산해서 새로 고른 식당은 확인 전이라도 통과 (다음 생성 때 확인)
            for (int round = 0; round < restaurantMatchService.verifyRounds(); round++) {
                int excluded = restaurantMatchService.verify(chosenRestaurantIds(planned.result()));
                if (excluded == 0) break;
                log.info("[Itinerary] 폐업 의심 식당 {}곳을 빼고 다시 계산 tripId={}", excluded, tripId);
                planned = versions.write(() -> plan(userId, tripId, rate));
            }

            // ①-2 한국어 이름: 처음 쓰는 장소·식당만 AI로 만들어 저장 (트랜잭션 밖). 설명 AI가 같은 이름을 쓰게 설명보다 먼저
            koreanNames.ensure(attractionsOf(planned.result()), restaurantsOf(planned.result()));

            // ② 설명: 트랜잭션 밖에서
            Planned finalPlan = planned;
            Map<Integer, String> descriptions = narrator.narrate(
                    finalPlan.brief(), finalPlan.result().days(), typeLabels::toVisibleLabels);

            // ③ 저장
            return versions.write(() -> save(userId, tripId, finalPlan, descriptions, rate));
        });
    }

    /** ① 계산 (트랜잭션): 내 여행, 하루 생성 횟수, 숙소 좌표, 일정 계산 */
    private Planned plan(Long userId, Long tripId, ExchangeRate rate) {
        Trip trip = TripAccess.owned(tripRepository, userId, tripId);

        long recent = itineraryRepository.countByTripIdAndSourceAndCreatedAtAfter(
                tripId, ItinerarySource.GENERATED,
                com.example.japantravelplanner.usage.DayBoundary.startOfTodayForEntities(usagePolicy));
        int limit = policySettings != null ? policySettings.limit(com.example.japantravelplanner.usage.LimitKey.ITINERARY_TRIP_DAILY) : dailyGenerationLimit;
        if (recent >= limit && !exempt(userId)) {
            throw new TooManyRequestsException("ITINERARY_TRIP_DAILY", "오늘은 이 여행의 일정을 더 만들 수 없어요. 내일 다시 시도해주세요.");
        }

        TripPreference preference = preferenceRepository.findByTripId(tripId).orElse(null);
        ItineraryPlanner.Result result;
        if (trip.hasManyStays()) {
            // 숙소 여러 곳 (11-29): 숙소마다 좌표를 찾고 숙소마다 계산해서 이어 붙인다
            result = planner.planStays(trip, preference, accommodationLocator.locateStays(trip), rate.krwPerYen());
        } else {
            Point hotel = accommodationLocator.locate(trip);
            result = planner.plan(trip, preference, hotel, rate.krwPerYen());
        }

        // 트랜잭션이 끝난 뒤에도 쓸 수 있게 지연 로딩 컬렉션을 복사해둔다
        List<PreferenceConstraint> constraints = List.copyOf(ItineraryPlanner.constraintsOf(preference));
        TripBrief brief = new TripBrief(trip.getTravelers(), trip.getTravelPace(),
                List.copyOf(ItineraryPlanner.interestsOf(trip)), constraints);
        return new Planned(result, brief);
    }

    /** ③ 저장 (트랜잭션): 새 버전 번호로 저장하고 상태를 확인 대기로, 채팅에 "이렇게 짰어요" 요약을 남긴다 */
    private ItineraryResponseDto save(Long userId, Long tripId, Planned planned, Map<Integer, String> descriptions,
                                      ExchangeRate rate) {
        Trip trip = TripAccess.owned(tripRepository, userId, tripId);
        int version = itineraryRepository.findFirstByTripIdOrderByVersionNoDesc(tripId)
                .map(latest -> latest.getVersionNo() + 1)
                .orElse(1);

        Itinerary itinerary = ItineraryMapper.toEntity(trip, version, rate.krwPerYen(),
                planned.result().days(), planned.result().windows(), descriptions,
                attractionRepository::getReferenceById, restaurantRepository::getReferenceById)
                .withExchangeRate(rate.date(), rate.source());

        // 같은 버전 번호로 동시에 저장한 경우만 409 (교체·되돌리기와 같은 기준)
        versions.save(itinerary, "일정이 동시에 만들어졌어요. 잠시 후 다시 확인해주세요.");
        // AI로 새로 만든 일정은 사용자가 [완성]을 누를 때까지 확인 대기 (프론트 요청)
        trip.setStatus(TripStatus.AWAITING_CONFIRMATION);
        // 직접 짜던 여행도 자동으로 다시 짜면 자동 방식으로 (11-29. 프론트가 먼저 확인을 받는다)
        trip.setPlanMode(com.example.japantravelplanner.trip.entity.PlanMode.AUTO);

        // 어떻게 짰는지 채팅에 남긴다 (일정이 만들어진 뒤에는 채팅 입력이 막혀 있어서 기록으로만 보인다)
        ReasonContext reasons = reasonContextLoader.load(trip);
        // 취향 대화에서 구글 지도 링크로 준 곳이 아직 일정에 없으면 몇 일차에 넣을지 같이 묻는다 (12-04, 다음 말 "2일차"가 바로 통한다)
        var wish = wishLinks == null ? null : wishLinks.wishFollowUp(tripId, itinerary);
        String summary = PlanSummary.write(itinerary, reasons);
        chatMessageRepository.save(ChatMessage.builder().trip(trip).role(ChatRole.ASSISTANT)
                .content(wish == null ? summary : summary + "\n\n" + wish.text())
                .pendingEdit(wish == null ? null : wish.pendingJson()).build());

        log.info("[Itinerary] 저장 tripId={} version={} 일수={} 설명={}일", tripId, version,
                planned.result().days().size(), descriptions.size());
        return versions.toResponse(itinerary, reasons);
    }

    // ===================== 조회 =====================

    /** 가장 최근 버전의 일정 */
    public ItineraryResponseDto getLatest(Long userId, Long tripId) {
        return versions.read(() -> {
            TripAccess.owned(tripRepository, userId, tripId);
            // 수정 응답과 같게 식당 대안도 풀어서 준다
            return versions.toResponse(versions.latest(tripId));
        });
    }

    // ===================== 완성 확인 =====================

    /**
     * 사용자가 [완성]을 눌렀다 (프론트 요청). 확인 대기(AWAITING_CONFIRMATION)면 GENERATED로 바꾸고 가장 최근 일정을 돌려준다.
     * 이미 GENERATED·EDITING이면 바꾸지 않고 같은 응답 (여러 번 눌러도 같은 결과).
     * 일정이 없거나, 조건을 바꾼 뒤 일정을 다시 맞추지 못한 상태(READY_TO_GENERATE 등)면 409
     */
    public ItineraryConfirmResponseDto confirm(Long userId, Long tripId) {
        return versions.locked(tripId, "일정을 만들거나 고치는 중이에요. 끝난 뒤에 다시 눌러 주세요.", () ->
            versions.write(() -> {
                Trip trip = TripAccess.owned(tripRepository, userId, tripId);
                Itinerary latest = itineraryRepository.findFirstByTripIdOrderByVersionNoDesc(tripId)
                        .orElseThrow(() -> new ConflictException("아직 만들어진 일정이 없어요. 일정을 먼저 만들어 주세요."));
                if (trip.isAwaitingConfirmation()) {
                    trip.setStatus(TripStatus.GENERATED);
                    log.info("[Itinerary] 완성 확인 tripId={} version={}", tripId, latest.getVersionNo());
                } else if (trip.getStatus() != TripStatus.GENERATED && trip.getStatus() != TripStatus.EDITING) {
                    throw new ConflictException("여행 조건이 바뀌어 일정을 다시 만들어야 해요. 일정을 다시 만든 뒤 완성해 주세요.");
                }
                return new ItineraryConfirmResponseDto(tripId, trip.getStatus(),
                        versions.toResponse(latest, reasonContextLoader.load(trip)));
            }));
    }

    /** 일정에 들어간 식당 (다음 후보는 빼고 실제로 고른 곳만) */
    static Set<Long> chosenRestaurantIds(ItineraryPlanner.Result result) {
        Set<Long> ids = new LinkedHashSet<>();
        for (ScheduledDay day : result.days()) {
            for (ScheduledStop stop : day.stops()) {
                if (stop.meal() != null && stop.meal().found()) {
                    ids.add(stop.meal().chosen().restaurant().getId());
                }
            }
        }
        return ids;
    }

    /** 계산 결과에 들어간 관광지 목록 */
    static List<Attraction> attractionsOf(ItineraryPlanner.Result result) {
        return result.days().stream().flatMap(day -> day.stops().stream())
                .filter(stop -> stop.attraction() != null)
                .map(stop -> stop.attraction().attraction()).toList();
    }

    /** 고른 식당과 다음 후보 (화면에 둘 다 이름이 보인다) */
    static List<Restaurant> restaurantsOf(ItineraryPlanner.Result result) {
        List<Restaurant> restaurants = new java.util.ArrayList<>();
        for (ScheduledDay day : result.days()) {
            for (ScheduledStop stop : day.stops()) {
                if (stop.meal() == null || !stop.meal().found()) continue;
                restaurants.add(stop.meal().chosen().restaurant());
                stop.meal().alternatives().forEach(c -> restaurants.add(c.restaurant()));
            }
        }
        return restaurants;
    }

    /** ① 단계 결과: 계산된 일정과 설명을 쓸 때 필요한 여행 정보 */
    private record Planned(ItineraryPlanner.Result result, TripBrief brief) {
    }
}

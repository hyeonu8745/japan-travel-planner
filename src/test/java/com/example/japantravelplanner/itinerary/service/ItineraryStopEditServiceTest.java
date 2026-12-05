package com.example.japantravelplanner.itinerary.service;

import com.example.japantravelplanner.attraction.entity.Attraction;
import com.example.japantravelplanner.attraction.repository.AttractionRepository;
import com.example.japantravelplanner.global.exception.ConflictException;
import com.example.japantravelplanner.global.exception.NotFoundException;
import com.example.japantravelplanner.itinerary.candidate.AttractionScorer;
import com.example.japantravelplanner.itinerary.candidate.ScoredAttraction;
import com.example.japantravelplanner.itinerary.dictionary.PlaceTypeLabels;
import com.example.japantravelplanner.itinerary.dto.AddAttractionCandidatesResponseDto;
import com.example.japantravelplanner.itinerary.dto.AttractionCandidatesResponseDto.CandidateDto;
import com.example.japantravelplanner.itinerary.entity.DroppedPlace;
import com.example.japantravelplanner.itinerary.entity.Itinerary;
import com.example.japantravelplanner.itinerary.entity.ItineraryDay;
import com.example.japantravelplanner.itinerary.entity.ItinerarySource;
import com.example.japantravelplanner.itinerary.entity.ItineraryStop;
import com.example.japantravelplanner.itinerary.planner.DayScheduler;
import com.example.japantravelplanner.itinerary.planner.DropReason;
import com.example.japantravelplanner.itinerary.planner.DroppedStop;
import com.example.japantravelplanner.itinerary.planner.ScheduledDay;
import com.example.japantravelplanner.itinerary.planner.StopType;
import com.example.japantravelplanner.itinerary.repository.ItineraryRepository;
import com.example.japantravelplanner.itinerary.repository.ItineraryStopRepository;
import com.example.japantravelplanner.itinerary.travel.TravelProperties;
import com.example.japantravelplanner.itinerary.travel.TravelTimeService;
import com.example.japantravelplanner.itinerary.zone.TripZone;
import com.example.japantravelplanner.restaurant.entity.Restaurant;
import com.example.japantravelplanner.restaurant.repository.RestaurantRepository;
import com.example.japantravelplanner.trip.entity.Trip;
import com.example.japantravelplanner.trip.entity.TripStatus;
import com.example.japantravelplanner.trip.repository.TripPreferenceRepository;
import com.example.japantravelplanner.trip.repository.TripRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.mockito.ArgumentCaptor;
import com.example.japantravelplanner.itinerary.reason.ReasonContextLoader;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import com.example.japantravelplanner.itinerary.dto.ItineraryResponseDto;
import com.example.japantravelplanner.itinerary.planner.ScheduledStop;
import com.example.japantravelplanner.itinerary.travel.LegMode;
import com.example.japantravelplanner.itinerary.travel.TravelLeg;

import static com.example.japantravelplanner.itinerary.service.ItineraryTestData.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 하루 일정의 항목 삭제·순서 변경·관광지 추가.
 * 저장소·점수는 가짜(Mockito), 이동 시간과 시각 계산은 진짜 코드로 확인한다.
 */
class ItineraryStopEditServiceTest {

    private static final long USER_ID = 1L;
    private static final long TRIP_ID = 5L;

    private final TripRepository tripRepository = mock(TripRepository.class);
    private final ItineraryRepository itineraryRepository = mock(ItineraryRepository.class);
    private final ItineraryStopRepository stopRepository = mock(ItineraryStopRepository.class);
    private final AttractionScorer scorer = mock(AttractionScorer.class);
    private final AccommodationLocator locator = mock(AccommodationLocator.class);
    private final PlaceTypeLabels typeLabels = mock(PlaceTypeLabels.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final GenerationLock lock = new GenerationLock();
    private final AttractionRepository attractionRepository = mock(AttractionRepository.class);
    private final RestaurantRepository restaurantRepository = mock(RestaurantRepository.class);

    private final Trip trip = trip();

    // 일정에 들어 있는 곳
    private final Attraction parkNow = spot(11, "지금 공원", "park", 35.6851, 139.7100);
    private final Attraction museumNow = spot(12, "지금 박물관", "museum", 35.6926, 139.7008);
    private final Attraction deckNow = spot(13, "지금 전망대", "observation_deck", 35.6897, 139.6917);
    private final Attraction dayTwoSpot = spot(14, "둘째 날 장소", "park", 35.7140, 139.7860);
    private final Restaurant lunch = restaurant(21, "점심집", "ラーメン");
    private final Restaurant dinner = restaurant(22, "저녁집", "洋食");

    // 아직 안 쓴 곳
    private final Attraction nearPark = spot(31, "가까운 공원", "park", 35.6870, 139.7060);
    private final Attraction farMuseum = spot(32, "먼 박물관", "museum", 35.6605, 139.7390);
    private final Attraction otherZone = spot(33, "다른 지역 장소", "park", 35.7145, 139.7865);   // 둘째 날 장소 바로 옆
    private final Attraction deckCandidate = spot(34, "다른 전망대", "observation_deck", 35.6897, 139.6917);
    private final Attraction lowScore = spot(36, "점수 낮은 곳", "shopping_mall", 35.6930, 139.7010);

    private Itinerary latest;
    private ItineraryStopEditService service;

    private static Attraction spot(long id, String name, String types, double lat, double lng) {
        return Attraction.builder().id(id).name(name).types(types).rating(4.5).reviewCnt(1000).address("도쿄")
                .ward("新宿区").placeId("place-" + id).location(GF.createPoint(new Coordinate(lng, lat))).build();
    }

    @BeforeEach
    void setUp() throws Exception {
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(tripRepository.findByIdAndUserId(TRIP_ID, USER_ID)).thenReturn(Optional.of(trip));
        when(locator.locate(trip)).thenReturn(GF.createPoint(new Coordinate(139.7020, 35.6951)));
        when(typeLabels.toVisibleLabels(any())).thenReturn(List.of("관광명소"));
        when(itineraryRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        // 점수 순서를 섞어서 준다 (서비스가 점수 높은 순으로 정렬해야 한다)
        when(scorer.score(any(), any(), any(), any(), any())).thenReturn(List.of(
                new ScoredAttraction(lowScore, TripZone.SHINJUKU, 4.2),
                new ScoredAttraction(nearPark, TripZone.SHINJUKU, 4.6),
                new ScoredAttraction(farMuseum, TripZone.SHINJUKU, 4.5),
                new ScoredAttraction(otherZone, TripZone.ASAKUSA_UENO, 4.9),
                new ScoredAttraction(deckCandidate, TripZone.SHINJUKU, 4.4),
                new ScoredAttraction(parkNow, TripZone.SHINJUKU, 4.8)));   // 이미 일정에 있다

        use(itinerary(List.of(), List.of()));

        TravelTimeService travel = new TravelTimeService(new TravelProperties(), null);
        service = new ItineraryStopEditService(tripRepository, mock(TripPreferenceRepository.class),
                itineraryRepository, stopRepository, attractionRepository, restaurantRepository,
                locator, scorer, travel, new TravelProperties(), new DayScheduler(travel), typeLabels, lock,
                mock(ReasonContextLoader.class), transactionManager);
    }

    /**
     * DAY1: 공원(1) → 점심(2) → 박물관(3) → 저녁(4) → 전망대(5) / DAY2: 둘째 날 장소(6) → 저녁(7)
     * 괄호 안은 항목 id. 저장된 "같은 음식" 표시는 모두 false로 시작한다.
     */
    private Itinerary itinerary(List<DroppedStop> dropped, List<String> warnings) throws Exception {
        ScheduledDay day1 = day(1, List.of(
                attractionStop(parkNow, "09:54", "11:09", 75),
                mealStopWithAlternatives(StopType.LUNCH, lunch, List.of(), "11:33", "12:33"),
                attractionStop(museumNow, "13:02", "14:32", 90),
                mealStopWithAlternatives(StopType.DINNER, dinner, List.of(), "18:00", "19:30"),
                attractionStop(deckNow, "19:58", "20:58", 60)), dropped, warnings);
        ScheduledDay day2 = day(2, List.of(
                        attractionStop(dayTwoSpot, "10:00", "11:15", 75),
                        mealStopWithAlternatives(StopType.DINNER, dinner, List.of(), "18:00", "19:30")),
                List.of(), List.of());
        Map<Long, Attraction> attractions = Map.of(11L, parkNow, 12L, museumNow, 13L, deckNow, 14L, dayTwoSpot);
        Map<Long, Restaurant> restaurants = Map.of(21L, lunch, 22L, dinner);
        Itinerary itinerary = ItineraryMapper.toEntity(trip, 1, 9.0, List.of(day1, day2),
                List.of(window("09:30", "22:00"), window("09:30", "22:00")),
                Map.of(1, "하루1 설명", 2, "하루2 설명"), attractions::get, restaurants::get);
        setId(itinerary, 100L);
        long id = 1;
        for (ItineraryDay day : itinerary.getDays()) {
            for (ItineraryStop stop : day.getStops()) {
                setId(stop, id++);
            }
        }
        return itinerary;
    }

    /** 이 일정을 최신 버전으로 쓰고, 항목 id로 찾을 수 있게 한다 */
    private void use(Itinerary itinerary) {
        latest = itinerary;
        when(itineraryRepository.findFirstByTripIdOrderByVersionNoDesc(TRIP_ID)).thenReturn(Optional.of(itinerary));
        for (ItineraryDay day : itinerary.getDays()) {
            for (ItineraryStop stop : day.getStops()) {
                when(stopRepository.findById(stop.getId())).thenReturn(Optional.of(stop));
            }
        }
    }

    private static void setId(Object entity, long id) throws Exception {
        Field field = entity.getClass().getDeclaredField("id");
        field.setAccessible(true);
        field.set(entity, id);
    }

    private Itinerary savedItinerary() {
        ArgumentCaptor<Itinerary> captor = ArgumentCaptor.forClass(Itinerary.class);
        verify(itineraryRepository).saveAndFlush(captor.capture());
        return captor.getValue();
    }

    private static List<String> names(ItineraryDay day) {
        return day.getStops().stream()
                .map(s -> s.getAttraction() != null ? s.getAttraction().getName() : s.getRestaurant().getName())
                .toList();
    }

    /** 순서대로 이어지는지 (앞 항목이 끝난 뒤에 다음 항목에 도착) */
    private static void assertTimesFlow(ItineraryDay day) {
        List<ItineraryStop> stops = day.getStops();
        for (int i = 1; i < stops.size(); i++) {
            assertThat(stops.get(i).getArrivalTime()).isAfter(stops.get(i - 1).getDepartureTime());
        }
        assertThat(stops).extracting(ItineraryStop::getStopOrder)
                .containsExactlyElementsOf(java.util.stream.IntStream.rangeClosed(1, stops.size()).boxed().toList());
    }

    // ── 삭제 ──

    @Test
    void 관광지를_지우면_남은_순서로_시각을_다시_계산해_EDITED로_저장한다() {
        service.deleteStop(USER_ID, TRIP_ID, 3L);

        Itinerary saved = savedItinerary();
        assertThat(saved.getVersionNo()).isEqualTo(2);
        assertThat(saved.getSource()).isEqualTo(ItinerarySource.EDITED);
        assertThat(saved.getChangeNote()).isEqualTo("DAY1 관광지 삭제: 지금 박물관");

        ItineraryDay day1 = saved.getDays().get(0);
        assertThat(names(day1)).containsExactly("지금 공원", "점심집", "저녁집", "지금 전망대");
        assertTimesFlow(day1);
        assertThat(day1.getDescription()).isNull();                              // 장소가 달라져서 설명은 비운다
        assertThat(saved.getDays().get(1).getDescription()).isEqualTo("하루2 설명");   // 다른 날은 그대로
        assertThat(trip.getStatus()).isEqualTo(TripStatus.EDITING);
    }

    @Test
    void 점심을_지우면_그_식당의_정기_휴일_안내도_함께_지운다() throws Exception {
        use(itinerary(List.of(), List.of("점심집은(는) 이 날이 정기 휴일이에요. 영업하는지 확인해주세요.", "다른 안내")));

        service.deleteStop(USER_ID, TRIP_ID, 2L);

        ItineraryDay day1 = savedItinerary().getDays().get(0);
        assertThat(names(day1)).containsExactly("지금 공원", "지금 박물관", "저녁집", "지금 전망대");
        assertThat(day1.getWarnings()).contains("다른 안내").noneMatch(w -> w.startsWith("점심집"));
        assertThat(savedItinerary().getChangeNote()).isEqualTo("DAY1 점심 삭제: 점심집");
    }

    @Test
    void 끼니를_지우면_뒤_끼니의_같은_음식_표시를_다시_판단한다() {
        // 지우기 전: 점심(라멘) → 저녁(양식) → 둘째 날 저녁(양식). 첫날 저녁을 지우면 둘째 날 저녁의 앞 끼니는 라멘이다
        service.deleteStop(USER_ID, TRIP_ID, 4L);

        Itinerary saved = savedItinerary();
        assertThat(saved.getDays().get(1).getStops().get(1).isGenreRepeated()).isFalse();
    }

    @Test
    void 끼니를_지워서_같은_음식이_이어지면_표시한다() {
        // 첫날 점심(라멘)을 지우면 첫날 저녁(양식) 다음 둘째 날 저녁(양식)이 같은 음식이 된다
        service.deleteStop(USER_ID, TRIP_ID, 2L);

        Itinerary saved = savedItinerary();
        assertThat(saved.getDays().get(0).getStops().get(2).isGenreRepeated()).isFalse();   // 첫날 저녁
        assertThat(saved.getDays().get(1).getStops().get(1).isGenreRepeated()).isTrue();    // 둘째 날 저녁
    }

    @Test
    void 하루에_하나뿐인_항목은_지울_수_없다() throws Exception {
        ScheduledDay only = day(1, List.of(attractionStop(parkNow, "10:00", "11:15", 75)), List.of(), List.of());
        Itinerary single = ItineraryMapper.toEntity(trip, 1, 9.0, List.of(only), List.of(window("09:30", "22:00")),
                Map.of(), Map.of(11L, parkNow)::get, Map.<Long, Restaurant>of()::get);
        setId(single, 100L);
        setId(single.getDays().get(0).getStops().get(0), 1L);
        use(single);

        assertThatThrownBy(() -> service.deleteStop(USER_ID, TRIP_ID, 1L)).isInstanceOf(IllegalArgumentException.class);
        verify(itineraryRepository, never()).saveAndFlush(any());
    }

    @Test
    void 옛_버전의_항목을_지우려_하면_409() throws Exception {
        Itinerary old = itinerary(List.of(), List.of());
        setId(old, 99L);
        ItineraryStop oldStop = old.getDays().get(0).getStops().get(0);
        setId(oldStop, 50L);
        when(stopRepository.findById(50L)).thenReturn(Optional.of(oldStop));

        assertThatThrownBy(() -> service.deleteStop(USER_ID, TRIP_ID, 50L)).isInstanceOf(ConflictException.class);
    }

    @Test
    void 없는_항목이나_남의_여행은_404() {
        assertThatThrownBy(() -> service.deleteStop(USER_ID, TRIP_ID, 999L)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.deleteStop(999L, TRIP_ID, 3L)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void 다른_요청이_일정을_고치는_중이면_409() {
        lock.tryAcquire(TRIP_ID);

        assertThatThrownBy(() -> service.deleteStop(USER_ID, TRIP_ID, 3L)).isInstanceOf(ConflictException.class);
    }

    // ── 순서 변경 ──

    @Test
    void 순서를_바꾸면_그_순서로_시각을_다시_계산해_저장한다() {
        service.reorder(USER_ID, TRIP_ID, 1, List.of(3L, 2L, 1L, 4L, 5L), 1);

        Itinerary saved = savedItinerary();
        assertThat(saved.getChangeNote()).isEqualTo("DAY1 순서 변경");
        ItineraryDay day1 = saved.getDays().get(0);
        assertThat(names(day1)).containsExactly("지금 박물관", "점심집", "지금 공원", "저녁집", "지금 전망대");
        assertThat(day1.getStops().get(0).getStayMinutes()).isEqualTo(90);   // 체류 시간은 장소를 따라간다
        assertTimesFlow(day1);
        assertThat(names(saved.getDays().get(1))).containsExactly("둘째 날 장소", "저녁집");
    }

    @Test
    void 시간이_안_맞는_순서도_막지_않고_안내만_한다() {
        // 점심을 저녁 뒤로 보내면 점심이 13:30을 넘는다
        service.reorder(USER_ID, TRIP_ID, 1, List.of(1L, 3L, 4L, 2L, 5L), null);

        ItineraryDay day1 = savedItinerary().getDays().get(0);
        assertThat(day1.getStops()).hasSize(5);   // 아무것도 빼지 않는다
        assertThat(day1.getWarnings()).contains("점심 시간이 13:30을 넘겼어요.");
    }

    @Test
    void 그날_항목을_빠짐없이_한_번씩_보내지_않으면_400() {
        assertThatThrownBy(() -> service.reorder(USER_ID, TRIP_ID, 1, List.of(1L, 2L, 3L, 4L), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.reorder(USER_ID, TRIP_ID, 1, List.of(1L, 1L, 2L, 3L, 4L), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.reorder(USER_ID, TRIP_ID, 1, List.of(1L, 2L, 3L, 4L, 6L), null))
                .isInstanceOf(IllegalArgumentException.class);   // 다른 날의 항목
    }

    @Test
    void 지금과_같은_순서면_400() {
        assertThatThrownBy(() -> service.reorder(USER_ID, TRIP_ID, 1, List.of(1L, 2L, 3L, 4L, 5L), null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 화면이_옛_버전을_보고_있으면_409() {
        assertThatThrownBy(() -> service.reorder(USER_ID, TRIP_ID, 1, List.of(3L, 2L, 1L, 4L, 5L), 0))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void 옛_버전의_항목_id로_순서를_보내면_409() throws Exception {
        Itinerary old = itinerary(List.of(), List.of());
        setId(old, 99L);
        ItineraryStop oldStop = old.getDays().get(0).getStops().get(0);
        setId(oldStop, 50L);
        when(stopRepository.findById(50L)).thenReturn(Optional.of(oldStop));

        assertThatThrownBy(() -> service.reorder(USER_ID, TRIP_ID, 1, List.of(50L, 2L, 3L, 4L, 5L), null))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void 없는_날짜는_404() {
        assertThatThrownBy(() -> service.reorder(USER_ID, TRIP_ID, 9, List.of(1L), null))
                .isInstanceOf(NotFoundException.class);
    }

    // ── 관광지 추가 ──

    @Test
    void 추가_후보는_같은_지역의_안_쓴_관광지만_점수_높은_순이다() {
        // 맨 뒤(야경 뒤)에 넣는 경우: 저녁 전 대기 시간에 흡수되지 않으므로 그날이 늦게 끝난다
        AddAttractionCandidatesResponseDto response = service.addCandidates(USER_ID, TRIP_ID, 1, 5);

        assertThat(response.dayNumber()).isEqualTo(1);
        assertThat(response.position()).isEqualTo(5);
        assertThat(response.broadened()).isFalse();
        // 같은 지역이 먼저, 그 뒤에 같은 도시의 다른 지역(33) (12-02)
        assertThat(response.candidates()).extracting(CandidateDto::id).containsExactly(31L, 32L, 34L, 36L, 33L);
        assertThat(response.candidates()).allMatch(c -> c.shiftMinutes() > 0);
        assertThat(response.candidates()).extracting(CandidateDto::sameZone).containsExactly(true, true, true, true, false);
    }

    @Test
    void 같은_지역_후보가_적으면_넣을_자리_근처_3km_안의_다른_지역도_준다() {
        when(scorer.score(any(), any(), any(), any(), any())).thenReturn(List.of(
                new ScoredAttraction(nearPark, TripZone.SHINJUKU, 4.6),
                new ScoredAttraction(otherZone, TripZone.ASAKUSA_UENO, 4.9)));

        // 둘째 날 장소 바로 뒤: 다른 지역 장소가 바로 옆이다
        AddAttractionCandidatesResponseDto nearby = service.addCandidates(USER_ID, TRIP_ID, 2, 1);
        assertThat(nearby.candidates()).extracting(CandidateDto::id).containsExactly(31L, 33L);
        assertThat(nearby.broadened()).isTrue();

        // 첫날 맨 앞(기준: 첫 장소인 공원): 다른 지역 장소는 3km보다 멀다
        AddAttractionCandidatesResponseDto far = service.addCandidates(USER_ID, TRIP_ID, 1, 0);
        assertThat(far.candidates()).extracting(CandidateDto::id).containsExactly(31L, 33L);   // 먼 곳은 뒤에
        assertThat(far.broadened()).isFalse();
    }

    @Test
    void 관광지를_넣으면_그_자리에_들어가고_시간이_부족해_뺀_곳_목록에서_지운다() throws Exception {
        use(itinerary(List.of(new DroppedStop("가까운 공원", DropReason.TIME_SHORTAGE)), List.of()));

        service.addAttraction(USER_ID, TRIP_ID, 1, 31L, 1, 1);

        Itinerary saved = savedItinerary();
        assertThat(saved.getChangeNote()).isEqualTo("DAY1 관광지 추가: 가까운 공원");
        ItineraryDay day1 = saved.getDays().get(0);
        assertThat(names(day1)).containsExactly("지금 공원", "가까운 공원", "점심집", "지금 박물관", "저녁집", "지금 전망대");
        ItineraryStop added = day1.getStops().get(1);
        assertThat(added.getType()).isEqualTo(StopType.ATTRACTION);
        assertThat(added.getStayMinutes()).isEqualTo(75);   // 공원 체류 시간 (보통 속도)
        assertThat(added.getAlternativeRestaurantIds()).isEmpty();
        assertTimesFlow(day1);
        assertThat(day1.getDropped()).extracting(DroppedPlace::getName).doesNotContain("가까운 공원");
    }

    @Test
    void 맨_뒤에도_넣을_수_있다() {
        service.addAttraction(USER_ID, TRIP_ID, 2, 31L, 2, null);

        assertThat(names(savedItinerary().getDays().get(1))).containsExactly("둘째 날 장소", "저녁집", "가까운 공원");
    }

    @Test
    void 같은_도시의_먼_다른_지역_관광지도_목록에서_골라_넣을_수_있다() {
        // 첫날 맨 앞: 다른 지역 장소(33)는 3km 밖이지만 목록 뒤쪽에 보이므로 넣을 수 있다 (12-02)
        service.addAttraction(USER_ID, TRIP_ID, 1, 33L, 0, null);

        assertThat(names(savedItinerary().getDays().get(0)).get(0)).isEqualTo("다른 지역 장소");
    }

    @Test
    void 후보가_아닌_관광지는_넣을_수_없다() {
        // 이미 일정에 있는 곳
        assertThatThrownBy(() -> service.addAttraction(USER_ID, TRIP_ID, 1, 11L, 1, null))
                .isInstanceOf(IllegalArgumentException.class);
        verify(itineraryRepository, never()).saveAndFlush(any());
    }

    @Test
    void 넣을_자리가_범위를_벗어나면_400() {
        assertThatThrownBy(() -> service.addAttraction(USER_ID, TRIP_ID, 1, 31L, 6, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.addCandidates(USER_ID, TRIP_ID, 1, -1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 관광지를_넣을_때도_옛_버전을_보고_있으면_409() {
        assertThatThrownBy(() -> service.addAttraction(USER_ID, TRIP_ID, 1, 31L, 1, 0))
                .isInstanceOf(ConflictException.class);
    }

    // ── 대중교통 경로 고르기 (11-29) ──

    private static com.example.japantravelplanner.itinerary.transit.TransitPlan plan(String line) {
        return new com.example.japantravelplanner.itinerary.transit.TransitPlan("A역", null, 100, "B역", null, 100,
                List.of(new com.example.japantravelplanner.itinerary.transit.TransitPlan.Segment(
                        line, "subway", null, null, null, "A역", null, "B역", null, 3)));
    }

    /** 첫 항목이 대중교통으로 가는 일정 + 어느 구간이든 경로 두 개를 주는 찾기 */
    private void useTransitDay() throws Exception {
        trip.setAccommodationLocation(GF.createPoint(new Coordinate(139.7020, 35.6951)));   // 첫 구간이 숙소에서 출발
        ScheduledStop byTrain = new ScheduledStop(StopType.ATTRACTION, new ScoredAttraction(parkNow, TripZone.SHINJUKU, 4.5),
                null, java.time.LocalTime.of(10, 0), java.time.LocalTime.of(11, 15), 75, 0,
                new TravelLeg(20, 4000, LegMode.TRANSIT, false));
        Itinerary it = ItineraryMapper.toEntity(trip, 1, 9.0, List.of(day(1, List.of(byTrain,
                        mealStopWithAlternatives(StopType.LUNCH, lunch, List.of(), "11:40", "12:40")), List.of(), List.of())),
                List.of(window("09:30", "22:00")), Map.of(), Map.of(11L, parkNow)::get, Map.of(21L, lunch)::get);
        setId(it, 100L);
        setId(it.getDays().get(0).getStops().get(0), 1L);
        setId(it.getDays().get(0).getStops().get(1), 2L);
        use(it);
        var options = List.of(
                new com.example.japantravelplanner.itinerary.transit.TransitGuide.RouteOption("RECOMMENDED", "추천 · 직통", plan("丸ノ内線")),
                new com.example.japantravelplanner.itinerary.transit.TransitGuide.RouteOption("LESS_WALK", "덜 걷는 길 · 직통", plan("都営新宿線")));
        ItineraryResponseDto.TransitLookup lookup = new ItineraryResponseDto.TransitLookup() {
            public Optional<com.example.japantravelplanner.itinerary.transit.TransitPlan> plan(double a, double b, double c, double d) {
                return Optional.of(options.get(0).route());
            }

            public List<com.example.japantravelplanner.itinerary.transit.TransitGuide.RouteOption> options(double a, double b, double c, double d) {
                return options;
            }
        };
        var guide = mock(com.example.japantravelplanner.itinerary.transit.TransitGuide.class);
        when(guide.lookup()).thenReturn(lookup);
        service.setTransitGuide(guide);
    }

    @Test
    void 경로를_고르면_새_버전_없이_지금_버전에_저장하고_그_경로를_보여준다() throws Exception {
        useTransitDay();
        String key = plan("都営新宿線").key();

        ItineraryResponseDto response = service.chooseTransit(USER_ID, TRIP_ID, 1L, key);

        ItineraryResponseDto.TravelDto travel = response.days().get(0).stops().get(0).travel();
        assertThat(travel.routeKey()).isEqualTo(key);
        assertThat(travel.route().segments().get(0).line()).isEqualTo("都営新宿線");
        assertThat(travel.routeOptions()).extracting(ItineraryResponseDto.RouteOptionDto::kind)
                .containsExactly("RECOMMENDED", "LESS_WALK");
        assertThat(latest.getDays().get(0).getStops().get(0).getTransitChoice()).isEqualTo(key);
        assertThat(response.version()).isEqualTo(1);
        verify(itineraryRepository, never()).saveAndFlush(any());
    }

    @Test
    void 비워서_보내면_추천으로_되돌린다() throws Exception {
        useTransitDay();
        service.chooseTransit(USER_ID, TRIP_ID, 1L, plan("都営新宿線").key());

        ItineraryResponseDto response = service.chooseTransit(USER_ID, TRIP_ID, 1L, " ");

        assertThat(latest.getDays().get(0).getStops().get(0).getTransitChoice()).isNull();
        assertThat(response.days().get(0).stops().get(0).travel().route().segments().get(0).line()).isEqualTo("丸ノ内線");
    }

    @Test
    void 당일치기_경로_고르기는_갈_때_올_때만_받고_당일치기가_아닌_날은_400() throws Exception {
        assertThatThrownBy(() -> service.chooseTransfer(USER_ID, TRIP_ID, 1, "CHECKOUT", null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("DAY_TRIP_GO");
        // 공항 ↔ 숙소는 받지만 (12-05) 이 여행엔 비행기 시각이 없어 그 이동이 없다
        assertThatThrownBy(() -> service.chooseTransfer(USER_ID, TRIP_ID, 1, "AIRPORT_TO_HOTEL", null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("그 이동이 없어요");
        assertThatThrownBy(() -> service.chooseTransfer(USER_ID, TRIP_ID, 1, "DAY_TRIP_GO", null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("그 이동이 없어요");
        assertThatThrownBy(() -> service.chooseTransfer(USER_ID, TRIP_ID, 1, "DAY_TRIP_GO", "A:x>y"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("고를 수 있는 경로가 아니에요");
        verify(itineraryRepository, never()).saveAndFlush(any());
    }

    @Test
    void 후보에_없는_경로나_걸어가는_구간은_고를_수_없다() throws Exception {
        useTransitDay();
        assertThatThrownBy(() -> service.chooseTransit(USER_ID, TRIP_ID, 1L, "없는 노선:A>B"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("고를 수 있는 경로가 아니에요");
        // 점심은 걸어간다
        assertThatThrownBy(() -> service.chooseTransit(USER_ID, TRIP_ID, 2L, plan("丸ノ内線").key()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("대중교통으로 가지 않아서");
    }

    // ── 장소 넣기·바꾸기·옮기기 (11-29, 7·8단계 공통) ──

    private static Attraction tokyoSpot(long id, String name, double lat, double lng) {
        return Attraction.builder().id(id).name(name).types("tourist_attraction").city(com.example.japantravelplanner.trip.region.City.TOKYO)
                .location(GF.createPoint(new Coordinate(lng, lat))).build();
    }

    private static com.example.japantravelplanner.itinerary.dto.PlaceStopRequestDto ours(String kind, long id, String stopType, int position) {
        return new com.example.japantravelplanner.itinerary.dto.PlaceStopRequestDto("OUR_DATA", kind, id, null, stopType, position, null, null);
    }

    @Test
    void 검색에서_고른_관광지는_후보가_아니어도_권역_안이면_넣는다() {
        Attraction far = tokyoSpot(41, "검색한 박물관", 35.6605, 139.7390);
        when(attractionRepository.findById(41L)).thenReturn(Optional.of(far));

        service.addPlace(USER_ID, TRIP_ID, 1, ours("ATTRACTION", 41, null, 1));

        ItineraryDay day1 = savedItinerary().getDays().get(0);
        assertThat(names(day1)).containsExactly("지금 공원", "검색한 박물관", "점심집", "지금 박물관", "저녁집", "지금 전망대");
        assertTimesFlow(day1);
        assertThat(savedItinerary().getChangeNote()).isEqualTo("DAY1 관광지 추가: 검색한 박물관");
    }

    @Test
    void 이미_있는_관광지_권역_밖_민감_장소는_넣지_않는다() {
        when(attractionRepository.findById(11L)).thenReturn(Optional.of(
                Attraction.builder().id(11L).name("지금 공원").city(com.example.japantravelplanner.trip.region.City.TOKYO)
                        .location(GF.createPoint(new Coordinate(139.71, 35.68))).build()));
        Attraction osaka = Attraction.builder().id(42L).name("大阪城").city(com.example.japantravelplanner.trip.region.City.OSAKA)
                .location(GF.createPoint(new Coordinate(135.52, 34.68))).build();
        when(attractionRepository.findById(42L)).thenReturn(Optional.of(osaka));
        Attraction yasukuni = tokyoSpot(43, "靖國神社", 35.694, 139.743);
        when(attractionRepository.findById(43L)).thenReturn(Optional.of(yasukuni));

        assertThatThrownBy(() -> service.addPlace(USER_ID, TRIP_ID, 1, ours("ATTRACTION", 11, null, 0))).hasMessageContaining("이미 일정에");
        assertThatThrownBy(() -> service.addPlace(USER_ID, TRIP_ID, 1, ours("ATTRACTION", 42, null, 0))).hasMessageContaining("권역 밖");
        assertThatThrownBy(() -> service.addPlace(USER_ID, TRIP_ID, 1, ours("ATTRACTION", 43, null, 0))).hasMessageContaining("추천하지 않는");
        verify(itineraryRepository, never()).saveAndFlush(any());
    }

    @Test
    void 식당은_점심인지_저녁인지_정해야_하고_카페는_카페_자리로() {
        Restaurant cafe = Restaurant.builder().id(51L).name("검색한 카페").genre("カフェ")
                .city(com.example.japantravelplanner.trip.region.City.TOKYO)
                .location(GF.createPoint(new Coordinate(139.705, 35.69))).build();
        when(restaurantRepository.findById(51L)).thenReturn(Optional.of(cafe));
        assertThatThrownBy(() -> service.addPlace(USER_ID, TRIP_ID, 1, ours("RESTAURANT", 51, null, 3)))
                .hasMessageContaining("점심인지 저녁인지");
        assertThatThrownBy(() -> service.addPlace(USER_ID, TRIP_ID, 1, ours("CAFE", 51, "ATTRACTION", 3)))
                .hasMessageContaining("관광지 자리");

        service.addPlace(USER_ID, TRIP_ID, 1, ours("CAFE", 51, null, 3));

        ItineraryDay day1 = savedItinerary().getDays().get(0);
        ItineraryStop added = day1.getStops().get(3);
        assertThat(added.getType()).isEqualTo(StopType.CAFE);
        assertThat(added.getStayMinutes()).isEqualTo(40);
        assertTimesFlow(day1);
    }

    @Test
    void 링크로_찾은_구글_장소를_넣으면_장소_id와_표시_이름_좌표를_저장한다() {
        var cache = new com.example.japantravelplanner.place.LinkPlaceCache(java.time.Clock.systemUTC());
        var item = new com.example.japantravelplanner.place.PlaceItem("CAFE", "GOOGLE", null, "ChIJ_cafe", "喫茶ソワレ", "킷사 소와레",
                null, null, "cafe", null, null, null, null, null, null, false, null, "東京都", 35.6905, 139.7010);
        cache.put(USER_ID, new com.example.japantravelplanner.place.PlaceLinkService.LinkPlace(item,
                new com.example.japantravelplanner.place.PlaceCheck(true, List.of(), List.of("숙소에서 약 25km 떨어져 있어요."), "CAFE")));
        service.setLinkPlaces(cache);

        ItineraryResponseDto response = service.addPlace(USER_ID, TRIP_ID, 1,
                new com.example.japantravelplanner.itinerary.dto.PlaceStopRequestDto("GOOGLE", "CAFE", null, "ChIJ_cafe", null, 2, 30, null));

        ItineraryStop added = savedItinerary().getDays().get(0).getStops().get(2);
        assertThat(added.isGooglePlace()).isTrue();
        assertThat(added.getPlaceName()).isEqualTo("喫茶ソワレ");
        assertThat(added.getPlaceLat()).isEqualTo(35.6905);
        assertThat(added.getStayMinutes()).isEqualTo(30);
        var stop = response.days().get(0).stops().get(2);
        assertThat(stop.place().placeId()).isEqualTo("ChIJ_cafe");
        assertThat(stop.nameKo()).isEqualTo("킷사 소와레");
        assertThat(savedItinerary().getDays().get(0).getWarnings()).anyMatch(w -> w.contains("25km"));
        // 링크를 확인하지 않은 장소 id 는 받지 않는다
        assertThatThrownBy(() -> service.addPlace(USER_ID, TRIP_ID, 1,
                new com.example.japantravelplanner.itinerary.dto.PlaceStopRequestDto("GOOGLE", "CAFE", null, "ChIJ_other", null, 2, null, null)))
                .hasMessageContaining("링크를 다시");
    }

    @Test
    void 점심을_검색한_식당으로_바꾸면_바꾼_식당은_다시_추천하지_않는다() {
        Restaurant soba = Restaurant.builder().id(52L).name("검색한 소바집").genre("そば")
                .city(com.example.japantravelplanner.trip.region.City.TOKYO)
                .location(GF.createPoint(new Coordinate(139.706, 35.691))).build();
        when(restaurantRepository.findById(52L)).thenReturn(Optional.of(soba));

        service.replacePlace(USER_ID, TRIP_ID, 2L, ours("RESTAURANT", 52, null, 0));

        ItineraryDay day1 = savedItinerary().getDays().get(0);
        assertThat(names(day1)).containsExactly("지금 공원", "검색한 소바집", "지금 박물관", "저녁집", "지금 전망대");
        assertThat(day1.getStops().get(1).getType()).isEqualTo(StopType.LUNCH);   // 역할은 그대로
        assertThat(trip.getExcludedRestaurantIds()).contains(21L);
        assertThat(savedItinerary().getChangeNote()).isEqualTo("DAY1 점심: 점심집 → 검색한 소바집");
    }

    @Test
    void 다른_날로_옮기면_두_날_모두_다시_계산한다() {
        service.moveStop(USER_ID, TRIP_ID, 3L, 2, 0, null);

        Itinerary saved = savedItinerary();
        assertThat(names(saved.getDays().get(0))).containsExactly("지금 공원", "점심집", "저녁집", "지금 전망대");
        assertThat(names(saved.getDays().get(1))).containsExactly("지금 박물관", "둘째 날 장소", "저녁집");
        assertTimesFlow(saved.getDays().get(0));
        assertTimesFlow(saved.getDays().get(1));
        assertThat(saved.getChangeNote()).isEqualTo("DAY1 → DAY2 옮기기: 지금 박물관");
    }

    @Test
    void 같은_날_안에서_옮기기는_순서_바꾸기() {
        service.moveStop(USER_ID, TRIP_ID, 5L, 1, 0, null);
        assertThat(names(savedItinerary().getDays().get(0))).containsExactly("지금 전망대", "지금 공원", "점심집", "지금 박물관", "저녁집");
    }

    @Test
    void 하루에_하나_남은_장소는_다른_날로_옮길_수_없다() throws Exception {
        service.moveStop(USER_ID, TRIP_ID, 6L, 1, 0, null);   // DAY2 의 첫 항목을 DAY1 로
        Itinerary moved = savedItinerary();
        long id = 100;
        for (ItineraryDay day : moved.getDays()) for (ItineraryStop stop : day.getStops()) setId(stop, id++);
        use(moved);
        Long last = moved.getDays().get(1).getStops().get(0).getId();

        assertThatThrownBy(() -> service.moveStop(USER_ID, TRIP_ID, last, 1, 0, null))
                .hasMessageContaining("하나는 있어야");
        assertThatThrownBy(() -> service.moveStop(USER_ID, TRIP_ID, 100L, 2, 9, null))
                .hasMessageContaining("자리가 올바르지");
    }

    // ── 머무는 시간·동선 정리·직접 짜기 (11-29) ──

    @Test
    void 머무는_시간을_바꾸면_그날_시각을_다시_계산한다() {
        service.setStay(USER_ID, TRIP_ID, 1L, 150, null);

        Itinerary saved = savedItinerary();
        ItineraryStop park = saved.getDays().get(0).getStops().get(0);
        assertThat(park.getStayMinutes()).isEqualTo(150);
        assertThat(java.time.Duration.between(park.getArrivalTime(), park.getDepartureTime()).toMinutes()).isEqualTo(150);
        assertTimesFlow(saved.getDays().get(0));
        assertThat(saved.getChangeNote()).isEqualTo("DAY1 머무는 시간: 지금 공원 150분");
    }

    @Test
    void 머무는_시간은_10분에서_600분_사이() {
        assertThatThrownBy(() -> service.setStay(USER_ID, TRIP_ID, 1L, 5, null)).hasMessageContaining("10분에서 600분");
        assertThatThrownBy(() -> service.setStay(USER_ID, TRIP_ID, 1L, 601, null)).hasMessageContaining("10분에서 600분");
        verify(itineraryRepository, never()).saveAndFlush(any());
    }

    @Test
    void 동선_정리는_식당_자리는_두고_그_사이_관광지만_가장_짧게() throws Exception {
        // 먼 박물관 → 지금 공원 → 가까운 공원 → 점심 → 지금 전망대 (숙소는 신주쿠, 먼 박물관은 남동쪽 멀리)
        ScheduledDay messy = day(1, List.of(
                attractionStop(farMuseum, "09:54", "11:09", 75),
                attractionStop(parkNow, "11:30", "12:30", 60),
                attractionStop(nearPark, "12:40", "13:40", 60),
                mealStopWithAlternatives(StopType.LUNCH, lunch, List.of(), "14:00", "15:00"),
                attractionStop(deckNow, "15:30", "16:30", 60)), List.of(), List.of());
        Itinerary itinerary = ItineraryMapper.toEntity(trip, 1, 9.0, List.of(messy), List.of(window("09:30", "22:00")),
                Map.of(), Map.of(32L, farMuseum, 11L, parkNow, 31L, nearPark, 13L, deckNow)::get,
                Map.of(21L, lunch)::get);
        setId(itinerary, 100L);
        long id = 1;
        for (ItineraryStop stop : itinerary.getDays().get(0).getStops()) setId(stop, id++);
        use(itinerary);

        service.optimize(USER_ID, TRIP_ID, 1, null);

        Itinerary saved = savedItinerary();
        List<String> names = names(saved.getDays().get(0));
        assertThat(names.get(3)).isEqualTo("점심집");          // 식당 자리는 그대로
        assertThat(names.get(4)).isEqualTo("지금 전망대");
        assertThat(names.subList(0, 3)).containsExactlyInAnyOrder("먼 박물관", "지금 공원", "가까운 공원");
        assertThat(names.get(0)).isNotEqualTo("먼 박물관");     // 숙소에서 먼 곳부터 가지 않는다
        assertTimesFlow(saved.getDays().get(0));
        assertThat(saved.getChangeNote()).isEqualTo("DAY1 동선 정리");
    }

    @Test
    void 이미_가장_짧은_순서면_동선_정리는_400() {
        assertThatThrownBy(() -> service.optimize(USER_ID, TRIP_ID, 2, null)).hasMessageContaining("이미 가장 짧은");
        verify(itineraryRepository, never()).saveAndFlush(any());
    }

    @Test
    void 가장_짧은_순서_계산() {
        // 한 줄 위의 점: 0(출발) … 3 1 2 를 고정 X 앞뒤로
        java.util.function.Function<Integer, com.example.japantravelplanner.itinerary.travel.TravelPoint> point =
                i -> new com.example.japantravelplanner.itinerary.travel.TravelPoint("p" + i, 35.0, 135.0 + Math.abs(i) * 0.01);
        var start = new com.example.japantravelplanner.itinerary.travel.TravelPoint("start", 35.0, 135.0);
        // 음수는 고정(식당). 3,1,2 → 1,2,3 / 고정 -4 뒤 6,5 → 5,6
        List<Integer> result = ItineraryStopEditService.shortestOrder(List.of(3, 1, 2, -4, 6, 5), start, i -> i < 0, point);
        assertThat(result).containsExactly(1, 2, 3, -4, 5, 6);
    }

    @Test
    void 직접_짜기에서는_하루의_마지막_항목도_지울_수_있다() throws Exception {
        trip.setPlanMode(com.example.japantravelplanner.trip.entity.PlanMode.MANUAL);
        ScheduledDay only = day(1, List.of(attractionStop(parkNow, "10:00", "11:15", 75)), List.of(), List.of());
        Itinerary single = ItineraryMapper.toEntity(trip, 1, 9.0, List.of(only), List.of(window("09:30", "22:00")),
                Map.of(), Map.of(11L, parkNow)::get, Map.<Long, Restaurant>of()::get);
        setId(single, 100L);
        setId(single.getDays().get(0).getStops().get(0), 1L);
        use(single);

        service.deleteStop(USER_ID, TRIP_ID, 1L);

        assertThat(savedItinerary().getDays().get(0).getStops()).isEmpty();
    }

    @Test
    void 직접_짜기에서_넣으면_그날_시작_시각과_지역을_장소에_맞춰_다시_정한다() {
        trip.setPlanMode(com.example.japantravelplanner.trip.entity.PlanMode.MANUAL);
        service.moveStop(USER_ID, TRIP_ID, 6L, 1, 0, null);   // 아사쿠사 쪽 장소를 DAY1 맨 앞으로

        Itinerary saved = savedItinerary();
        ItineraryDay day1 = saved.getDays().get(0);
        assertThat(day1.getZone()).isEqualTo(TripZone.nearest(35.7140, 139.7860).orElseThrow());
        assertTimesFlow(day1);
        assertThat(saved.getDays().get(1).getStops()).extracting(ItineraryStop::getType).containsExactly(StopType.DINNER);
    }

    @Test
    void 빈_날에도_넣을_관광지_후보를_준다() throws Exception {
        trip.setPlanMode(com.example.japantravelplanner.trip.entity.PlanMode.MANUAL);
        ScheduledDay empty = day(1, List.of(), List.of(), List.of());
        Itinerary blank = ItineraryMapper.toEntity(trip, 1, 9.0, List.of(empty), List.of(window("09:30", "22:00")),
                Map.of(), Map.<Long, Attraction>of()::get, Map.<Long, Restaurant>of()::get);
        setId(blank, 100L);
        use(blank);

        org.assertj.core.api.Assertions.assertThatCode(() -> service.addCandidates(USER_ID, TRIP_ID, 1, 0)).doesNotThrowAnyException();
    }

    @Test
    void 날_제목을_바꾸면_항목은_그대로_새_버전이고_다른_수정에도_제목이_남는다() {
        service.renameDay(USER_ID, TRIP_ID, 1, " 지브리 파크 ", null);

        Itinerary saved = savedItinerary();
        assertThat(saved.getDays().get(0).getTitle()).isEqualTo("지브리 파크");
        assertThat(saved.getChangeNote()).isEqualTo("DAY1 제목: 지브리 파크");
        assertThat(saved.getDays().get(0).getStops()).hasSize(latest.getDays().get(0).getStops().size());
        assertThat(saved.getDays().stream().skip(1).allMatch(d -> d.getTitle() == null)).isTrue();

        // 제목이 있는 날을 고쳐도 제목은 그대로
        ItineraryDay copied = DayCopies.emptyCopy(saved.getDays().get(0), null, List.of(), List.of());
        assertThat(copied.getTitle()).isEqualTo("지브리 파크");
        assertThatThrownBy(() -> service.renameDay(USER_ID, TRIP_ID, 1, "가".repeat(31), null)).hasMessageContaining("30자");
    }
}

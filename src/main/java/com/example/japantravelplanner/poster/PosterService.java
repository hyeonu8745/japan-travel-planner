package com.example.japantravelplanner.poster;

import com.example.japantravelplanner.global.exception.ConflictException;
import com.example.japantravelplanner.global.exception.NotFoundException;
import com.example.japantravelplanner.global.exception.TooManyRequestsException;
import com.example.japantravelplanner.itinerary.dto.ItineraryResponseDto;
import com.example.japantravelplanner.itinerary.naming.KoreanNameService;
import com.example.japantravelplanner.itinerary.repository.ItineraryRepository;
import com.example.japantravelplanner.itinerary.service.GenerationLock;
import com.example.japantravelplanner.itinerary.service.ItineraryGenerationService;
import com.example.japantravelplanner.trip.entity.Trip;
import com.example.japantravelplanner.trip.repository.TripRepository;
import com.example.japantravelplanner.trip.service.TripAccess;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * 여행 포스터. 앞장 = 일러스트 지도 포스터(이틀씩), 끝 = 상세 일정표 장식 배경 한 장(글자 없음, 프론트가 일정 글자를 올림, 11-22).
 * detailMode TEXT 면 예전처럼 상세 일정표도 이미지 AI가 글자까지 그린다.
 * 한 장에 수십 초가 걸려서 요청은 바로 202로 돌려주고 따로 그린다 → 화면은 GET으로 상태를 확인.
 * 그림 내용(제목·DAY·장소 이름·시각)은 서버가 일정에서 정하고, AI는 그대로 그리기만 한다 (PosterPromptBuilder).
 * 이미지 AI 호출은 트랜잭션 밖. 여행당 하루(한국 시간 자정부터) dailyLimit번.
 */
@Slf4j
@Service
public class PosterService {

    // 관리자는 상한 없음 (11-29). 없으면(테스트) 모두 상한
    private com.example.japantravelplanner.usage.LimitExemption limitExemption;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setLimitExemption(com.example.japantravelplanner.usage.LimitExemption limitExemption) {
        this.limitExemption = limitExemption;
    }

    private boolean exempt(Long userId) {
        return limitExemption != null && limitExemption.isExempt(userId);
    }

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
    private final ItineraryRepository itineraryRepository;
    private final TripPosterRepository posterRepository;
    private final ItineraryGenerationService generationService;
    private final KoreanNameService koreanNames;
    private final PosterImageClient imageClient;
    private final PosterStorage storage;
    private final PosterProperties props;
    private final GenerationLock lock;
    private final Executor executor;
    private final TransactionTemplate readTransaction;
    private final TransactionTemplate writeTransaction;

    /** 그림 그리기는 별도 스레드, 저장은 TransactionTemplate 으로 나눠서 한다 */
    public PosterService(TripRepository tripRepository, ItineraryRepository itineraryRepository,
                         TripPosterRepository posterRepository, ItineraryGenerationService generationService,
                         KoreanNameService koreanNames, PosterImageClient imageClient, PosterStorage storage,
                         PosterProperties props, GenerationLock lock,
                         @Qualifier("posterExecutor") Executor executor,
                         PlatformTransactionManager transactionManager) {
        this.tripRepository = tripRepository;
        this.itineraryRepository = itineraryRepository;
        this.posterRepository = posterRepository;
        this.generationService = generationService;
        this.koreanNames = koreanNames;
        this.imageClient = imageClient;
        this.storage = storage;
        this.props = props;
        this.lock = lock;
        this.executor = executor;
        this.readTransaction = new TransactionTemplate(transactionManager);
        this.readTransaction.setReadOnly(true);
        this.writeTransaction = new TransactionTemplate(transactionManager);
    }

    // ===================== 만들기 =====================

    /** 기본 옵션으로 포스터 만들기 시작 */
    public PosterResponseDto start(Long userId, Long tripId) {
        return start(userId, tripId, null);
    }

    /** 스타일·캐릭터 옵션. 잘못된 값은 잠금·횟수 확인 전에 400 */
    public PosterResponseDto start(Long userId, Long tripId, PosterRequestDto request) {
        PosterOptions options = PosterOptions.from(request);
        if (!props.isEnabled()) throw new ConflictException("지금은 포스터를 만들 수 없어요.");
        if (!lock.tryAcquire(tripId)) {
            throw new ConflictException("일정을 만들거나 고치는 중이에요. 끝난 뒤에 다시 시도해주세요.");
        }
        TripPoster poster;
        try {
            List<com.example.japantravelplanner.trip.region.City> cities = new java.util.ArrayList<>();
            Trip trip = readTransaction.execute(status -> {
                Trip t = TripAccess.owned(tripRepository, userId, tripId);
                // 지도에 넣을 숙소 도시 (숙소 여러 곳이면 모두, 11-29). 트랜잭션 안에서 읽는다
                if (t.hasManyStays()) t.getStays().forEach(s -> cities.add(s.getCity()));
                else cities.add(t.getBaseCity());
                posterRepository.findFirstByTripIdOrderByIdDesc(tripId)
                        .filter(p -> p.getStatus() == PosterStatus.GENERATING && !isStale(p))
                        .ifPresent(p -> {
                            throw new ConflictException("포스터를 그리는 중이에요. 다 그려진 뒤에 다시 만들 수 있어요.");
                        });
                if (remaining(tripId) <= 0 && !exempt(userId)) {
                    throw new TooManyRequestsException("POSTER_TRIP_DAILY", "오늘은 이 여행의 포스터를 더 만들 수 없어요. 내일 다시 시도해주세요.");
                }
                return t;
            });
            // 한국어 이름이 비어 있으면 채운다 (AI, 트랜잭션 밖). 일정이 없으면 404
            ItineraryResponseDto itinerary = koreanNames.fill(generationService.getLatest(userId, tripId));
            List<PosterPromptBuilder.PageSpec> specs = PosterPromptBuilder.build(
                    itinerary, trip.getTitle(), trip.getStartDate(), props, options, cities);

            poster = writeTransaction.execute(status -> {
                TripPoster p = TripPoster.start(TripAccess.owned(tripRepository, userId, tripId), itinerary.version(), props.getModel(),
                        options, LocalDateTime.now());
                specs.forEach(spec -> p.addPage(TripPosterPage.of(spec.pageNo(), spec.kind(), spec.size(), spec.prompt())));
                return posterRepository.save(p);
            });
        } finally {
            lock.release(tripId);
        }

        long posterId = poster.getId();
        log.info("[Poster] 시작 tripId={} posterId={} 일정 v{} {}장", tripId, posterId, poster.getItineraryVersion(),
                poster.getPages().size());
        // 1장을 먼저 그리고, 나머지 장은 1장을 참고 이미지로 붙여 동시에 그린다 (캐릭터·화풍 맞추기, 11-22)
        List<RenderJob> pages = poster.getPages().stream()
                .sorted(java.util.Comparator.comparingInt(TripPosterPage::getPageNo))
                .map(p -> new RenderJob(p.getPageNo(), p.getPrompt(), p.getSize())).toList();
        RenderJob first = pages.get(0);
        // 사용량 기록이 그 사용자·여행으로 남게 문맥을 넘긴다 (11-29)
        CompletableFuture.supplyAsync(com.example.japantravelplanner.usage.UsageContext.supplier(() -> render(tripId, posterId, first, null)), executor)
                .thenCompose(reference -> CompletableFuture.allOf(pages.stream().skip(1)
                        .map(job -> CompletableFuture.runAsync(com.example.japantravelplanner.usage.UsageContext.runnable(() -> render(tripId, posterId, job,
                                props.isReferenceFirstPage() ? reference : null)), executor))
                        .toArray(CompletableFuture[]::new)))
                .whenComplete((r, e) -> finish(posterId));
        return get(userId, tripId);
    }

    /** 그릴 장 하나 (트랜잭션 밖에서 쓰려고 엔티티 대신 값만) */
    private record RenderJob(int pageNo, String prompt, String size) {
    }

    /**
     * 한 장 그리기: 그림 생성 → 파일 저장 → 장 상태 완료. 실패하면 그 장만 실패.
     * reference 가 있으면 참고 이미지로 붙여 그리고, 그게 실패하면 참고 없이 다시 그린다
     * @return 그린 PNG (실패하면 null → 다른 장은 참고 없이 그린다)
     */
    private byte[] render(long tripId, long posterId, RenderJob job, byte[] reference) {
        int pageNo = job.pageNo();
        try {
            byte[] png;
            if (reference != null) {
                try {
                    png = imageClient.edit(job.prompt() + PosterPromptBuilder.REFERENCE_NOTE, job.size(), reference);
                } catch (RuntimeException e) {
                    log.warn("[Poster] {}번 포스터 {}장 참고 이미지 없이 다시 그림: {}", posterId, pageNo, e.getMessage());
                    png = imageClient.generate(job.prompt(), job.size());
                }
            } else {
                png = imageClient.generate(job.prompt(), job.size());
            }
            String path = storage.save(tripId, posterId, pageNo, png);
            updatePage(posterId, pageNo, page -> page.done(path));
            return png;
        } catch (RuntimeException e) {
            log.warn("[Poster] {}번 포스터 {}장 실패: {}", posterId, pageNo, e.getMessage());
            updatePage(posterId, pageNo, TripPosterPage::failed);
            return null;
        }
    }

    /** 한 장의 상태를 바꿔 저장한다 (그림 스레드에서 부른다) */
    private void updatePage(long posterId, int pageNo, java.util.function.Consumer<TripPosterPage> change) {
        writeTransaction.executeWithoutResult(status -> posterRepository.findById(posterId).ifPresent(p ->
                p.getPages().stream().filter(page -> page.getPageNo() == pageNo).findFirst().ifPresent(change)));
    }

    /** 모든 장이 끝나면 묶음 상태를 정한다 (모두 완료 → 완료, 하나라도 실패 → 실패와 안내) */
    private void finish(long posterId) {
        writeTransaction.executeWithoutResult(status -> posterRepository.findById(posterId).ifPresent(p -> {
            long done = p.getPages().stream().filter(page -> page.getStatus() == PosterStatus.DONE).count();
            if (done == p.getPages().size()) {
                p.finish(PosterStatus.DONE, null, LocalDateTime.now());
            } else {
                p.finish(PosterStatus.FAILED, done == 0 ? "포스터를 만들지 못했어요. 잠시 후 다시 시도해주세요."
                        : "일부 장을 만들지 못했어요. 다시 만들어 주세요.", LocalDateTime.now());
            }
            log.info("[Poster] 끝 posterId={} {} ({}/{}장)", posterId, p.getStatus(), done, p.getPages().size());
        }));
    }

    /**
     * 서버가 시작될 때 GENERATING으로 남은 묶음(그리던 중 재시작)을 실패로 정리한다.
     * 그림은 서버 안에서 그리므로 재시작하면 작업이 사라지고, 정리하지 않으면 20분 동안 새로 만들 수 없었다.
     * 서버가 한 대일 때의 처리 (여러 대가 되면 다른 서버가 그리는 중인 묶음까지 지우지 않게 바꿔야 한다)
     */
    @EventListener(ApplicationReadyEvent.class)
    public void failInterrupted() {
        writeTransaction.executeWithoutResult(status -> {
            List<TripPoster> stuck = posterRepository.findByStatus(PosterStatus.GENERATING);
            for (TripPoster p : stuck) {
                p.getPages().stream().filter(page -> page.getStatus() == PosterStatus.GENERATING)
                        .forEach(TripPosterPage::failed);
                p.finish(PosterStatus.FAILED, "서버가 다시 시작되어 중단됐어요. 다시 만들어 주세요.", LocalDateTime.now());
            }
            if (!stuck.isEmpty()) log.info("[Poster] 서버 시작: 중단된 포스터 {}개를 실패로 정리", stuck.size());
        });
    }

    // ===================== 조회 =====================

    /** 가장 최근 포스터 (그리는 중이면 장마다 상태) */
    public PosterResponseDto get(Long userId, Long tripId) {
        return writeTransaction.execute(status -> {
            TripAccess.owned(tripRepository, userId, tripId);
            TripPoster poster = posterRepository.findFirstByTripIdOrderByIdDesc(tripId)
                    .orElseThrow(() -> new NotFoundException("아직 만든 포스터가 없어요."));
            if (poster.getStatus() == PosterStatus.GENERATING && isStale(poster)) {
                // 서버가 다시 시작되는 등으로 끝나지 못한 묶음
                poster.getPages().stream().filter(page -> page.getStatus() == PosterStatus.GENERATING)
                        .forEach(TripPosterPage::failed);
                poster.finish(PosterStatus.FAILED, "포스터를 끝까지 만들지 못했어요. 다시 만들어 주세요.", LocalDateTime.now());
            }
            return toDto(poster);
        });
    }

    /** 다 그려진 장의 PNG */
    public byte[] image(Long userId, Long tripId, Long posterId, int pageNo) {
        String path = readTransaction.execute(status -> {
            TripAccess.owned(tripRepository, userId, tripId);
            TripPoster poster = posterRepository.findByIdAndTripId(posterId, tripId)
                    .orElseThrow(() -> new NotFoundException("포스터를 찾을 수 없어요."));
            return poster.getPages().stream()
                    .filter(page -> page.getPageNo() == pageNo && page.getStatus() == PosterStatus.DONE)
                    .map(TripPosterPage::getFilePath).findFirst()
                    .orElseThrow(() -> new NotFoundException("아직 그려지지 않은 장이에요."));
        });
        return storage.read(path);
    }

    /** 포스터 묶음 → 응답 (장마다 그림 주소, 그 뒤 일정이 바뀌었는지, 오늘 남은 횟수) */
    private PosterResponseDto toDto(TripPoster poster) {
        Long tripId = poster.getTrip().getId();
        int latestVersion = itineraryRepository.findFirstByTripIdOrderByVersionNoDesc(tripId)
                .map(i -> i.getVersionNo()).orElse(poster.getItineraryVersion());
        List<PosterResponseDto.PageDto> pages = poster.getPages().stream()
                .map(page -> new PosterResponseDto.PageDto(page.getPageNo(), page.getKind(), page.getStatus(), page.getSize(),
                        page.getStatus() == PosterStatus.DONE
                                ? "/api/trips/" + tripId + "/posters/" + poster.getId() + "/pages/" + page.getPageNo() + "/image"
                                : null))
                .toList();
        return new PosterResponseDto(poster.getId(), tripId, poster.getStatus(), poster.getItineraryVersion(),
                latestVersion != poster.getItineraryVersion(), poster.getErrorMessage(), poster.getCreatedAt(),
                poster.getFinishedAt(), remaining(tripId), pages,
                poster.getStyle() == null ? PosterStyle.WATERCOLOR : poster.getStyle(), poster.getCharacterDesc());
    }

    /** 이 여행에서 오늘(한국 시간 자정부터) 더 만들 수 있는 묶음 수 */
    private int remaining(Long tripId) {
        long used = posterRepository.countUsed(tripId,
                com.example.japantravelplanner.usage.DayBoundary.startOfTodayForEntities(usagePolicy));
        int limit = policySettings != null ? policySettings.limit(com.example.japantravelplanner.usage.LimitKey.POSTER_TRIP_DAILY) : props.getDailyLimit();
        return (int) Math.max(0, limit - used);
    }

    /** 그리는 중으로 너무 오래 남았는지 (서버 재시작 등으로 끝나지 못한 묶음) */
    private boolean isStale(TripPoster poster) {
        return poster.getCreatedAt().isBefore(LocalDateTime.now().minusMinutes(props.getStaleMinutes()));
    }

}

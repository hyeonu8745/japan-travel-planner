package com.example.japantravelplanner.chat.edit;

import com.example.japantravelplanner.ai.client.AiModelTier;
import com.example.japantravelplanner.ai.client.AiResult;
import com.example.japantravelplanner.ai.client.OpenAiClient;
import com.example.japantravelplanner.chat.dto.ChatMessageResponseDto;
import com.example.japantravelplanner.chat.dto.ChatReplyResponseDto;
import com.example.japantravelplanner.chat.entity.ChatMessage;
import com.example.japantravelplanner.chat.entity.ChatRole;
import com.example.japantravelplanner.chat.repository.ChatMessageRepository;
import com.example.japantravelplanner.global.exception.AiServiceException;
import com.example.japantravelplanner.global.exception.BadRequestException;
import com.example.japantravelplanner.global.exception.ConflictException;
import com.example.japantravelplanner.global.exception.NotFoundException;
import com.example.japantravelplanner.itinerary.dictionary.FoodDictionary;
import com.example.japantravelplanner.itinerary.dictionary.FoodPreferenceType;
import com.example.japantravelplanner.itinerary.dictionary.PlaceTypeLabels;
import com.example.japantravelplanner.itinerary.dto.AttractionCandidatesResponseDto;
import com.example.japantravelplanner.itinerary.dto.ItineraryResponseDto;
import com.example.japantravelplanner.itinerary.dto.StopCandidatesResponseDto;
import com.example.japantravelplanner.itinerary.entity.Itinerary;
import com.example.japantravelplanner.itinerary.entity.ItineraryDay;
import com.example.japantravelplanner.itinerary.entity.ItineraryStop;
import com.example.japantravelplanner.itinerary.naming.GenreLabels;
import com.example.japantravelplanner.itinerary.naming.KoreanNameService;
import com.example.japantravelplanner.itinerary.planner.StopType;
import com.example.japantravelplanner.itinerary.repository.ItineraryRepository;
import com.example.japantravelplanner.itinerary.service.ItineraryAttractionEditService;
import com.example.japantravelplanner.itinerary.service.ItineraryEditService;
import com.example.japantravelplanner.itinerary.service.ItineraryStopEditService;
import com.example.japantravelplanner.trip.entity.Trip;
import com.example.japantravelplanner.global.util.GeoUtils;
import com.example.japantravelplanner.itinerary.travel.TravelPoint;
import com.example.japantravelplanner.trip.repository.TripRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 일정을 만든 뒤 채팅으로 고치기 (이슈 #28 "수정 요청").
 *
 *  ① 사용자 말 → 명령: AI(gpt-4o-mini)는 말을 정해진 형식(EditCommand: 무엇을, 어느 항목, 무엇으로)으로 바꾸기만 한다.
 *     "네", "1번"처럼 뻔한 답은 AI를 부르지 않고 서버가 알아듣는다
 *  ② 명령 → 제안: 서버가 기존 후보 API(식당·관광지 교체 후보, 관광지 추가 후보)에서 맞는 곳을 찾아
 *     "이렇게 바꿀까요?"(하나) 또는 "어느 곳으로 할까요?"(여럿)라고 묻고, 답을 기다리는 변경을 메시지에 저장한다 (PendingEdit)
 *  ③ 동의·선택 → 적용: 기존 교체·삭제·추가·순서 변경 서비스가 새 버전을 만든다 (버튼으로 고칠 때와 같은 검증·잠금)
 *
 * 묻는 사이에 일정 버전이 바뀌면 적용하지 않는다 (항목 id가 버전마다 다르다).
 * 애매하면 짐작하지 않고 되묻는다. AI가 실패해도 오류 대신 예시와 함께 다시 말해 달라고 답한다.
 */
@Slf4j
@Service
public class ItineraryChatEditService {

    static final int MAX_OPTIONS = 3;
    static final int RECENT_MESSAGES = 4;
    static final String HELP = "예를 들어 \"2일차 저녁을 스시로 바꿔줘\", \"3일차 두 번째 장소 빼줘\", "
            + "\"1일차에 정원 하나 넣어줘\", \"센소지를 3일차로 옮겨줘\", \"방금 거 취소\"처럼 말씀해 주세요.";
    static final int MAX_STEPS = 5;

    static final String POSTER_GUIDE = "포스터는 채팅으로는 만들 수 없어요. 포스터 화면의 [만들기]에서 그림 스타일(수채화·레트로·미니멀·스티커)과 "
            + "넣고 싶은 캐릭터 설명을 골라 만들 수 있어요. 일정을 바꾼 뒤라면 거기서 다시 만들어 주세요.";
    private static final Pattern POSTER = Pattern.compile("포스터|poster", Pattern.CASE_INSENSITIVE);

    static final String RAIN_GUIDE = "비 오는 날 일정은 일정 화면의 날짜마다 있는 [비 오면?] 버튼에서 볼 수 있어요. "
            + "실외 관광지를 근처 실내 장소로 바꾼 일정을 미리 보고, 마음에 들면 그대로 바꿀 수 있어요.";
    private static final Pattern RAIN = Pattern.compile("비\\s*(가\\s*)?(오|온|올|와|왔|내리|내린|예보)|우천|장마|\\brain\\b",
            Pattern.CASE_INSENSITIVE);

    /** 비 오는 날 일정으로 바꿔 달라는 말 ("비 오면", "비가 와서", "우천 시") */
    static boolean isRainRequest(String content) {
        return content != null && RAIN.matcher(content).find();
    }

    /** 포스터를 만들거나 다시 그려 달라는 말 */
    static boolean isPosterRequest(String content) {
        return content != null && POSTER.matcher(content).find();
    }

    private static final Pattern REF = Pattern.compile("D(\\d+)-(\\d+)");
    private static final Pattern YES = Pattern.compile(
            "^((네|넵|예|응|어|좋아요?|좋습니다|그래요?|그렇게\\s*(해|하자|해\\s*줘|해\\s*주세요)|바꿔\\s*(줘|주세요)?|ㅇㅇ|ok|오케이)"
                    + "(\\s*(적용|진행)\\s*(해|해\\s*줘|해\\s*주세요|할게|하자|ㄱ)?)?"   // "ㅇㅇ 적용" (12-05 채점)
                    + "|(적용|진행)\\s*(해|해\\s*줘|해\\s*주세요|할게|하자|ㄱ)?)[\\s.!~]*$");
    /**
     * "어 거기에 넣어줘", "응 그걸로 바꿔줘", "그렇게 해 주세요"처럼 대기 중인 변경을 하라는 말.
     * "어 거기에 넣어줘"를 AI가 같은 추가 요청으로 다시 읽어서 같은 질문을 되풀이했다
     */
    private static final Pattern DO_IT = Pattern.compile(
            "^(네|넵|예|응|어|그래|좋아|좋아요|오케이|ok)?[\\s,.!~]*((거기|그곳|그거|그걸|이거|이걸|그쪽)(로|으로|에|에다)?\\s*)?"
                    + "(그렇게\\s*)?((전부|다|모두|그대로)\\s*)?(넣어|바꿔|빼|옮겨|적용\\s*해|적용|해)\\s*(줘|주세요|줄래|줄래요|요|봐|봐요)?[\\s.!~]*$");
    /** (11-29 전) 카페 바꾸기를 말했을 때의 안내 (%d = 일차). 지금은 채팅으로도 카페를 바꾼다 */
    static final String CAFE_GUIDE = "쉬는 시간 카페는 채팅으로는 아직 바꿀 수 없어요. 일정 화면의 카페 바꾸기 버튼을 써 주세요. "
            + "필요 없으면 \"DAY%d 카페 빼줘\"라고 말해 주세요.";

    private static final Pattern NO = Pattern.compile(
            "^(아니(요|오)?|아뇨|취소|됐어(요)?|괜찮아(요)?|그대로(\\s*둬(요|주세요)?)?|하지\\s*마(세요)?)[\\s.!~]*$");
    /** "2번", "1번으로 바꿔줘", "3번 할게요" (AI 를 부르지 않고 서버가 알아듣는다. AI 는 "1번으로 바꿔줘"를 다른 요청으로 읽을 수 있다) */
    private static final Pattern NUMBER = Pattern.compile("^\\s*([1-9])\\s*(번|번째)?\\s*(으로|로|요|이요)?\\s*"
            + "((바꿔|해|넣어|골라|할게|갈게|부탁해)\\s*(줘|주세요|줄래|줄래요|요)?)?[\\s.!~]*$");
    private static final List<String> ORDINALS = List.of("첫", "두", "세");
    /** "방금 거 취소해줘", "아까대로 돌려줘", "원래대로 해줘", "되돌려줘" (11-29) */
    private static final Pattern UNDO = Pattern.compile(
            "^((방금|아까|마지막)\\s*(거|것|꺼|변경|수정|바꾼\\s*거)?\\s*(는|은)?\\s*(취소|되돌려|돌려|원래대로)|아까\\s*대로|원래\\s*대로|되돌려|실행\\s*취소)"
                    + ".{0,10}$");

    private final TripRepository tripRepository;
    private final ItineraryRepository itineraryRepository;
    private final ChatMessageRepository chatMessageRepository;
    private final OpenAiClient openAiClient;
    private final JsonMapper jsonMapper;
    private final ItineraryEditService editService;
    private final ItineraryAttractionEditService attractionEditService;
    private final ItineraryStopEditService stopEditService;
    private final FoodDictionary foodDictionary;
    private final PlaceTypeLabels typeLabels;
    private final KoreanNameService koreanNames;
    private final TransactionTemplate readTransaction;
    private final TransactionTemplate writeTransaction;

    /** AI 호출과 저장을 나눠 트랜잭션을 직접 다루므로 TransactionTemplate 을 만든다 */
    public ItineraryChatEditService(TripRepository tripRepository, ItineraryRepository itineraryRepository,
                                    ChatMessageRepository chatMessageRepository, OpenAiClient openAiClient,
                                    JsonMapper jsonMapper, ItineraryEditService editService,
                                    ItineraryAttractionEditService attractionEditService,
                                    ItineraryStopEditService stopEditService, FoodDictionary foodDictionary,
                                    PlaceTypeLabels typeLabels, KoreanNameService koreanNames,
                                    PlatformTransactionManager transactionManager) {
        this.tripRepository = tripRepository;
        this.itineraryRepository = itineraryRepository;
        this.chatMessageRepository = chatMessageRepository;
        this.openAiClient = openAiClient;
        this.jsonMapper = jsonMapper;
        this.editService = editService;
        this.attractionEditService = attractionEditService;
        this.stopEditService = stopEditService;
        this.foodDictionary = foodDictionary;
        this.typeLabels = typeLabels;
        this.koreanNames = koreanNames;
        this.readTransaction = new TransactionTemplate(transactionManager);
        this.readTransaction.setReadOnly(true);
        this.writeTransaction = new TransactionTemplate(transactionManager);
    }

    // 채팅에 붙인 구글 지도 링크 (11-30). 테스트에서 new 로 만들면 없다
    private com.example.japantravelplanner.place.PlaceLinkService placeLinkService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setPlaceLinkService(com.example.japantravelplanner.place.PlaceLinkService placeLinkService) {
        this.placeLinkService = placeLinkService;
    }

    // 그날 다시 짜기(12-05): 장소 이름 찾기·역 찾기. 테스트에서 new 로 만들면 없다
    private com.example.japantravelplanner.place.PlaceSearchService placeSearch;
    private com.example.japantravelplanner.itinerary.transit.TransitGuide transitGuide;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setPlaceSearch(com.example.japantravelplanner.place.PlaceSearchService placeSearch) {
        this.placeSearch = placeSearch;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setTransitGuide(com.example.japantravelplanner.itinerary.transit.TransitGuide transitGuide) {
        this.transitGuide = transitGuide;
    }

    /** 글에 http 주소가 있는지 (구글 지도인지는 확인할 때) */
    private static final Pattern URL = Pattern.compile("https?://\\S+");
    /** "3일차", "DAY 3", "셋째 날" 같은 날 (링크 장소를 넣을 날만 물었을 때) */
    private static final Pattern DAY_ONLY = Pattern.compile("^\\s*(day\\s*)?([1-9])\\s*(일\\s*차|일째|번째\\s*날|날)?\\s*(에|에다|로|으로)?\\s*"
            + "(넣어|추가해|해)?\\s*(줘|주세요|요)?[\\s.!~]*$", Pattern.CASE_INSENSITIVE);

    /** 일정이 있는 여행의 채팅 메시지 하나를 처리한다. 여행 확인·호출 제한은 ChatService가 먼저 했다 */
    public ChatReplyResponseDto handle(Long userId, Long tripId, String content) {
        Snapshot snapshot = readTransaction.execute(status -> snapshot(tripId));
        // 구글 지도 링크 (11-30): 링크 장소를 확인해서 넣기·바꾸기 제안으로
        if (placeLinkService != null && content != null && URL.matcher(content).find()) {
            Outcome linked;
            try {
                linked = linkMessage(userId, tripId, snapshot, content);
            } catch (BadRequestException | NotFoundException | ConflictException
                     | com.example.japantravelplanner.global.exception.TooManyRequestsException e) {
                linked = Outcome.reply(e.getMessage());
            }
            Outcome reply = linked;
            return writeTransaction.execute(status -> save(tripId, content, reply));
        }
        // 날 제목 바꾸기 (11-30): "2일차 제목 지브리파크로" — AI 없이 바로 바꾼다 (되돌리기 가능)
        DayTitle title = dayTitle(content);
        if (title != null) {
            Outcome renamed;
            try {
                ItineraryResponseDto result = koreanNames.fill(
                        stopEditService.renameDay(userId, tripId, title.day(), title.title(), snapshot.version()));
                renamed = Outcome.applied(title.title() == null
                        ? "DAY" + title.day() + " 제목을 지역 이름으로 되돌렸어요."
                        : "DAY" + title.day() + " 제목을 '" + title.title() + "'(으)로 바꿨어요.", result, snapshot.version());
            } catch (BadRequestException | NotFoundException | ConflictException e) {
                renamed = Outcome.reply(e.getMessage());
            }
            Outcome reply = renamed;
            return writeTransaction.execute(status -> save(tripId, content, reply));
        }
        if (snapshot.pending() == null && content != null && content.contains("제목")) {
            return writeTransaction.execute(status -> save(tripId, content,
                    Outcome.reply("날 제목은 \"2일차 제목 지브리 파크로\"처럼 몇 일차와 새 제목을 같이 말씀해 주세요. "
                            + "\"2일차 제목 원래대로\"라고 하면 지역 이름으로 돌아가요.")));
        }
        // 포스터는 채팅으로 만들지 않고 포스터 화면으로 안내한다 (AI 없이. 채팅으로 포스터 만들기는 아직 없다)
        if (snapshot.pending() == null && isPosterRequest(content)) {
            return writeTransaction.execute(status -> save(tripId, content, Outcome.reply(POSTER_GUIDE)));
        }
        // 비 오는 날 일정은 날짜별 버튼으로 (채팅으로 바꾸지 않고 안내만)
        if (snapshot.pending() == null && isRainRequest(content)) {
            return writeTransaction.execute(status -> save(tripId, content, Outcome.reply(RAIN_GUIDE)));
        }
        EditCommand command = commandFor(snapshot, content);

        Outcome outcome;
        try {
            outcome = execute(userId, tripId, snapshot, command);
        } catch (BadRequestException | NotFoundException | ConflictException e) {
            // 후보를 찾다가 수정 서비스가 거절한 경우도 오류 응답이 아니라 채팅 답으로 (사용자 말도 기록에 남는다)
            outcome = Outcome.reply(e.getMessage());
        }
        outcome = keepLinkPending(snapshot.pending(), command, outcome);
        Outcome reply = outcome;
        return writeTransaction.execute(status -> save(tripId, content, reply));
    }

    // ===================== ① 말 → 명령 =====================

    /** 말 → 명령: 서버가 먼저 알아듣는 말("네"·번호·되돌리기·"○○만") → 아니면 AI (+ 빼기 바로잡기) */
    EditCommand commandFor(Snapshot snapshot, String content) {
        EditCommand command = quickCommand(content, snapshot.pending());
        // 링크 장소를 넣을 날만 물었을 때 "3일차"
        if (command == null && snapshot.pending() != null && PendingEdit.ADD_LINK.equals(snapshot.pending().kind())
                && snapshot.pending().day() == null && content != null) {
            Matcher day = DAY_ONLY.matcher(content.strip());
            if (day.matches()) command = new EditCommand("ADD", null, null, Integer.parseInt(day.group(2)), null, null, null, "");
        }
        // 링크 장소를 기다리는 중 "지브리 파크만 그날 갔다 올거야", "2일차는 거기만" → 그날을 링크 장소 하나로 (12-04)
        if (command == null && isLinkPending(snapshot.pending()) && content != null && LINK_ONLY_PENDING.matcher(content).find()
                && !DELETE_WORDS.matcher(content).find()) {
            Matcher dm = DAY_IN_TEXT.matcher(content);
            Integer day = dm.find() ? Integer.valueOf(dm.group(1)) : null;
            command = new EditCommand("ONLY_LINK", null, null, day, null, null, null, "");
        }
        if (command == null) command = stayCommand(snapshot, content);
        // "2일차랑 3일차 둘 다 10시 반에 출발할래": 출발 시각만이면 AI 없이 (서버 안내 "시각 맞추기는 못 해요"보다 먼저, 12-05 채점)
        if (command == null && snapshot.pending() == null && content != null && !PLAN_EXTRA.matcher(content).find()) {
            command = startOnly(snapshot, content);
        }
        if (command == null) command = serverReply(snapshot, content);
        if (command == null) command = optimizeCommand(snapshot, content);
        if (command == null) command = onlyCommand(snapshot, content);
        if (command == null) command = planGuard(snapshot, guard(snapshot, onlyGuard(snapshot, askAi(snapshot, content), content), content), content);
        return command;
    }

    /**
     * 채점용 (11-30, ChatEditLiveEval): handle 과 같은 순서로 말을 명령으로만 바꾼다 (적용·저장 없음).
     * 링크·날 제목·포스터·비 오는 날은 handle 이 먼저 가로채므로 의도 이름 LINK·TITLE·POSTER·RAIN 으로 돌려준다
     */
    EditCommand interpret(Snapshot snapshot, String content) {
        if (content != null && URL.matcher(content).find()) return EditCommand.of("LINK");
        DayTitle title = dayTitle(content);
        if (title != null) return new EditCommand("TITLE", null, null, title.day(), title.title(), null, null, "");
        if (snapshot.pending() == null && content != null && content.contains("제목")) return EditCommand.of("TITLE");
        if (snapshot.pending() == null && isPosterRequest(content)) return EditCommand.of("POSTER");
        if (snapshot.pending() == null && isRainRequest(content)) return EditCommand.of("RAIN");
        return commandFor(snapshot, content);
    }

    /** 대기 중인 변경이 있을 때 "네", "아니요", "2번"은 AI 없이 알아듣는다 */
    static EditCommand quickCommand(String content, PendingEdit pending) {
        if (content == null) return null;
        String text = content.strip().toLowerCase(Locale.ROOT);
        if (UNDO.matcher(text).matches()) return EditCommand.of("UNDO");
        if (pending == null) return null;
        if (NO.matcher(text).matches()) return EditCommand.of("CANCEL");
        boolean hasOptions = pending.options() != null && !pending.options().isEmpty();
        if (hasOptions) {
            // 선택지가 하나여도 "1번으로"는 고르기다 (하나뿐인 제안에도 "1번으로 바꿔줘"라고 답할 수 있다)
            Matcher number = NUMBER.matcher(text);
            if (number.matches()) return EditCommand.choose(Integer.parseInt(number.group(1)));
            for (int i = 0; i < ORDINALS.size(); i++) {
                if (text.matches("^" + ORDINALS.get(i) + "\\s*번째.{0,8}$")) return EditCommand.choose(i + 1);
            }
            if (pending.needsChoice()) return null;
        } else if (PendingEdit.BATCH.equals(pending.kind()) && NUMBER.matcher(text).matches()) {
            return EditCommand.choose(1);   // 목록(BATCH)·하나짜리 확인에서 번호를 누름 → choose 가 안내하고 기다림을 유지한다
        }
        return YES.matcher(text).matches() || DO_IT.matcher(text).matches() ? EditCommand.of("CONFIRM") : null;
    }

    /** 사용자 말 → 명령 (AI, 기본 모델). 말 안의 구분자는 지워서 지시로 섞이지 않게 한다. 실패하면 OTHER */
    private EditCommand askAi(Snapshot snapshot, String content) {
        // 사용자 글 속 구분자는 지워서 구분자 밖으로 빠져나가지 못하게 한다
        String safe = content.replace("<<<", "").replace(">>>", "");
        String input = snapshot.text() + "\n[사용자 새 메시지]\n<<<\n" + safe + "\n>>>";
        try {
            AiResult ai = openAiClient.generateJson(AiModelTier.BASIC, EditPrompt.INSTRUCTIONS, input,
                    EditPrompt.format(), 400, 0.0);
            EditCommand command = jsonMapper.readValue(ai.text(), EditCommand.class);
            log.info("[ChatEdit] 명령 {} ref={} after={} day={} target={}", command.intent(), command.stopRef(),
                    command.afterRef(), command.day(), command.target());
            return command;
        } catch (AiServiceException | JacksonException e) {
            log.warn("[ChatEdit] 명령으로 바꾸지 못함: {}", e.getMessage());
            return null;
        }
    }

    // ===================== ② 명령 → 제안 / ③ 적용 =====================

    /** 명령 실행: 되묻기 → 확인/고르기/취소 → 바꾸기·빼기·옮기기·넣기 제안. 실제 변경은 확인을 받은 뒤에 */
    Outcome execute(Long userId, Long tripId, Snapshot snapshot, EditCommand command) {
        if (command == null) {
            return Outcome.reply("말씀을 잘 이해하지 못했어요. " + HELP);
        }
        if (notBlank(command.clarifyQuestion())) {
            return Outcome.reply(command.clarifyQuestion().strip());
        }
        PendingEdit pending = snapshot.pending();
        String intent = command.intent() == null ? "OTHER" : command.intent();
        // 방금 보여준 선택지 이름을 말하면 그곳으로 (AI 는 이것을 새 교체 요청으로 읽어
        // 그 이름으로 다시 찾다가 "맞는 곳이 없어요"라고 할 수 있다)
        Integer named = ("REPLACE".equals(intent) || "ADD".equals(intent) || "CHOOSE".equals(intent))
                && samePlaceAsPending(snapshot, pending, command) ? optionNamed(pending, command.target()) : null;
        if (named != null) return choose(userId, tripId, snapshot, pending, named);
        // 링크 장소 하나만 가는 날 (12-04): 날은 이번 말 → 링크를 넣으려던 날 순서로
        if (isLinkPending(pending) && ("ONLY_LINK".equals(intent)
                || ("ONLY".equals(intent) && (command.target() == null || sameName(command.target(), linkName(pending)))))) {
            Integer day = command.day() != null ? command.day() : pending.day();
            if (day == null || snapshot.day(day) == null) {
                return Outcome.reply("'" + linkName(pending) + "'만 가는 날로 바꿀게요. 몇 일차인가요? (예: \"2일차\")", pending);
            }
            return proposeLinkOnly(snapshot, pending.items().get(0), day, linkName(pending), "");
        }
        // 링크 장소를 넣을 날·자리를 들었으면 (11-30)
        if (pending != null && PendingEdit.ADD_LINK.equals(pending.kind()) && ("ADD".equals(intent) || "CONFIRM".equals(intent)
                || "MOVE".equals(intent)) && (command.day() != null || pending.day() != null)) {
            if ("CONFIRM".equals(intent) && command.day() == null && pending.day() != null && pending.position() != null) {
                return applyLink(userId, tripId, snapshot, pending);
            }
            return proposeLinkAdd(snapshot, pending.items().get(0), command.day() != null ? command.day() : pending.day(),
                    command.afterRef(), command.slot());
        }
        // 한 메시지에 여러 변경 (11-29): 하나씩 정해서 한 번에 확인받는다
        if ("PLAN".equals(intent)) return proposePlan(userId, tripId, snapshot, command);
        if (command.hasMore() && !List.of("CONFIRM", "CANCEL", "CHOOSE", "UNDO", "OTHER", "ONLY", "PLAN").contains(intent)) {
            return proposeBatch(userId, tripId, snapshot, command);
        }
        return switch (intent) {
            case "UNDO" -> proposeUndo(snapshot);
            case "ONLY" -> proposeOnly(snapshot, command);
            case "STAY" -> proposeStay(tripId, snapshot, command);
            case "OPTIMIZE" -> proposeOptimize(snapshot, command);
            case "CONFIRM" -> confirm(userId, tripId, snapshot, pending);
            case "CHOOSE" -> choose(userId, tripId, snapshot, pending, command.choiceIndex());
            case "CANCEL" -> Outcome.reply(pending == null ? "알겠어요." : "알겠어요, 그대로 둘게요.");
            case "REPLACE" -> proposeReplace(userId, tripId, snapshot, command);
            case "DELETE" -> proposeDelete(snapshot, command);
            case "MOVE" -> proposeMove(snapshot, command);
            case "ADD" -> proposeAdd(userId, tripId, snapshot, command);
            default -> Outcome.reply(notBlank(command.reply()) ? command.reply().strip() : "일정 수정은 " + HELP);
        };
    }

    /** "네": 기다리던 변경을 적용한다 (선택지가 여러 개면 번호를 묻는다) */
    private Outcome confirm(Long userId, Long tripId, Snapshot snapshot, PendingEdit pending) {
        if (pending == null) return Outcome.reply("지금 확인할 변경이 없어요. " + HELP);
        if (PendingEdit.BATCH.equals(pending.kind())) return applyBatch(userId, tripId, snapshot, pending);
        if (PendingEdit.ADD_LINK.equals(pending.kind())) {
            if (pending.day() == null) return Outcome.reply("몇 일차에 넣을지 알려주세요. (예: \"3일차\")", pending);
            return applyLink(userId, tripId, snapshot, pending);
        }
        if (PendingEdit.REPLACE_LINK.equals(pending.kind())) return applyLink(userId, tripId, snapshot, pending);
        if (pending.needsChoice()) return Outcome.reply("번호로 골라 주세요.", pending);
        PendingEdit.Option only = pending.options() == null || pending.options().isEmpty() ? null : pending.options().get(0);
        return apply(userId, tripId, snapshot, pending, only);
    }

    /** 번호로 고른 선택지를 적용한다 */
    private Outcome choose(Long userId, Long tripId, Snapshot snapshot, PendingEdit pending, Integer index) {
        if (pending != null && PendingEdit.BATCH.equals(pending.kind())) {
            // 여러 변경 목록(BATCH)·하나짜리 확인에서 번호를 누름: 목록은 한 번에 적용한다 (11-30, 화면이 목록 줄을 선택지처럼 보여 줬다)
            return Outcome.reply("이 변경은 목록 전체를 한 번에 적용해요. 바꾸려면 \"네\", 그대로 두려면 \"그대로\"라고 해 주세요. "
                    + "일부만 하고 싶으면 그 변경만 다시 말씀해 주세요.", pending);
        }
        if (pending == null || pending.options() == null || pending.options().isEmpty()) {
            return Outcome.reply("지금 고를 선택지가 없어요. " + HELP);
        }
        if (index == null || index < 1 || index > pending.options().size()) {
            return Outcome.reply("1부터 " + pending.options().size() + " 사이의 번호로 골라 주세요.", pending);
        }
        return apply(userId, tripId, snapshot, pending, pending.options().get(index - 1));
    }

    /** 바꾸기 제안: 식당이면 끼니 후보(원하는 음식이 있으면 그 장르를 넓게), 관광지면 관광지 후보에서 최대 3곳 */
    private Outcome proposeReplace(Long userId, Long tripId, Snapshot snapshot, EditCommand command) {
        StopRef stop = snapshot.refs().get(normalizeRef(command.stopRef()));
        if (stop == null) return Outcome.reply("어느 항목을 바꿀지 찾지 못했어요. 몇 일차의 어떤 장소인지 알려주세요.");
        String target = blankToNull(command.target());
        String where = "DAY" + stop.day() + " " + stop.kindLabel();

        List<Scored> options = new ArrayList<>();
        String kind;
        if (stop.type() == StopType.ATTRACTION) {
            kind = PendingEdit.REPLACE_ATTRACTION;
            AttractionCandidatesResponseDto found = attractionEditService.candidates(userId, tripId, stop.stopId());
            for (var c : found.candidates()) {
                options.add(new Scored(c.id(), false, c.name(), c.nameKo(),
                        attractionDetail(c.labels(), c.travel(), c.fitsInDay()),
                        matchesPlace(target, c.name(), c.nameKo(), c.labels(), true), false));
            }
            // 가까운 후보에 없으면 그날 도시 전체에서 이름으로 (12-04: "니조성을 후시미 이나리로"에 근처 신사만 보여주던 것)
            // "후시미 이나리 신사"처럼 이름을 말했으면 종류(신사)만 맞는 근처 후보로는 안 된다 (12-05)
            boolean properName = namesProperPlace(target);
            if (target != null && (properName
                    ? options.stream().noneMatch(o -> namesPlace(target, o.name(), o.nameKo(), null))
                    : options.stream().noneMatch(Scored::matches))) {
                AttractionCandidatesResponseDto named = attractionEditService.candidates(userId, tripId, stop.stopId(),
                        a -> namesPlace(target, a.getName(), a.getNameKo(), a.getNameEn()));
                if (named != null && !named.candidates().isEmpty()) {
                    options.clear();
                    for (var c : named.candidates()) {
                        options.add(new Scored(c.id(), false, c.name(), c.nameKo(),
                                attractionDetail(c.labels(), c.travel(), c.fitsInDay()), true, false));
                    }
                } else {
                    // 후보에 못 나오는 곳 (이미 다른 날에 있음 · 그날 도시 밖 · 추천 후보 기준 밖, 12-05 후시미 이나리)
                    Outcome elsewhere = replaceWithNamed(tripId, snapshot, stop, target);
                    if (elsewhere != null) return elsewhere;
                }
            }
        } else {
            kind = PendingEdit.REPLACE_MEAL;
            Set<String> genres = target == null || stop.type() == StopType.CAFE ? Set.of()
                    : foodDictionary.findGenres(target, FoodPreferenceType.PREFER);
            // 원하는 음식이 있으면 그 장르만 넓게(3km, 예산 조금 넘는 곳까지) 먼저 찾는다.
            // (보통 후보는 500m·예산 안이라 "둘째날 스시"에 스시집이 없고 다른 음식만 나올 수 있다)
            StopCandidatesResponseDto found = genres.isEmpty() ? null
                    : editService.candidates(userId, tripId, stop.stopId(), genres);
            if (found == null || found.candidates().isEmpty()) {
                found = editService.candidates(userId, tripId, stop.stopId());
            }
            for (var c : found.candidates()) {
                // 식당은 사용자 말 안에 장르 이름이 들어 있는 것("장어덮밥" 안의 "덮밥")은 맞는 것으로 보지 않는다
                boolean match = target != null && (!Collections.disjoint(genresOf(c.genre()), genres)
                        || matchesPlace(target, c.name(), c.nameKo(), c.genreLabels(), false));
                options.add(new Scored(c.id(), true, c.name(), c.nameKo(),
                        mealDetail(c.genre(), c.rating(), c.travel(), c.budgetRelaxed(), c.closedOnVisitDay()),
                        match, c.closedOnVisitDay()));
            }
            // "산넨자카 쪽에서", "기요미즈데라 가는 길에" 처럼 음식이 아니라 장소를 말했으면 그곳 근처에서 (12-05)
            if (target != null && genres.isEmpty() && options.stream().noneMatch(Scored::matches)) {
                TravelPoint point = mealArea(userId, tripId, stop.day(), target);
                StopCandidatesResponseDto near = point == null ? null
                        : editService.suggestionsNear(userId, tripId, stop.day(), stop.type(), point.lat(), point.lng(), Set.of());
                if (near != null && !near.candidates().isEmpty()) {
                    options.clear();
                    for (var c : near.candidates()) {
                        if (stop.key().equals("R:" + c.id())) continue;
                        options.add(new Scored(c.id(), true, c.name(), c.nameKo(),
                                mealDetail(c.genre(), c.rating(), c.travel(), c.budgetRelaxed(), c.closedOnVisitDay()),
                                true, c.closedOnVisitDay()));
                    }
                    where = where + " ('" + point.name() + "' 근처)";
                }
            }
            // 방문하는 날이 정기 휴일인 곳은 뒤로 (빼지는 않는다. 문구로 알려준다).
            options.sort(Comparator.comparing(Scored::closed));
        }
        return propose(snapshot, kind, stop.stopId(), stop.day(), null, where, stop.name(), target, options);
    }

    /** 넣기 제안: 관광지면 그날 넣을 자리 근처 관광지 후보, 점심·저녁·카페면 그 자리 근처 식당·카페 추천 (11-29) */
    private Outcome proposeAdd(Long userId, Long tripId, Snapshot snapshot, EditCommand command) {
        StopRef after = "START".equalsIgnoreCase(String.valueOf(command.afterRef())) ? null
                : snapshot.refs().get(normalizeRef(command.afterRef()));
        Integer day = command.day() != null ? command.day() : after == null ? null : after.day();
        DayView view = day == null ? null : snapshot.day(day);
        if (view == null) return Outcome.reply("몇 일차에 넣을지 알려주세요.");
        StopType slot = slotOf(command.slot());
        String target = blankToNull(command.target());
        if (slot != StopType.ATTRACTION) {
            // 그날 이미 점심·저녁이 있으면 넣지 않고 그 끼니를 바꾸자고 한다
            StopRef existing = slot == StopType.CAFE ? null
                    : view.stops().stream().filter(s -> s.type() == slot).findFirst().orElse(null);
            if (existing != null) {
                return proposeReplace(userId, tripId, snapshot, new EditCommand("REPLACE", existing.ref(), null, null,
                        command.target(), null, null, ""));
            }
            int position = "START".equalsIgnoreCase(String.valueOf(command.afterRef())) ? 0
                    : after != null && after.day() == day ? after.index() + 1 : view.defaultPosition(slot);
            return proposeAddMeal(userId, tripId, snapshot, day, position, slot, target);
        }
        int position = "START".equalsIgnoreCase(String.valueOf(command.afterRef())) ? 0
                : after != null && after.day() == day ? after.index() + 1 : view.defaultAddPosition();

        var found = stopEditService.addCandidates(userId, tripId, day, position);
        List<Scored> options = new ArrayList<>();
        for (var c : found.candidates()) {
            options.add(new Scored(c.id(), false, c.name(), c.nameKo(),
                    attractionDetail(c.labels(), c.travel(), c.fitsInDay()),
                    matchesPlace(target, c.name(), c.nameKo(), c.labels(), true), false));
        }
        if (target != null && options.stream().noneMatch(Scored::matches)) {   // 그날 도시 전체에서 이름으로 (12-04)
            var named = stopEditService.addCandidates(userId, tripId, day, position,
                    a -> namesPlace(target, a.getName(), a.getNameKo(), a.getNameEn()));
            if (named != null && !named.candidates().isEmpty()) {
                options.clear();
                for (var c : named.candidates()) {
                    options.add(new Scored(c.id(), false, c.name(), c.nameKo(),
                            attractionDetail(c.labels(), c.travel(), c.fitsInDay()), true, false));
                }
            } else {
                // 추천 후보 기준 밖(테마파크·지역 밖·새로 넣은 곳)이어도 이름으로 말했으면 우리 데이터에서 찾아 넣는다
                // (12-05: "6일차 지브리 파크 가고 싶어" → 근처 수족관을 권했다)
                Outcome byName = addByName(userId, tripId, snapshot, day, command.afterRef(), target);
                if (byName != null) return byName;
            }
        }
        return propose(snapshot, PendingEdit.ADD, null, day, position, "DAY" + day + "에 넣을 곳", null, target, options);
    }

    /** 점심·저녁·카페 넣기 제안: 그 자리 앞뒤 중간 근처 추천 (직접 짜기 추천과 같은 규칙) */
    private Outcome proposeAddMeal(Long userId, Long tripId, Snapshot snapshot, int day, int position, StopType slot,
                                   String target) {
        List<Scored> options = mealOptions(userId, tripId, day, position, slot, target);
        String where = "DAY" + day + "에 넣을 " + kindLabel(slot);
        Outcome proposed = propose(snapshot, PendingEdit.ADD_MEAL, null, day, position, where, null, target, options);
        if (proposed.pending() == null) return proposed;
        PendingEdit p = proposed.pending();
        return Outcome.reply(proposed.reply(), new PendingEdit(p.kind(), p.version(), null, day, position, null,
                p.options(), null, null, slot.name(), null, null));
    }

    private List<Scored> mealOptions(Long userId, Long tripId, int day, int position, StopType slot, String target) {
        StopCandidatesResponseDto found = editService.suggestions(userId, tripId, day, slot, position);
        Set<String> genres = target == null || slot == StopType.CAFE ? Set.of()
                : foodDictionary.findGenres(target, FoodPreferenceType.PREFER);
        List<Scored> options = new ArrayList<>();
        for (var c : found.candidates()) {
            boolean match = target != null && (!Collections.disjoint(genresOf(c.genre()), genres)
                    || matchesPlace(target, c.name(), c.nameKo(), c.genreLabels(), false));
            options.add(new Scored(c.id(), true, c.name(), c.nameKo(),
                    mealDetail(c.genre(), c.rating(), c.travel(), c.budgetRelaxed(), c.closedOnVisitDay()),
                    match, c.closedOnVisitDay()));
        }
        options.sort(Comparator.comparing(Scored::closed));
        return options;
    }

    /**
     * 말한 관광지가 바꾸기 후보에 없을 때: 이미 일정의 다른 날에 있으면 그날에서 옮겨 오고 지금 곳을 빼자고 하고,
     * 같은 날에 있으면 알려 주고, 일정에 없으면 우리 데이터에서 이름으로 찾아 그곳으로 바꾸자고 한다 (못 찾으면 null)
     */
    private Outcome replaceWithNamed(Long tripId, Snapshot snapshot, StopRef stop, String target) {
        StopRef in = snapshot.refs().values().stream()
                .filter(r -> r.type() == StopType.ATTRACTION && r != stop && namesPlace(target, r.name(), r.name(), null))
                .findFirst().orElse(null);
        if (in != null && in.day() == stop.day()) {
            return Outcome.reply("'" + in.name() + "'은(는) 이미 DAY" + in.day() + " 일정에 있어요. '" + stop.name()
                    + "'만 빼려면 \"" + stop.name() + " 빼줘\"라고 해 주세요.");
        }
        if (in != null) {
            List<PendingEdit.Item> items = List.of(
                    new PendingEdit.Item(PendingEdit.MOVE_DAY, in.day(), in.key(), stop.day(), stop.key(), null, null,
                            "'" + in.name() + "' DAY" + in.day() + " → DAY" + stop.day()),
                    new PendingEdit.Item(PendingEdit.DELETE, stop.day(), stop.key(), null, null, null, null,
                            "DAY" + stop.day() + " '" + stop.name() + "' 빼기"));
            PendingEdit pending = new PendingEdit(PendingEdit.BATCH, snapshot.version(), null, null, null, null, List.of(),
                    null, null, null, null, items);
            return Outcome.reply("'" + in.name() + "'은(는) 이미 DAY" + in.day() + " 일정에 있어요. DAY" + stop.day()
                    + "로 옮기고 '" + stop.name() + "'은(는) 뺄까요?", pending);
        }
        if (placeSearch == null) return null;
        String core = PLACE_SUFFIX.matcher(squeeze(target)).replaceFirst("");
        List<com.example.japantravelplanner.place.PlaceItem> found = readTransaction.execute(st -> {
            Trip trip = tripRepository.findById(tripId).orElse(null);
            if (trip == null) return List.<com.example.japantravelplanner.place.PlaceItem>of();
            List<com.example.japantravelplanner.place.PlaceItem> r = placeSearch.search(trip, target, PlaceItem_ATTRACTION, 3);
            if (r.isEmpty() && core.length() >= 2) r = placeSearch.search(trip, core, PlaceItem_ATTRACTION, 3);
            return r;
        });
        if (found == null || found.isEmpty()) return null;
        var p = found.get(0);
        String name = display(p.nameKo(), p.name());
        PendingEdit.Item item = new PendingEdit.Item(PendingEdit.REPLACE_LINK, stop.day(), "A:" + p.id(), null, null, p.id(),
                PlaceItem_ATTRACTION, name);
        PendingEdit pending = new PendingEdit(PendingEdit.REPLACE_LINK, snapshot.version(), stop.stopId(), stop.day(),
                null, null, List.of(), stop.name(), null, PlaceItem_ATTRACTION, null, List.of(item));
        log.info("[ChatEdit] 이름으로 찾은 관광지로 바꾸기 제안 tripId={} {} → {}", tripId, stop.name(), p.name());
        return Outcome.reply("DAY" + stop.day() + " " + stop.kindLabel() + ": " + stop.name() + " → " + name
                + (p.cityLabel() == null ? "" : " (" + p.cityLabel() + ")") + "\n이렇게 바꿀까요?", pending);
    }

    /** "LUNCH" → 점심 (모르는 값이면 관광지) */
    static StopType slotOf(String slot) {
        if (slot == null) return StopType.ATTRACTION;
        return switch (slot.strip().toUpperCase(Locale.ROOT)) {
            case "LUNCH" -> StopType.LUNCH;
            case "DINNER" -> StopType.DINNER;
            case "CAFE" -> StopType.CAFE;
            default -> StopType.ATTRACTION;
        };
    }

    private static String kindLabel(StopType type) {
        return switch (type) {
            case LUNCH -> "점심";
            case DINNER -> "저녁";
            case CAFE -> "카페";
            default -> "관광지";
        };
    }

    /**
     * 후보 중 원하는 것(target)과 맞는 곳을 앞에 두고 최대 3곳.
     * 원하는 게 있는데 맞는 곳이 없으면 그렇다고 말하고 다른 후보를 보여준다 (아무 곳이나 "바꿀까요?"라고 하지 않는다)
     */
    private Outcome propose(Snapshot snapshot, String kind, Long stopId, int day, Integer position, String where,
                            String before, String target, List<Scored> scored) {
        if (scored.isEmpty()) {
            return Outcome.reply("고를 수 있는 후보가 없어요. 다른 날이나 다른 항목을 말씀해 주세요.");
        }
        List<Scored> matched = scored.stream().filter(Scored::matches).toList();
        boolean exact = target != null && !matched.isEmpty();
        List<PendingEdit.Option> options = withKoreanNames((exact ? matched : scored).stream().limit(MAX_OPTIONS).toList());
        PendingEdit pending = new PendingEdit(kind, snapshot.version(), stopId, day, position, null, options, before);

        StringBuilder sb = new StringBuilder();
        if (target != null && !exact) {
            sb.append(where).append(" 근처에는 '").append(target).append("'에 맞는 곳이 없어요.");
            if (PendingEdit.REPLACE_ATTRACTION.equals(kind) || PendingEdit.ADD.equals(kind)) {
                sb.append(" 꼭 가려는 곳이면 구글 지도 링크를 보내 주세요.");   // 우리 관광지 데이터에 없는 곳 (12-04)
            }
            sb.append(" 대신 이런 곳이 있어요.\n");
        }
        if (options.size() == 1 && exact) {
            sb.append(where).append(": ").append(before == null ? "" : before + " → ").append(options.get(0).label())
                    .append(before == null ? "\n여기에 넣을까요?" : "\n이렇게 바꿀까요?");
            return Outcome.reply(sb.toString(), pending);
        }
        if (sb.isEmpty()) sb.append(where).append(before == null ? "" : " (지금: " + before + ")").append('\n');
        for (int i = 0; i < options.size(); i++) {
            sb.append(i + 1).append(". ").append(options.get(i).label()).append('\n');
        }
        sb.append(options.size() == 1
                ? "이곳으로 할까요? '네' 또는 '그대로'라고 답해 주세요."
                : "번호로 골라 주세요. 바꾸지 않으려면 '그대로'라고 해 주세요.");
        return Outcome.reply(sb.toString(), pending);
    }

    /** 빼기 제안 (그날 마지막 항목은 뺄 수 없다) */
    private Outcome proposeDelete(Snapshot snapshot, EditCommand command) {
        StopRef stop = snapshot.refs().get(normalizeRef(command.stopRef()));
        if (stop == null) return Outcome.reply("어느 항목을 뺄지 찾지 못했어요. 몇 일차의 어떤 장소인지 알려주세요.");
        if (snapshot.day(stop.day()).stops().size() <= 1 && !snapshot.manual()) {
            return Outcome.reply("DAY" + stop.day() + "의 마지막 항목이라 뺄 수 없어요. 다른 곳으로 바꾸는 건 할 수 있어요.");
        }
        PendingEdit pending = new PendingEdit(PendingEdit.DELETE, snapshot.version(), stop.stopId(), stop.day(),
                null, null, List.of(), stop.name());
        return Outcome.reply("DAY" + stop.day() + " " + stop.kindLabel() + " '" + stop.name()
                + "' 항목을 일정에서 뺄까요? 뺀 자리는 비워 두고 시간만 다시 계산해요.", pending);
    }

    /** 같은 날 안에서 순서 옮기기 제안 */
    private Outcome proposeMove(Snapshot snapshot, EditCommand command) {
        StopRef stop = snapshot.refs().get(normalizeRef(command.stopRef()));
        if (stop == null) return Outcome.reply("어느 항목을 옮길지 찾지 못했어요. 몇 일차의 어떤 장소인지 알려주세요.");
        boolean toStart = "START".equalsIgnoreCase(String.valueOf(command.afterRef()));
        StopRef after = toStart ? null : snapshot.refs().get(normalizeRef(command.afterRef()));
        // 다른 날로 (11-29): 옮길 날을 말했거나, 뒤에 둘 항목이 다른 날에 있으면
        Integer toDay = command.day() != null && command.day() != stop.day() ? command.day()
                : after != null && after.day() != stop.day() ? Integer.valueOf(after.day()) : null;
        if (toDay != null) return proposeMoveDay(snapshot, stop, toDay, toStart, after);
        if (!toStart && after == null) return Outcome.reply("어느 항목 뒤로 옮길지 알려주세요.");
        List<StopRef> order = new ArrayList<>(snapshot.day(stop.day()).stops());
        order.remove(stop);
        order.add(toStart ? 0 : order.indexOf(after) + 1, stop);
        if (order.equals(snapshot.day(stop.day()).stops())) return Outcome.reply("이미 그 순서예요.");

        PendingEdit pending = new PendingEdit(PendingEdit.MOVE, snapshot.version(), stop.stopId(), stop.day(), null,
                order.stream().map(StopRef::stopId).toList(), List.of(), stop.name());
        StringBuilder sb = new StringBuilder("DAY" + stop.day() + " 순서를 이렇게 바꿀까요?\n");
        for (int i = 0; i < order.size(); i++) {
            sb.append(i + 1).append(". ").append(order.get(i).name()).append('\n');
        }
        return Outcome.reply(sb.append("점심·저녁 시간과 맞지 않으면 안내만 드리고 그대로 바꿔요.").toString(), pending);
    }

    /** 다른 날로 옮기기 제안 (그날 하나 남은 항목은 직접 짜기만) */
    private Outcome proposeMoveDay(Snapshot snapshot, StopRef stop, int toDay, boolean toStart, StopRef after) {
        DayView target = snapshot.day(toDay);
        if (target == null) return Outcome.reply("DAY" + toDay + "는 일정에 없어요. 몇 일차로 옮길지 다시 알려주세요.");
        if (snapshot.day(stop.day()).stops().size() <= 1 && !snapshot.manual()) {
            return Outcome.reply("DAY" + stop.day() + "에 하나 남은 항목이라 다른 날로 옮길 수 없어요.");
        }
        int position = toStart ? 0 : after != null && after.day() == toDay ? after.index() + 1
                : stop.type() == StopType.ATTRACTION ? target.defaultAddPosition() : target.defaultPosition(stop.type());
        PendingEdit pending = new PendingEdit(PendingEdit.MOVE_DAY, snapshot.version(), stop.stopId(), toDay, position,
                null, List.of(), stop.name(), stop.day(), null, null, null);
        String place = position == 0 ? "맨 앞" : position >= target.stops().size() ? "맨 뒤"
                : "'" + target.stops().get(position - 1).name() + "' 다음";
        return Outcome.reply("'" + stop.name() + "'을(를) DAY" + stop.day() + "에서 DAY" + toDay + " " + place
                + "으로 옮길까요? 두 날 모두 시간을 다시 계산해요.", pending);
    }

    /** 되돌리기 제안: 방금 채팅으로 바꾼 것이면 그 전 버전, 아니면 바로 앞 버전 (11-29) */
    private Outcome proposeUndo(Snapshot snapshot) {
        Integer restoreTo;
        String what;
        PendingEdit last = snapshot.lastApplied();
        if (last != null && last.version() == snapshot.version() && last.restoreTo() != null) {
            restoreTo = last.restoreTo();
            what = "방금 채팅으로 바꾼 것";
        } else if (snapshot.version() > 1) {
            restoreTo = snapshot.version() - 1;
            what = snapshot.changeNote() == null || snapshot.changeNote().isBlank() ? "마지막 변경"
                    : "마지막 변경(" + snapshot.changeNote() + ")";
        } else {
            return Outcome.reply("되돌릴 변경이 없어요. 지금이 처음 만든 일정이에요.");
        }
        PendingEdit pending = new PendingEdit(PendingEdit.UNDO, snapshot.version(), null, null, null, null, List.of(),
                null, null, null, restoreTo, null);
        return Outcome.reply(what + "을 되돌려 버전 " + restoreTo + " 일정으로 돌아갈까요? 지금 일정도 변경 이력에 남아요.", pending);
    }

    // ===================== 채점에서 찾은 것 (11-30, ChatEditLiveEval 167문장) =====================

    /** "뭐가 바뀐 거야?" — AI 가 UNDO 로 읽었다 */
    private static final Pattern CHANGE_QUESTION = Pattern.compile(
            "(뭐가|무엇이|뭘|어디가|어떤\\s*게)\\s*(바뀌|바뀐|변경)|바뀐\\s*(거|게|것|내용)|변경\\s*(내용|이력|사항)|비교");
    /** "이 여행 자체를 삭제해줘" — AI 가 항목 DELETE 로 읽었다 */
    private static final Pattern TRIP_DELETE = Pattern.compile("여행\\s*(자체|전체|통째)?\\s*(를|을|도|은|는)?.{0,8}(삭제|지워|없애)|목록에서.{0,8}(삭제|지워|없애)");

    /** AI 없이 바로 답하는 질문 (일정은 그대로) */
    static EditCommand serverReply(Snapshot snapshot, String content) {
        if (content == null) return null;
        if (snapshot.pending() != null) {
            if (PRICE_CONDITION.matcher(content).find()) {
                return reply("가격 조건은 제가 확인할 수 없어요. 목록의 예산을 보고 번호로 골라 주시거나 \"그대로\"라고 해 주세요.");
            }
            return null;
        }
        if (LINK_WORDS.matcher(content).find()) {
            return reply("메시지에 구글 지도 링크가 없어요. 링크를 같이 붙여 주시면 그 장소를 확인해서 넣어 드릴게요.");
        }
        if (FACILITY.matcher(content).find()) {
            return reply("편의점·ATM·코인로커 같은 편의 시설은 일정에 넣지 않고, 지도에서 '주변 편의 시설'로 볼 수 있어요.");
        }
        if (DAY_SWAP.matcher(content).find()) {
            return reply("두 날 일정을 통째로 맞바꾸는 건 아직 못 해요. 장소를 하나씩 옮겨 주세요. (예: \"센소지 3일차로 옮겨줘\")");
        }
        if (REGENERATE.matcher(content).find()) {
            return reply("일정을 처음부터 다시 짜려면 일정 화면의 '일정 다시 만들기'를 눌러 주세요. 지금 일정은 변경 이력에 남아요.");
        }
        if (RECOMMEND_RULE.matcher(content).find()) {
            return reply("'다시 추천하지 않기·다시 추천해도 됨' 같은 추천 규칙은 아직 저장하지 않아요. "
                    + "지금 일정에서 바꾸고 싶은 곳이 있으면 날과 장소(끼니)를 같이 말씀해 주세요.");
        }
        if (ROUTE_TALK.matcher(content).find()) {
            return reply("구간 경로는 일정 화면에서 구간을 눌러 경로 고르기(추천·덜 걷는 길·전철만·버스 포함)로 바꿀 수 있어요. "
                    + "계단·엘리베이터 정보는 아직 없어요.");
        }
        if (TAXI.matcher(content).find()) {
            return reply("택시 구간은 아직 계산하지 않아요. 구간 경로는 일정 화면의 경로 고르기(추천·덜 걷는 길·전철만)에서 바꿀 수 있어요.");
        }
        if (REST_TIME.matcher(content).find() && !MEAL_WORDS.matcher(content).find()) {
            return reply("카페 없이 쉬는 시간만 넣는 건 아직 못 해요. 앞 장소에 더 머물거나(\"○○ 30분 더\") 카페를 넣어 보세요.");
        }
        if (CLOCK.matcher(content).find()) {
            return reply("특정 시각에 맞추거나 시각을 고정하는 건 아직 못 해요. 순서·머무는 시간으로 조정해 주세요. "
                    + "(예: \"○○ 맨 앞으로\", \"○○ 30분 더\") 하루 시작 시각은 여행 조건의 취향에서 바꿀 수 있어요.");
        }
        if (TRIP_DELETE.matcher(content).find()) {
            return reply("여행 자체 삭제는 '내 여행' 목록에서 할 수 있어요. 채팅으로는 일정 안의 장소만 고쳐요.");
        }
        if (CHANGE_QUESTION.matcher(content).find() && !UNDO.matcher(content.strip()).matches()) {
            String note = snapshot.changeNote() == null || snapshot.changeNote().isBlank() ? null : snapshot.changeNote();
            return reply((note == null ? "지금 일정은 버전 " + snapshot.version() + "이에요."
                    : "가장 최근 변경은 '" + note + "'(버전 " + snapshot.version() + ")예요.")
                    + " 버전별 차이는 일정 화면의 변경 이력에서 볼 수 있어요. 되돌리려면 \"방금 거 취소\"라고 말씀해 주세요.");
        }
        return null;
    }

    private static final Pattern PRICE_CONDITION = Pattern.compile("\\d[\\d,]*\\s*(엔|원).{0,6}(이하|이상|미만|밑|아래|넘|안쪽|안\\s)");
    private static final Pattern LINK_WORDS = Pattern.compile("(핀|링크|지도\\s*주소).{0,15}(넣어|넣자|추가|들르|들를|갈래|가고\\s*싶)");
    private static final Pattern FACILITY = Pattern.compile("(편의점|ATM|에이티엠|코인\\s*로커|물품\\s*보관|화장실|환전소).{0,12}(넣|들르|들를|추가|잡아)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DAY_SWAP = Pattern.compile("(날|일차).{0,15}(통째|통으로)|일정.{0,6}(맞바꾸|맞바꿔|교환|서로\\s*바꿔)"
            + "|(날|일차)\\s*(이랑|하고|와|과)\\s*\\S+\\s*(날|일차).{0,10}(맞바꾸|맞바꿔|바꾸자|바꿔|교환)");
    private static final Pattern TAXI = Pattern.compile("택시|우버|렌터카|렌트카");
    private static final Pattern REGENERATE = Pattern.compile("처음부터\\s*다시|새로\\s*(짜|만들)|다시\\s*(짜|만들어)|전부\\s*다시");
    private static final Pattern RECOMMEND_RULE = Pattern.compile("추천\\s*(해도|하지\\s*마|안\\s*해|말아|하지\\s*말)|앞으로.{0,12}(추천|골라|위주)");
    private static final Pattern ROUTE_TALK = Pattern.compile("환승|갈아타|직통|한\\s*번에\\s*가는|(계단|엘리베이터|휠체어|유모차).{0,12}(길|경로|루트|이동|가는|가고)");
    private static final Pattern REST_TIME = Pattern.compile("쉬는\\s*시간|휴식|쉬었다|쉬어\\s*가");
    private static final String HOUR = "(\\d{1,2}|한|두|세|네|다섯|여섯|일곱|여덟|아홉|열|열한|열두)\\s*시(?!간)";
    /** "오후 한 시에 도착", "11시 출발", "7시 예약은 건드리지 마", "십 분 뒤 도쿄 타워" */
    private static final Pattern CLOCK = Pattern.compile(HOUR + "\\s*(반\\s*)?(에|까지|쯤)?\\s*(도착|출발|전에|이전|이후|넘어|맞춰|고정)"
            + "|" + HOUR + ".{0,10}(건드리지|고정|그대로)|(\\d+|십|이십|삼십|한|두)\\s*분\\s*(뒤|후)에?\\s*(바로)?");

    private static EditCommand reply(String text) {
        return new EditCommand("OTHER", null, null, null, null, null, null, text);
    }

    private static final Pattern DAY_WORDS = Pattern.compile(
            "[1-9]\\s*(일\\s*[차챠]|일째|번째\\s*날|날)|day\\s*[1-9]|첫\\s*날|첫째|둘째|셋째|넷째|다섯째|여섯째|일곱째|마지막\\s*날|이튿날"
                    + "|사흘|나흘|닷새|오늘|내일|그날|그\\s*날|이날", Pattern.CASE_INSENSITIVE);
    /** "B보다 먼저", "B 전에 갈래", "B 앞에" → B 앞으로 */
    private static final Pattern BEFORE_TALK = Pattern.compile("보다\\s*(먼저|앞|일찍)|전에\\s*(가|갈|들|보)|앞에|앞으로\\s*(가|옮|넣|와)|먼저\\s*(가|갈|들|보)");
    /** 머무는 시간을 말하는 표현 */
    private static final Pattern STAY_WORDS = Pattern.compile("분|시간|짧게|길게|오래|빨리|잠깐|여유");
    /** "기요미즈데라 가는 길에", "산넨자카 쪽에서" → 끼니를 먹을 곳 */
    private static final Pattern MEAL_AREA = Pattern.compile("([가-힣A-Za-z0-9]{2,})\\s*(?:가는\\s*길|근처|쪽|주변|부근)");
    private static final Pattern MEAL_WORDS = Pattern.compile("점심|저녁|카페|커피|밥|끼니|식당|맛집|디저트");

    /**
     * AI 명령 검사 (11-30 채점): ① "○○만" 이 아닌데 ONLY ② 말한 장소가 아닌 다른 항목을 고름 ③ 같은 이름이 여러 날에 있는데 날을 안 말함
     * ④ 날 없이 "점심 스시로" 인데 점심이 여러 날. 걸리면 고치지 않고 되묻는다
     */
    static EditCommand guard(Snapshot snapshot, EditCommand command, String content) {
        if (command == null || content == null || notBlank(command.clarifyQuestion())) return command;
        String intent = String.valueOf(command.intent());
        // "오사카성 빼고 오사카성은 꼭 남겨줘": 같은 말에 빼기와 남기기가 함께 → 되묻는다 (12-05 채점)
        if ("DELETE".equals(intent) && KEEP_WORDS.matcher(content).find()) {
            return clarify("빼실지 남기실지 헷갈려요. 뺄 곳과 남길 곳을 한 번 더 알려주세요.");
        }
        if ("UNDO".equals(intent) && !UNDO_WORDS.matcher(content).find()) {
            return clarify("되돌리기를 원하시면 \"방금 거 취소\"라고 말씀해 주세요. 다른 걸 바꾸려면 날과 장소를 같이 알려주세요.");
        }
        if ("ADD".equals(intent) && !command.hasMore() && snapshot.pending() == null) {
            EditCommand fixed = fixAdd(snapshot, command, content);
            if (fixed != command) return fixed;
        }
        if ("ONLY".equals(intent) && (command.hasMore() || !isOnlyTalk(content))) {
            EditCommand recovered = recoverFromOnly(snapshot, content);
            if (recovered != null) return recovered;
            return clarify("어떻게 바꿀지 정확히 모르겠어요. 하루를 한 곳만 가는 날로 바꾸려면 \"2일차는 ○○만 갈래\"처럼, "
                    + "다른 날로 옮기려면 \"○○ 3일차로 옮겨줘\"처럼 말씀해 주세요.");
        }
        if ("OPTIMIZE".equals(intent) && !OPTIMIZE_TALK.matcher(content).find()
                && !Pattern.compile("순서|효율|정리").matcher(content).find()) {
            return clarify("동선 정리를 원하시면 \"2일차 동선 정리해줘\"처럼 말씀해 주세요. 구간 경로는 일정 화면의 경로 고르기에서 바꿀 수 있어요.");
        }
        if (command.hasMore() || !List.of("REPLACE", "DELETE", "MOVE", "STAY", "ONLY").contains(intent)) return command;
        StopRef ref = snapshot.refs().get(normalizeRef(command.stopRef()));
        if (ref == null) return command;
        // "3일차 점심 기요미즈데라 가는 길에 먹을래" 를 머무는 시간 줄이기로 읽었다 → 그곳 근처 식당으로 바꾸기 (12-05)
        if ("STAY".equals(intent) && ref.type() != StopType.ATTRACTION && !STAY_WORDS.matcher(content).find()) {
            Matcher area = MEAL_AREA.matcher(content);
            if (area.find()) return new EditCommand("REPLACE", ref.ref(), null, ref.day(), area.group(1) + " 근처", null, null, "");
        }
        String text = squeeze(content);
        // "아사카 신사를 기요미즈데라보다 먼저 갈래" 를 기요미즈데라 "뒤로"로 읽었다 → 기요미즈데라 앞으로 (12-05)
        if ("MOVE".equals(intent) && command.afterRef() != null && BEFORE_TALK.matcher(content).find()) {
            StopRef after = snapshot.refs().get(normalizeRef(command.afterRef()));
            if (after != null && after != ref && after.day() == ref.day() && !nameHits(after, text).isEmpty()) {
                String before = after.index() == 0 ? "START" : "D" + after.day() + "-" + after.index();
                if (before.equals(ref.ref())) before = ref.index() == 0 ? "START" : "D" + ref.day() + "-" + ref.index();
                return new EditCommand("MOVE", ref.ref(), before, command.day(), command.target(), command.slot(),
                        command.choiceIndex(), command.clarifyQuestion(), command.reply(), null);
            }
        }
        boolean meal = ref.type() != StopType.ATTRACTION;
        // "셋째 날 스카이트리 보고 바로 센소지 갈래" 를 스카이트리를 옮기기로 읽었다 → 센소지를 그날 스카이트리 뒤로
        Integer saidDay = dayIn(content);
        if ("MOVE".equals(intent) && saidDay != null && ref.day() == saidDay && command.day() != null && command.day() != saidDay) {
            List<StopRef> others = snapshot.refs().values().stream()
                    .filter(st -> st.type() == StopType.ATTRACTION && st.day() != saidDay && !nameHits(st, text).isEmpty()).toList();
            if (others.size() == 1) return new EditCommand("MOVE", others.get(0).ref(), ref.ref(), saidDay, null, null, null, "");
        }
        if ("REPLACE".equals(intent) && notBlank(command.target()) && squeeze(command.target()).equals(squeeze(ref.name()))) {
            return clarify("'" + ref.name() + "'을(를) 어떻게 바꿀까요? 다른 곳으로 바꾸려면 원하는 곳을, 머무는 시간이면 \"" + ref.name()
                    + " 120분\"처럼 말씀해 주세요.");
        }
        // "거기 빼줘" 인데 최근 대화에 장소가 둘 이상 나왔으면 되묻는다
        // "거기 말고 다른 식당으로" 처럼 끼니를 말했으면 바꿀 곳은 그 끼니다 (12-05)
        boolean mealTalk = ref.type() != StopType.ATTRACTION && MEAL_WORDS.matcher(content).find();
        if (!mealTalk && PRONOUN.matcher(content).find() && snapshot.refs().values().stream().noneMatch(st -> !nameHits(st, text).isEmpty())) {
            int at = snapshot.text().indexOf("[최근 대화]");
            String recent = at < 0 ? "" : squeeze(snapshot.text().substring(at));
            List<String> talked = snapshot.refs().values().stream().filter(st -> !nameHits(st, recent).isEmpty())
                    .map(StopRef::name).distinct().toList();
            if (talked.size() > 1) {
                return clarify("어느 곳인가요? " + String.join(", ", talked) + " 중에서 알려주세요.");
            }
        }
        Set<String> refHits = nameHits(ref, text);
        boolean refMentioned = !refHits.isEmpty() || (meal && (MEAL_WORDS.matcher(content).find() || contains(content, ref.detail())));
        boolean anyMentioned = MEAL_WORDS.matcher(content).find()
                || snapshot.refs().values().stream().anyMatch(s -> !nameHits(s, text).isEmpty());
        if (anyMentioned && !refMentioned) {
            return clarify("말씀하신 곳을 일정에서 정확히 찾지 못했어요. 몇 일차의 어떤 항목인지 알려주세요.");
        }
        boolean dayGiven = DAY_WORDS.matcher(content).find();
        if (dayGiven || snapshot.pending() != null) return command;
        if (!refHits.isEmpty()) {
            List<Integer> sameDays = snapshot.refs().values().stream()
                    .filter(s -> s != ref && s.day() != ref.day() && nameHits(s, text).containsAll(refHits))
                    .map(StopRef::day).distinct().toList();
            if (!sameDays.isEmpty()) {
                List<Integer> days = new ArrayList<>(sameDays);
                days.add(0, ref.day());
                return clarify("'" + String.join(" ", refHits) + "'이(가) " + days.stream().sorted().map(d -> "DAY" + d)
                        .collect(java.util.stream.Collectors.joining("·")) + "에 있어요. 몇 일차인가요?");
            }
        } else if (meal && !"MOVE".equals(intent)) {
            long days = snapshot.refs().values().stream().filter(s -> s.type() == ref.type()).map(StopRef::day).distinct().count();
            if (days > 1) return clarify("몇 일차 " + ref.kindLabel() + "인가요?");
        }
        return command;
    }

    private static final String JOSA = "은는이가을를에도로와과만의랑까요";

    /** 붙여 쓴 글에서 이 말 바로 뒤가 끝·숫자·조사인 곳이 있는지 ("수족관은" O, "타워즈" X) */
    static boolean standsAlone(String squeezedText, String word) {
        for (int i = squeezedText.indexOf(word); i >= 0; i = squeezedText.indexOf(word, i + 1)) {
            int next = i + word.length();
            if (next >= squeezedText.length()) return true;
            char c = squeezedText.charAt(next);
            if (c < '가' || c > '힣' || JOSA.indexOf(c) >= 0) return true;
        }
        return false;
    }

    /** "레고랜드 두 시간만", "수족관 30분 더", "체류 120분으로" (AI 는 REPLACE·MOVE 로 읽었다) */
    private static final Pattern DURATION = Pattern.compile(
            "(\\d{1,3})\\s*분|(\\d{1,2}|한|두|세|네|다섯|여섯|일곱|여덟|아홉|열)\\s*시간(\\s*반)?|반\\s*시간");
    private static final Pattern STAY_TALK = Pattern.compile("체류|머무|머물|더\\s*(보|있|머)|늘려|늘리|줄여|줄이|만\\s*(볼|보|있)|동안|으로\\s*(바꿔|해|줄)|로\\s*(바꿔|해|줄)|더$|더\\s");
    private static final List<String> NUM_WORDS = List.of("한", "두", "세", "네", "다섯", "여섯", "일곱", "여덟", "아홉", "열");

    static EditCommand stayCommand(Snapshot snapshot, String content) {
        if (content == null || snapshot.pending() != null) return null;
        Matcher d = DURATION.matcher(content);
        if (!d.find() || !STAY_TALK.matcher(content).find()) return null;
        int minutes;
        if (d.group(1) != null) minutes = Integer.parseInt(d.group(1));
        else if (d.group(2) != null) {
            String h = d.group(2);
            minutes = (h.chars().allMatch(Character::isDigit) ? Integer.parseInt(h) : NUM_WORDS.indexOf(h) + 1) * 60
                    + (d.group(3) != null ? 30 : 0);
        } else minutes = 30;
        String text = squeeze(content);
        List<StopRef> named = snapshot.refs().values().stream().filter(st -> !nameHits(st, text).isEmpty()).toList();
        Integer day = dayIn(content);
        if (day != null) named = named.stream().filter(st -> st.day() == day).toList();
        if (named.size() != 1) return null;
        boolean more = Pattern.compile("더|늘").matcher(content).find(), less = Pattern.compile("줄|덜").matcher(content).find();
        String target = (more ? "+" : less ? "-" : "") + minutes;
        return new EditCommand("STAY", named.get(0).ref(), null, named.get(0).day(), target, null, null, "");
    }

    private static final Pattern OPTIMIZE_TALK = Pattern.compile("동선|왔다\\s*갔다|이동(만|을|이|거리)?\\s*(짧게|줄|적게|덜)");

    /** "동선 덜 왔다 갔다 하게", "장소는 그대로 두고 이동만 짧게" (AI 는 MOVE 여러 개로 읽었다) */
    static EditCommand optimizeCommand(Snapshot snapshot, String content) {
        if (content == null || snapshot.pending() != null || !OPTIMIZE_TALK.matcher(content).find()) return null;
        if (Pattern.compile("빼|넣|추가|옮겨").matcher(content).find()) return null;
        return new EditCommand("OPTIMIZE", null, null, dayIn(content), null, null, null, "");
    }

    private static final Pattern DAY_NUMBER = Pattern.compile("([1-9])\\s*(일\\s*[차챠]|일째|번째\\s*날)|day\\s*([1-9])", Pattern.CASE_INSENSITIVE);
    private static final List<String> ORDINAL_DAYS = List.of("첫", "둘", "셋", "넷", "다섯", "여섯", "일곱");

    /** 말에 나온 날이 하나면 그 번호 ("2일차", "둘째 날", "첫날", "DAY3"). 없거나 여럿이면 null */
    static Integer dayIn(String content) {
        if (content == null) return null;
        Set<Integer> days = new java.util.TreeSet<>();
        Matcher m = DAY_NUMBER.matcher(content);
        while (m.find()) days.add(Integer.parseInt(m.group(1) != null ? m.group(1) : m.group(3)));
        Matcher w = Pattern.compile("(첫|둘|셋|넷|다섯|여섯|일곱)(째)?\\s*날|(첫|둘|셋|넷|다섯|여섯|일곱)째|이튿날").matcher(content);
        while (w.find()) {
            String word = w.group(1) != null ? w.group(1) : w.group(3);
            days.add(word == null ? 2 : ORDINAL_DAYS.indexOf(word) + 1);
        }
        return days.size() == 1 ? days.iterator().next() : null;
    }

    private static final Pattern UNDO_WORDS = Pattern.compile("취소|되돌|돌려|원래|아까\\s*대로|이전|전으로|복원|무르");
    private static final Pattern PRONOUN = Pattern.compile("거기|그거|그곳|그\\s*곳|저기|이거|그걸|이걸");
    private static final Pattern DEMONSTRATIVE = Pattern.compile("(^|\\s)(이|그|저)\\s*(미술관|박물관|가게|식당|곳|집|카페|장소|절|신사|공원|빵집)|여기|거기|저기");

    /**
     * 넣기 검사 (11-30 채점): "오사카성 둘째 날 넣어줘" 인데 오사카성이 이미 다른 날에 있으면 그 날로 옮기기,
     * 말한 날과 다른 날에 넣으려 하면 말한 날로, "이 미술관 넣어줘" 처럼 어느 곳인지 모르면 되묻기
     */
    static EditCommand fixAdd(Snapshot snapshot, EditCommand command, String content) {
        String text = squeeze(content);
        Integer day = Pattern.compile("다음\\s*날|전\\s*날").matcher(content).find() ? null : dayIn(content);
        List<StopRef> named = snapshot.refs().values().stream()
                .filter(st -> st.type() == StopType.ATTRACTION && !nameHits(st, text).isEmpty()).toList();
        if (day != null && named.size() == 1 && named.get(0).day() != day) {
            StopRef stop = named.get(0);
            String after = null;
            DayView view = snapshot.day(day);
            if (view != null && Pattern.compile("점심\\s*(직전|전|먹기\\s*전)").matcher(content).find()) {
                for (StopRef st : view.stops()) {
                    if (st.type() == StopType.LUNCH) {
                        after = st.index() == 0 ? "START" : view.stops().get(st.index() - 1).ref();
                        break;
                    }
                }
            }
            return new EditCommand("MOVE", stop.ref(), after, day, null, null, null, "");
        }
        if (DEMONSTRATIVE.matcher(content).find() && named.isEmpty()) {
            return clarify("어느 곳인지 이름이나 구글 지도 링크를 알려주세요.");
        }
        if (day != null && command.day() != null && !day.equals(command.day()) && snapshot.day(day) != null) {
            return new EditCommand("ADD", null, null, day, command.target(), command.slot(), null, null, "", null);
        }
        return command;
    }

    private static final Pattern MEAL_ONLY = Pattern.compile("(점심|저녁|카페)\\s*만\\s*(.{1,15}?)\\s*(으로|로)(\\s|$|바꿔|해|줘)");

    /**
     * AI 가 ONLY 로 잘못 읽은 말 되살리기 (11-30 재채점): "3일차 저녁만 야키니쿠로" → 그날 저녁 바꾸기,
     * "DAY2 카페 하나만" → 그날 카페 넣기, "2일차 니조성만 다음 날 점심 먹기 전에 갈래" → 다음 날 점심 앞으로 옮기기. 못 하면 null
     */
    static EditCommand recoverFromOnly(Snapshot snapshot, String content) {
        Integer day = dayIn(content);
        if (day == null || snapshot.day(day) == null) return null;
        DayView view = snapshot.day(day);
        Matcher meal = MEAL_ONLY.matcher(content);
        if (meal.find()) {
            StopType type = switch (meal.group(1)) {
                case "점심" -> StopType.LUNCH;
                case "저녁" -> StopType.DINNER;
                default -> StopType.CAFE;
            };
            StopRef existing = view.stops().stream().filter(st -> st.type() == type).findFirst().orElse(null);
            if (existing != null) return new EditCommand("REPLACE", existing.ref(), null, day, meal.group(2).strip(), null, null, "");
            return new EditCommand("ADD", null, null, day, meal.group(2).strip(), type.name(), null, null, "", null);
        }
        if (Pattern.compile("카페\\s*(하나|한\\s*곳|한\\s*군데)").matcher(content).find()) {
            boolean has = view.stops().stream().anyMatch(st -> st.type() == StopType.CAFE);
            return has ? null : new EditCommand("ADD", null, null, day, null, "CAFE", null, null, "", null);
        }
        if (Pattern.compile("다음\\s*날").matcher(content).find() && snapshot.day(day + 1) != null) {
            String text = squeeze(content);
            List<StopRef> named = view.stops().stream()
                    .filter(st -> st.type() == StopType.ATTRACTION && !nameHits(st, text).isEmpty()).toList();
            if (named.size() != 1) return null;
            DayView next = snapshot.day(day + 1);
            String after = null;
            if (Pattern.compile("점심\\s*(직전|전|먹기\\s*전)").matcher(content).find()) {
                for (StopRef st : next.stops()) {
                    if (st.type() == StopType.LUNCH) {
                        after = st.index() == 0 ? "START" : next.stops().get(st.index() - 1).ref();
                        break;
                    }
                }
            }
            return new EditCommand("MOVE", named.get(0).ref(), after, day + 1, null, null, null, "");
        }
        return null;
    }

    /** 말 속에 나온 항목 이름 조각 (공백으로 나눈 두 글자 이상, 또는 이름 전체) */
    private static Set<String> nameHits(StopRef s, String squeezedText) {
        Set<String> hits = new java.util.LinkedHashSet<>();
        String whole = squeeze(s.name());
        if (whole.length() >= 2 && squeezedText.contains(whole)) hits.add(whole);
        for (String part : s.name().split("[\\s·・()（）]+")) {
            String t = squeeze(part);
            // "타워"·"수족관"처럼 종류 말 하나는 다른 이름의 일부가 아닐 때만 (12-05: "JR 센트럴 타워즈"가 "미라이 타워"로 잡혔다)
            if (PLACE_SUFFIX.matcher(t).replaceFirst("").isEmpty()) {
                if (t.length() >= 2 && standsAlone(squeezedText, t)) hits.add(t);
                continue;
            }
            if (t.length() >= 2 && squeezedText.contains(t)) hits.add(t);
        }
        return hits;
    }

    /** "레고랜드 두 시간만", "수족관 30분 더": 머무는 시간 (target = "120" · "+30" · "-30") */
    private Outcome proposeStay(Long tripId, Snapshot snapshot, EditCommand command) {
        StopRef stop = snapshot.refs().get(normalizeRef(command.stopRef()));
        if (stop == null) return Outcome.reply("머무는 시간을 바꿀 곳을 찾지 못했어요. 몇 일차의 어떤 장소인지 알려주세요.");
        Matcher m = Pattern.compile("([+-]?)\\s*(\\d{1,3})").matcher(String.valueOf(command.target()));
        if (!m.find()) return Outcome.reply("몇 분으로 바꿀지 알려주세요. (예: \"" + stop.name() + " 120분\", \"30분 더\")");
        int now = readTransaction.execute(st -> itineraryRepository.findFirstByTripIdOrderByVersionNoDesc(tripId)
                .flatMap(it -> it.getDays().stream().flatMap(d -> d.getStops().stream())
                        .filter(x -> java.util.Objects.equals(x.getId(), stop.stopId())).findFirst())
                .map(ItineraryStop::getStayMinutes).orElse(0));
        int value = Integer.parseInt(m.group(2));
        int minutes = "+".equals(m.group(1)) ? now + value : "-".equals(m.group(1)) ? now - value : value;
        if (minutes < 10 || minutes > 600) return Outcome.reply("머무는 시간은 10분에서 600분(10시간) 사이로 정해 주세요.");
        if (minutes == now) return Outcome.reply("'" + stop.name() + "'은(는) 이미 " + now + "분 머물러요.");
        PendingEdit.Item item = new PendingEdit.Item(STAY, stop.day(), stop.key(), null, null, (long) minutes, null,
                "DAY" + stop.day() + " '" + stop.name() + "' 머무는 시간 " + now + "분 → " + minutes + "분");
        PendingEdit pending = new PendingEdit(PendingEdit.BATCH, snapshot.version(), null, null, null, null, List.of(),
                null, null, null, null, List.of(item));
        return Outcome.reply(item.label() + "\n이렇게 바꿀까요? 뒤 일정 시각도 다시 계산해요.", pending);
    }

    static final String OPTIMIZE = "OPTIMIZE";

    /** "동선 덜 왔다 갔다 하게": 그날 동선 정리 (식당·카페 자리는 그대로, 관광지 순서만) */
    private Outcome proposeOptimize(Snapshot snapshot, EditCommand command) {
        Integer day = command.day();
        if (day == null || snapshot.day(day) == null) return Outcome.reply("몇 일차 동선을 정리할까요?");
        PendingEdit.Item item = new PendingEdit.Item(OPTIMIZE, day, null, null, null, null, null, "DAY" + day + " 동선 정리");
        PendingEdit pending = new PendingEdit(PendingEdit.BATCH, snapshot.version(), null, null, null, null, List.of(),
                null, null, null, null, List.of(item));
        return Outcome.reply("DAY" + day + " 동선을 짧게 정리할까요? 식당·카페 자리는 그대로 두고 관광지 순서만 바꿔요.", pending);
    }

    // ===================== 그날은 한 곳만 (11-30) =====================

    /** 하루를 다 쓰는 곳 (테마파크·놀이공원·동물원 등): 점심도 안에서 먹는다고 보고 머무는 시간을 길게 */
    private static final Pattern FULL_DAY = Pattern.compile("테마파크|놀이공원|amusement_park|theme_park|water_park|동물원|zoo|수족관|aquarium|파크|パーク|ユニバーサル|유니버설|USJ|ディズニー|디즈니|ランド|랜드",
            Pattern.CASE_INSENSITIVE);
    static final int FULL_DAY_STAY = 360;
    static final int ONLY_STAY = 180;

    /**
     * "그날은 지브리 파크만": 그날 다른 관광지·카페를 빼고 그곳 머무는 시간을 늘린다. 저녁은 둔다.
     * 하루를 다 쓰는 곳이면 점심도 빼고(안에서) 6시간, 아니면 점심은 두고 3시간. 한 번에 확인받는다 (여러 변경과 같은 방식)
     */
    private Outcome proposeOnly(Snapshot snapshot, EditCommand command) {
        StopRef keep = snapshot.refs().get(normalizeRef(command.stopRef()));
        if (keep == null) return Outcome.reply("그날 남길 곳을 찾지 못했어요. 몇 일차의 어떤 장소인지 알려주세요.");
        if (keep.type() != StopType.ATTRACTION) return Outcome.reply("관광지 하나만 남기는 것만 할 수 있어요.");
        DayView day = snapshot.day(keep.day());
        boolean fullDay = FULL_DAY.matcher(keep.name() + " " + keep.detail()).find();
        List<PendingEdit.Item> items = new ArrayList<>();
        List<String> removed = new ArrayList<>();
        for (StopRef s : day.stops()) {
            if (s == keep) continue;
            boolean drop = s.type() == StopType.ATTRACTION || s.type() == StopType.CAFE || (fullDay && s.type() == StopType.LUNCH);
            if (!drop) continue;
            items.add(new PendingEdit.Item(PendingEdit.DELETE, s.day(), s.key(), null, null, null, null,
                    "DAY" + s.day() + " '" + s.name() + "' 빼기"));
            removed.add(s.name());
        }
        int stay = fullDay ? FULL_DAY_STAY : ONLY_STAY;
        items.add(new PendingEdit.Item(STAY, keep.day(), keep.key(), null, null, (long) stay, null,
                "'" + keep.name() + "' 머무는 시간 " + (stay / 60) + "시간"));
        StringBuilder sb = new StringBuilder("DAY" + keep.day() + "는 '" + keep.name() + "' 하나만 가는 날로 바꿀까요?\n");
        sb.append(removed.isEmpty() ? "- 뺄 곳은 없어요.\n" : "- 빼는 곳: " + String.join(", ", removed) + "\n");
        sb.append("- '").append(keep.name()).append("'에 ").append(stay / 60).append("시간 머물러요")
                .append(fullDay ? " (점심은 안에서 드시는 걸로 봤어요)" : "").append(".\n");
        sb.append("- 저녁은 그대로 둬요. 머무는 시간은 일정 화면에서 바꿀 수 있어요.");
        PendingEdit pending = new PendingEdit(PendingEdit.BATCH, snapshot.version(), null, null, null, null, List.of(),
                null, null, null, null, items);
        return Outcome.reply(sb.toString(), pending);
    }

    static final String STAY = "STAY";

    /** "2일차 제목(을/도) 지브리파크로 (바꿔줘)", "DAY2 제목 원래대로" */
    private static final Pattern TITLE = Pattern.compile(
            "^\\s*(?:day\\s*)?([1-9])\\s*(?:일\\s*차|일째|번째\\s*날|날)?\\s*(?:의|은|는|에)?\\s*(?:날\\s*)?제목(?:\\s*(?:을|은|는|도|를|이)\\s+|\\s*)"
                    + "[\"'“‘]?(.{1,30}?)[\"'”’]?\\s*(?:으로|로)\\s*(?:바꿔|바꾸|바꿀|변경|수정|정해|해|고쳐|하자|할래)?\\s*(?:줘|주세요|줄래|줄래요|주라|요|해줘|해 줘|해주세요)?[\\s.!~?]*$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TITLE_RESET = Pattern.compile("^(원래|원래대|원래대로|처음|처음대|처음대로|기본|기본값|지역\\s*이름)$");

    record DayTitle(int day, String title) {
    }

    /** 날 제목 바꾸기 말이면 (날, 제목). 제목이 "원래대로" 등이면 title = null (지역 이름으로) */
    static DayTitle dayTitle(String content) {
        if (content == null) return null;
        Matcher m = TITLE.matcher(content.strip());
        if (!m.matches()) return null;
        String t = m.group(2).strip();
        if (t.isEmpty()) return null;
        return new DayTitle(Integer.parseInt(m.group(1)), TITLE_RESET.matcher(t).matches() ? null : t);
    }

    /** "○○만 갈 거야·갔다가·보고" (빼라는 말은 없음) — AI 가 DELETE 로 읽던 말 (11-30) */
    private static final Pattern ONLY_WORDS = Pattern.compile("만\\s*(가|갈|갔|가고|가서|다녀|들르|들를|보|볼|봤|있|놀|즐기|하루|남기|남겨|남길|남겨|둘|두고)");
    private static final Pattern DELETE_WORDS = Pattern.compile("빼|빠지|지워|지우|삭제|없애|취소|안\\s*갈|안\\s*가|말고|제외");
    private static final Pattern DAY_IN_TEXT = Pattern.compile("([1-9])\\s*(일\\s*차|일째|번째\\s*날|day)", Pattern.CASE_INSENSITIVE);

    private static final Pattern ONLY_NAME = Pattern.compile("([^\\s,.!?]+(?:\\s[^\\s,.!?]+)?)만\\s*(가|갈|갔|다녀|들르|들를|보|볼|봤|있|놀|즐기|하루|남기|남겨|남길|둘|두고)");

    /**
     * "그날은 ○○만" 꼴이면 AI 없이: 말 속에 "이름+만" 으로 나온 관광지 하나 (말에 날이 있으면 그날에서).
     * 그 이름이 그날 일정에 없으면 다른 곳을 빼지 않고 어떻게 할지 안내한다 (11-30: 이미 빠진 곳을 두고 나머지를 다 빼던 것)
     */
    static EditCommand onlyCommand(Snapshot snapshot, String content) {
        if (content == null || !isOnlyTalk(content) || isPlanTalk(content)) return null;
        String text = squeeze(content);
        Matcher dm = DAY_IN_TEXT.matcher(content);
        Integer day = dm.find() ? Integer.parseInt(dm.group(1)) : null;
        StopRef found = null;
        StopRef elsewhere = null;
        for (StopRef s : snapshot.refs().values()) {
            if (s.type() != StopType.ATTRACTION) continue;
            String name = squeeze(s.name());
            if (name.length() < 2 || !text.contains(name + "만")) continue;
            if (day != null && s.day() != day) {
                elsewhere = s;
                continue;
            }
            if (found != null && found.day() != s.day()) return null;    // 여러 날에 같은 이름 → AI 에 맡김
            found = s;
        }
        Matcher nm = ONLY_NAME.matcher(content);
        String name = nm.find() ? stripDayWords(nm.group(1)) : null;
        if (found == null && elsewhere == null && name != null && squeeze(name).length() >= 2) {
            // "지브리만" 처럼 이름 일부만 말한 경우: 그 글자가 든 관광지가 하나면 그곳
            String part = squeeze(name);
            List<StopRef> partial = snapshot.refs().values().stream()
                    .filter(s -> s.type() == StopType.ATTRACTION && (day == null || s.day() == day))
                    .filter(s -> squeeze(s.name()).contains(part)).toList();
            if (partial.size() == 1) found = partial.get(0);
            else if (partial.size() > 1) return null;
        }
        if (found != null) return new EditCommand("ONLY", found.ref(), null, found.day(), null, null, null, "");
        if (elsewhere != null) {
            return clarify("'" + elsewhere.name() + "'은(는) 지금 DAY" + elsewhere.day() + "에 있어요. DAY" + day
                    + "로 옮기려면 \"" + elsewhere.name() + " DAY" + day + "로 옮겨줘\"라고 말씀해 주시고, 옮긴 뒤에 다시 \"그날은 "
                    + elsewhere.name() + "만\"이라고 해 주세요.");
        }
        return clarify(missingOnly(name, day));
    }

    /** AI 가 "○○만 갈 거야" 를 빼기로 읽었으면 바로잡는다: 그 이름이 일정에 있으면 ONLY, 없으면 아무것도 빼지 않고 안내 */
    static EditCommand onlyGuard(Snapshot snapshot, EditCommand command, String content) {
        if (command == null || content == null || !isOnlyTalk(content)) return command;
        boolean deletes = "DELETE".equals(command.intent())
                && (!command.hasMore() || command.steps().stream().allMatch(st -> "DELETE".equals(st.intent())));
        if (!deletes) return command;
        StopRef ref = snapshot.refs().get(normalizeRef(command.stopRef()));
        log.info("[ChatEdit] DELETE → ONLY (\"만 가\" 말)");
        if (ref != null && ref.type() == StopType.ATTRACTION && !command.hasMore()) {
            return new EditCommand("ONLY", command.stopRef(), null, ref.day(), null, null, null, "");
        }
        Matcher dm = DAY_IN_TEXT.matcher(content);
        Matcher nm = ONLY_NAME.matcher(content);
        return clarify(missingOnly(nm.find() ? stripDayWords(nm.group(1)) : null, dm.find() ? Integer.parseInt(dm.group(1)) : null));
    }

    private static String missingOnly(String name, Integer day) {
        String place = name == null || name.isBlank() ? "그곳" : "'" + name + "'";
        return place + "이(가) 지금 " + (day == null ? "일정" : "DAY" + day + " 일정") + "에 없어서 다른 곳은 그대로 뒀어요. "
                + "방금 뺀 거라면 \"되돌려줘\"라고 해 주시고, 새로 넣으려면 구글 지도 링크를 붙여 주세요. "
                + "넣은 뒤에 다시 \"그날은 " + (name == null || name.isBlank() ? "○○" : name) + "만\"이라고 하면 하루를 그곳으로 맞춰 드릴게요.";
    }

    private static String stripDayWords(String s) {
        return s.replaceAll("^.*?([1-9]\\s*(일\\s*차|일째|번째\\s*날)(은|는|에|에는)?\\s*)", "")
                .replaceAll("^(그날은|그날|그\\s*날은|이날은)\\s*", "").strip();
    }

    private static EditCommand clarify(String question) {
        return new EditCommand("OTHER", null, null, null, null, null, question, "");
    }

    /** "나머지는 빼줘·다른 데는 지워" 는 빼기 말이 있어도 "그곳만" 이다 */
    private static final Pattern REST = Pattern.compile("나머지|다른\\s*(곳|데|관광지|일정)|그\\s*외");

    /** "120분만 볼게", "두 시간만" 은 머무는 시간 이야기 (11-30 채점: "레고랜드 120분만 볼게" 를 그곳만 가는 날로 읽었다) */
    private static final Pattern DURATION_ONLY = Pattern.compile("(\\d+\\s*(분|시간)|(한|두|세|네|다섯|여섯|반)\\s*시간|반나절)\\s*(만|정도만)");

    /** "그곳만"에 출발 시각·끼니·동네·짐 같은 조건이 더 붙은 말은 AI 가 그날 다시 짜기(PLAN)로 읽게 둔다 (12-05) */
    private static final Pattern PLAN_TALK = Pattern.compile(
            "\\d{1,2}\\s*시(?!간)|\\d{1,2}:\\d{2}|(점심|저녁)\\S*\\s*(은|는)?\\s*\\S*\\s*(근처|먹|으로|로|안\\s*먹|빼)|근처에서|짐|체크아웃|출발|늦잠|쇼핑");

    static boolean isPlanTalk(String content) {
        return content != null && PLAN_TALK.matcher(content).find();
    }

    private static boolean isOnlyTalk(String content) {
        return ONLY_WORDS.matcher(content).find() && !DURATION_ONLY.matcher(content).find()
                && (!DELETE_WORDS.matcher(content).find() || REST.matcher(content).find());
    }

    // ===================== 구글 지도 링크 (11-30) =====================

    /**
     * 링크가 든 메시지: 링크 장소를 확인(막힌 곳이면 이유)하고, 같은 말에 날·항목이 있으면 그 자리 제안, 없으면 몇 일차에 넣을지 묻는다.
     * 말의 나머지는 AI 로 읽는다 (링크는 "[링크 장소: 이름]" 으로 바꿔서)
     */
    private Outcome linkMessage(Long userId, Long tripId, Snapshot snapshot, String content) {
        Trip trip = readTransaction.execute(st -> tripRepository.findById(tripId)
                .orElseThrow(() -> new NotFoundException("여행을 찾을 수 없습니다.")));
        var link = placeLinkService.resolve(userId, trip, content);
        var place = link.place();
        String name = display(place.nameKo(), place.name());
        if (!link.check().allowed()) {
            return Outcome.reply("'" + name + "'은(는) 일정에 넣을 수 없어요: " + String.join(", ", link.check().blocks()));
        }
        String kind = link.check().kind() != null ? link.check().kind() : place.type();
        String warn = link.check().warnings().isEmpty() ? "" : "\n참고: " + String.join(" ", link.check().warnings());
        PendingEdit.Item item = linkItem(link);

        // 링크 말고 남은 말 → 명령 (날·바꿀 항목)
        String rest = URL.matcher(content).replaceAll(" ").strip();
        // "2일차 (링크) 여기만 / 여기 갔다가 숙소로" → 그날을 이곳 하나로 (11-30)
        if (PlaceItem_ATTRACTION.equals(kind) && isLinkOnlyTalk(rest)) {
            Matcher dm = DAY_IN_TEXT.matcher(rest);
            if (dm.find() && snapshot.day(Integer.parseInt(dm.group(1))) != null) {
                String category = place.category() == null ? "" : place.category();
                return proposeLinkOnly(snapshot, item, Integer.parseInt(dm.group(1)), name, category);
            }
        }
        EditCommand command = rest.length() < 2 ? null : askAi(snapshot, rest + " [링크 장소: " + name + "]");
        if (command != null && "REPLACE".equals(command.intent())) {
            StopRef stop = snapshot.refs().get(normalizeRef(command.stopRef()));
            if (stop != null) {
                PendingEdit pending = new PendingEdit(PendingEdit.REPLACE_LINK, snapshot.version(), stop.stopId(), stop.day(),
                        null, null, List.of(), stop.name(), null, kind, null, List.of(item));
                return Outcome.reply("DAY" + stop.day() + " " + stop.kindLabel() + ": " + stop.name() + " → " + name
                        + warn + "\n이렇게 바꿀까요?", pending);
            }
        }
        Integer day = command == null ? null : command.day();
        if (day != null && snapshot.day(day) != null) {
            return proposeLinkAdd(snapshot, item, day, command.afterRef(), command.slot());
        }
        PendingEdit pending = new PendingEdit(PendingEdit.ADD_LINK, snapshot.version(), null, null, null, null, List.of(),
                null, null, kind, null, List.of(item));
        return Outcome.reply("링크 장소: " + name + warn + "\n몇 일차에 넣을까요? (예: \"3일차\", \"2일차 점심으로\")", pending);
    }

    /**
     * 링크 장소를 넣으려고 기다리는 중에 되묻기·안내만 했으면(바꾼 것도 새 확인도 없음) 링크 기다림을 그대로 둔다.
     * 12-04: "몇 일차?" → "2일차" → "지브리 파크만 갈래" 를 못 알아들어 되물은 뒤, 다음 말에서 링크를 잊고
     * '지브리 파크가 일정에 없어요'라고 했다. 취소("아니요")만 기다림을 끝낸다
     */
    static Outcome keepLinkPending(PendingEdit before, EditCommand command, Outcome outcome) {
        if (!isLinkPending(before) || outcome == null) return outcome;
        if (outcome.pending() != null || outcome.itinerary() != null || outcome.marker() != null) return outcome;
        if (command != null && "CANCEL".equals(command.intent())) return outcome;
        return Outcome.reply(outcome.reply(), before);
    }

    /** 링크 장소를 넣으려고(또는 바꾸려고) 기다리는 중인지 */
    static boolean isLinkPending(PendingEdit pending) {
        return pending != null && (PendingEdit.ADD_LINK.equals(pending.kind()) || PendingEdit.REPLACE_LINK.equals(pending.kind()))
                && pending.items() != null && !pending.items().isEmpty();
    }

    /** 기다리는 링크 장소 이름 (참고 문구 앞까지) */
    static String linkName(PendingEdit pending) {
        String label = pending.items().get(0).label();
        return label == null ? "" : label.contains("\n") ? label.substring(0, label.indexOf('\n')) : label;
    }

    /** 띄어쓰기·대소문자를 무시하고 한쪽이 다른 쪽을 포함하면 같은 곳으로 본다 ("지브리파크" = "지브리 파크") */
    static boolean sameName(String a, String b) {
        if (a == null || b == null) return false;
        String x = a.replaceAll("\\s", "").toLowerCase(Locale.ROOT), y = b.replaceAll("\\s", "").toLowerCase(Locale.ROOT);
        return !x.isEmpty() && !y.isEmpty() && (x.contains(y) || y.contains(x));
    }

    /** 링크 장소를 기다리는 중 "○○만 (그날) 갔다 올게", "거기만", "하루 종일" */
    private static final Pattern LINK_ONLY_PENDING = Pattern.compile(
            "만\\s*(그\\s*날|그날은|하루|하루\\s*종일)?\\s*(가|갈|갔|다녀|보|볼|있|놀)|(여기|거기|저기|이곳|그곳)\\s*만|하루\\s*종일");

    /** 확인한 링크 장소 → 대기 항목 (우리 데이터에 있으면 A:/R: 번호, 없으면 G: 구글 장소) */
    static PendingEdit.Item linkItem(com.example.japantravelplanner.place.PlaceLinkService.LinkPlace link) {
        var place = link.place();
        String name = display(place.nameKo(), place.name());
        String kind = link.check().kind() != null ? link.check().kind() : place.type();
        String key = place.id() != null ? (PlaceItem_ATTRACTION.equals(kind) ? "A:" : "R:") + place.id() : "G:" + place.placeId();
        String warn = link.check().warnings().isEmpty() ? "" : "\n참고: " + String.join(" ", link.check().warnings());
        return new PendingEdit.Item("LINK", 0, key, null, null, place.id(), kind, name + warn);
    }

    // ===================== 취향 대화에서 받은 링크 (12-04) =====================
    // 12-04 사용자: 취향 대화에서 지브리 파크 링크를 줬는데 일정에도 없고, 일정 수정 채팅에서도 다시 링크를 달라고 했다.
    // 취향 대화의 링크는 AI 가 읽을 수 없는 짧은 주소라 그냥 지나갔다 → 받은 자리에서 장소를 확인해 표시를 남기고,
    // 일정을 만든 직후 그 장소를 몇 일차에 넣을지 묻는다 (다음 말 "2일차", "2일차는 지브리 파크만"이 바로 통한다)

    static final String WISH_LINK = "WISH_LINK";

    /** 취향 대화 메시지의 링크 확인 결과. aiText = 링크를 "[링크 장소: 이름]"으로 바꾼 말, marker = 답 메시지에 남길 표시(JSON) */
    public record WishLink(String aiText, String marker, String name, String blocked) {
    }

    /** 취향 대화 메시지에 구글 지도 링크가 있으면 장소를 확인한다. 링크가 없거나 확인하지 못하면 null */
    public WishLink wishLink(Long userId, Trip trip, String content) {
        if (placeLinkService == null || content == null || !URL.matcher(content).find()) return null;
        try {
            var link = placeLinkService.resolve(userId, trip, content);
            String name = display(link.place().nameKo(), link.place().name());
            if (!link.check().allowed()) {
                String why = String.join(", ", link.check().blocks());
                return new WishLink(URL.matcher(content).replaceAll(" [링크 장소: " + name + " (일정에 넣을 수 없는 곳: " + why + ")] "),
                        null, name, why);
            }
            PendingEdit marker = new PendingEdit(WISH_LINK, 0, null, null, null, null, List.of(), null, null,
                    link.check().kind(), null, List.of(linkItem(link)));
            return new WishLink(URL.matcher(content).replaceAll(" [링크 장소: " + name + "] "),
                    jsonMapper.writeValueAsString(marker), name, null);
        } catch (RuntimeException e) {
            log.info("[Chat] 취향 대화 링크를 확인하지 못함: {}", e.getMessage());
            return null;
        }
    }

    /** 일정을 만든 직후 남길 질문과 대기 변경(JSON). 취향 대화에서 받은 링크 장소 중 아직 일정에 없는 첫 곳. 없으면 null */
    public record WishFollowUp(String text, String pendingJson) {
    }

    public WishFollowUp wishFollowUp(Long tripId, Itinerary itinerary) {
        Set<String> inItinerary = new java.util.HashSet<>();
        for (ItineraryDay day : itinerary.getDays()) {
            for (ItineraryStop stop : day.getStops()) {
                if (stop.isGooglePlace()) inItinerary.add("G:" + stop.getPlaceId());
                else if (stop.getAttraction() != null) inItinerary.add("A:" + stop.getAttraction().getId());
                else if (stop.getRestaurant() != null) inItinerary.add("R:" + stop.getRestaurant().getId());
            }
        }
        Map<String, PendingEdit.Item> wished = new LinkedHashMap<>();
        for (ChatMessage m : chatMessageRepository.findByTripIdOrderByIdAsc(tripId)) {
            if (m.getRole() != ChatRole.ASSISTANT || m.getPendingEdit() == null || !m.getPendingEdit().contains(WISH_LINK)) continue;
            PendingEdit p = readPending(m.getPendingEdit());
            if (p == null || !WISH_LINK.equals(p.kind()) || p.items() == null) continue;
            for (PendingEdit.Item item : p.items()) {
                if (!inItinerary.contains(item.key())) wished.putIfAbsent(item.key(), item);
            }
        }
        if (wished.isEmpty()) return null;
        PendingEdit.Item first = wished.values().iterator().next();
        String name = first.label().contains("\n") ? first.label().substring(0, first.label().indexOf('\n')) : first.label();
        PendingEdit pending = new PendingEdit(PendingEdit.ADD_LINK, itinerary.getVersionNo(), null, null, null, null, List.of(),
                null, null, first.stopType(), null, List.of(first));
        String more = wished.size() > 1
                ? " (링크로 주신 곳이 " + wished.size() + "곳이에요. 이곳을 넣은 뒤 나머지는 링크를 다시 붙여 주세요.)" : "";
        String text = "취향 대화에서 주신 '" + name + "'는 몇 일차에 넣을까요?" + more
                + "\n예: \"2일차\", \"2일차는 " + name + "만\"";
        return new WishFollowUp(text, jsonMapper.writeValueAsString(pending));
    }

    /** 링크와 같이 온 "여기만·여기 갔다가 (숙소로) 돌아와서" (빼라는 말 없음) */
    private static final Pattern LINK_ONLY = Pattern.compile(
            "(여기|거기|저기|이곳|그곳|이\\s*곳|그\\s*곳)\\s*(만|갔다|다녀|가서|하루|종일)|하루\\s*종일|만\\s*(가|갈|갔|다녀|보|볼|있|놀)");

    static boolean isLinkOnlyTalk(String rest) {
        return rest != null && LINK_ONLY.matcher(rest).find() && !DELETE_WORDS.matcher(rest).find();
    }

    /** 링크 장소를 그날 넣고, 그날 다른 관광지·카페(하루짜리면 점심도)를 빼고, 그곳에 오래 머물게 — 한 번에 확인 */
    private Outcome proposeLinkOnly(Snapshot snapshot, PendingEdit.Item link, int day, String name, String category) {
        DayView view = snapshot.day(day);
        boolean fullDay = FULL_DAY.matcher(name + " " + category).find();
        List<PendingEdit.Item> items = new ArrayList<>();
        boolean already = view.stops().stream().anyMatch(s -> s.key().equals(link.key()));
        if (!already) {
            items.add(new PendingEdit.Item(ADD_PLACE, day, link.key(), null, null, link.optionId(), PlaceItem_ATTRACTION,
                    "DAY" + day + " '" + name + "' 넣기"));
        }
        List<String> removed = new ArrayList<>();
        for (StopRef s : view.stops()) {
            if (s.key().equals(link.key())) continue;
            boolean drop = s.type() == StopType.ATTRACTION || s.type() == StopType.CAFE || (fullDay && s.type() == StopType.LUNCH);
            if (!drop) continue;
            items.add(new PendingEdit.Item(PendingEdit.DELETE, day, s.key(), null, null, null, null,
                    "DAY" + day + " '" + s.name() + "' 빼기"));
            removed.add(s.name());
        }
        int stay = fullDay ? FULL_DAY_STAY : ONLY_STAY;
        items.add(new PendingEdit.Item(STAY, day, link.key(), null, null, (long) stay, null,
                "'" + name + "' 머무는 시간 " + (stay / 60) + "시간"));
        String warn = link.label().contains("\n") ? link.label().substring(link.label().indexOf('\n')) : "";
        StringBuilder sb = new StringBuilder("DAY" + day + "는 '" + name + "' 하나만 가는 날로 바꿀까요?\n");
        sb.append(removed.isEmpty() ? "- 뺄 곳은 없어요.\n" : "- 빼는 곳: " + String.join(", ", removed) + "\n");
        sb.append("- '").append(name).append("'에 ").append(stay / 60).append("시간 머물러요")
                .append(fullDay ? " (점심은 안에서 드시는 걸로 봤어요)" : "").append(".\n");
        sb.append("- 저녁은 그대로 둬요. 저녁 장소를 숙소 근처로 바꾸려면 \"저녁 숙소 근처로 바꿔줘\"라고 해 주세요.");
        sb.append(warn);
        PendingEdit pending = new PendingEdit(PendingEdit.BATCH, snapshot.version(), null, null, null, null, List.of(),
                null, null, null, null, items);
        return Outcome.reply(sb.toString(), pending);
    }

    static final String ADD_PLACE = "ADD_PLACE";

    private static final String PlaceItem_ATTRACTION = com.example.japantravelplanner.place.PlaceItem.ATTRACTION;

    /** 이름으로 말한 관광지를 여행 도시 전체에서 찾아 넣자고 한다. 하루를 다 쓰는 곳이면 그날을 그곳 중심으로 다시 짠다 (못 찾으면 null) */
    private Outcome addByName(Long userId, Long tripId, Snapshot snapshot, int day, String afterRef, String target) {
        if (placeSearch == null || target == null) return null;
        String core = PLACE_SUFFIX.matcher(squeeze(target)).replaceFirst("");
        List<com.example.japantravelplanner.place.PlaceItem> found = readTransaction.execute(st -> {
            Trip trip = tripRepository.findById(tripId).orElse(null);
            if (trip == null) return List.<com.example.japantravelplanner.place.PlaceItem>of();
            List<com.example.japantravelplanner.place.PlaceItem> r = placeSearch.search(trip, target, PlaceItem_ATTRACTION, 3);
            if (r.isEmpty() && core.length() >= 2) r = placeSearch.search(trip, core, PlaceItem_ATTRACTION, 3);
            return r;
        });
        if (found == null || found.isEmpty()) return null;
        var p = found.get(0);
        if (p.id() != null && com.example.japantravelplanner.itinerary.candidate.FullDayParks.NAMES.contains(p.name())) {
            EditCommand.DayPlan plan = new EditCommand.DayPlan(day, List.of(display(p.nameKo(), p.name())), null, null, null,
                    "KEEP", null, null, "KEEP", null, null, List.of(), null, null);
            return proposePlan(userId, tripId, snapshot, new EditCommand("PLAN", null, null, day, null, null, null, null, "",
                    List.of(), List.of(plan)));
        }
        String name = display(p.nameKo(), p.name()) + (p.cityLabel() == null ? "" : " (" + p.cityLabel() + ")");
        PendingEdit.Item item = new PendingEdit.Item(ADD_PLACE, day, "A:" + p.id(), null, null, p.id(), PlaceItem_ATTRACTION, name);
        log.info("[ChatEdit] 이름으로 찾은 관광지 넣기 제안 tripId={} DAY{} {}", tripId, day, p.name());
        return proposeLinkAdd(snapshot, item, day, afterRef, null);
    }

    /** 링크 장소를 그날 어디에 넣을지 정해서 묻는다 (관광지 = 저녁 앞, 식당 = 비어 있는 끼니 자리, 카페 = 저녁 앞) */
    private Outcome proposeLinkAdd(Snapshot snapshot, PendingEdit.Item item, int day, String afterRef, String slot) {
        DayView view = snapshot.day(day);
        if (view == null) return Outcome.reply("DAY" + day + "는 일정에 없어요. 몇 일차에 넣을지 다시 알려주세요.");
        StopType type = typeForLink(item.stopType(), slot, view);
        StopRef after = "START".equalsIgnoreCase(String.valueOf(afterRef)) ? null : snapshot.refs().get(normalizeRef(afterRef));
        int position = "START".equalsIgnoreCase(String.valueOf(afterRef)) ? 0
                : after != null && after.day() == day ? after.index() + 1
                : type == StopType.ATTRACTION ? view.defaultAddPosition() : view.defaultPosition(type);
        PendingEdit pending = new PendingEdit(PendingEdit.ADD_LINK, snapshot.version(), null, day, position, null, List.of(),
                null, null, type.name(), null, List.of(item));
        String place = position == 0 ? "맨 앞" : position >= view.stops().size() ? "맨 뒤"
                : "'" + view.stops().get(position - 1).name() + "' 다음";
        return Outcome.reply("DAY" + day + " " + place + "에 " + kindLabel(type) + "(으)로 넣을까요?\n" + item.label(), pending);
    }

    /** 링크 장소의 역할: 관광지·카페는 그대로, 식당은 말한 끼니 → 그날 비어 있는 끼니(점심 먼저) → 저녁 */
    static StopType typeForLink(String kind, String slot, DayView view) {
        if (com.example.japantravelplanner.place.PlaceItem.CAFE.equals(kind)) return StopType.CAFE;
        if (!com.example.japantravelplanner.place.PlaceItem.RESTAURANT.equals(kind)) return StopType.ATTRACTION;
        StopType said = slotOf(slot);
        if (said == StopType.LUNCH || said == StopType.DINNER) return said;
        boolean lunch = view.stops().stream().anyMatch(s -> s.type() == StopType.LUNCH);
        return lunch ? StopType.DINNER : StopType.LUNCH;
    }

    /** 링크 장소 넣기·바꾸기 적용 (공통 넣기·바꾸기 서비스, 구글 장소는 링크 확인 결과에 있는 것만 받는다) */
    private Outcome applyLink(Long userId, Long tripId, Snapshot snapshot, PendingEdit pending) {
        if (pending.version() != snapshot.version()) {
            return Outcome.reply("그 사이에 일정이 바뀌어서 이 변경은 적용하지 않았어요. 다시 말씀해 주세요.");
        }
        PendingEdit.Item item = pending.items().get(0);
        boolean google = item.key().startsWith("G:");
        String kind = item.stopType();   // ATTRACTION · RESTAURANT · CAFE (넣을 때는 역할 이름이 들어 있다)
        StopType type = slotOf(pending.stopType());
        String placeKind = type == StopType.CAFE ? "CAFE" : type == StopType.ATTRACTION ? "ATTRACTION" : "RESTAURANT";
        if (PendingEdit.REPLACE_LINK.equals(pending.kind())) {
            placeKind = kind;
        }
        var request = new com.example.japantravelplanner.itinerary.dto.PlaceStopRequestDto(google ? "GOOGLE" : "OUR_DATA",
                placeKind, google ? null : item.optionId(), google ? item.key().substring(2) : null,
                "RESTAURANT".equals(placeKind) && type != StopType.ATTRACTION ? type.name() : "CAFE".equals(placeKind) ? "CAFE" : null,
                pending.position(), null, pending.version());
        try {
            ItineraryResponseDto result = PendingEdit.REPLACE_LINK.equals(pending.kind())
                    ? stopEditService.replacePlace(userId, tripId, pending.stopId(), request)
                    : stopEditService.addPlace(userId, tripId, pending.day(), request);
            ItineraryResponseDto named = koreanNames.fill(result);
            String name = nameOnly(item.label().split("\n")[0]);
            String done = PendingEdit.REPLACE_LINK.equals(pending.kind())
                    ? "DAY" + pending.day() + " 항목을 바꿨어요: " + pending.before() + " → " + name + ". 시간도 다시 계산했어요."
                    : "DAY" + pending.day() + "에 " + name + " 항목을 넣었어요. 시간도 다시 계산했어요.";
            return Outcome.applied(done, named, snapshot.version());
        } catch (IllegalArgumentException | ConflictException | NotFoundException e) {
            return Outcome.reply("넣지 못했어요. " + e.getMessage());
        }
    }

    // ===================== 그날 다시 짜기 (12-05) =====================

    /** 비행기 시각·숙소 바꾸기·당일치기 도시 바꾸기는 여행 조건에서 (12-05 채점: PLAN 으로 읽고 장소를 지어냄) */
    private static final Pattern TRIP_CONDITION_TALK = Pattern.compile(
            "(비행기|항공편|귀국편|출국편).{0,12}(당겨|늦춰|미뤄|바뀌|바꿔|변경|앞당)|(에서|에)\\s*(잘래|잘게|자고|잘\\s*거|묵을|묵고|숙박)|숙소\\s*(바꿔|옮겨|변경)|당일치기\\s*(로|를)?\\s*(바꿔|변경|해\\s*줘)");
    static final String TRIP_CONDITION_GUIDE = "비행기 시각·숙소·당일치기 도시는 채팅으로 바꾸지 않아요. 플래너의 [여행 조건]에서 바꾸면 "
            + "일정이 그에 맞춰 다시 계산돼요.";
    /** 출발 시각만 말한 말 ("2일차랑 3일차 둘 다 10시 반에 출발할래") */
    private static final Pattern START_TALK = Pattern.compile("(출발|나갈|나가|나설|시작)");
    /** 출발 시각 말고 다른 계획이 있는 말 (이런 말은 AI 가 그날 다시 짜기로 다 읽게) */
    private static final Pattern PLAN_EXTRA = Pattern.compile("근처|짐|점심|저녁|쇼핑|카페|가서|가고|보고|놀|먹|만\\s|까지|도착|예약|비행기|공항");
    private static final Pattern DAY_ALL = Pattern.compile("([1-9])\\s*(일\\s*차|일째|번째\\s*날)|(첫|둘|셋|넷|다섯)\\s*(째)?\\s*날");

    /**
     * AI 의 그날 다시 짜기 명령을 말과 맞춰 본다 (12-05 채점):
     * - 여행 조건(비행기·숙소·당일치기 도시) 이야기면 안내만
     * - 장소·동네·짐·끼니 장소는 사용자가 말한 것만 남긴다 (일정에 있는 이름을 지어 넣지 않게)
     * - 출발 시각을 말했는데 AI 가 못 한다고 답하면 서버가 출발 시각 명령을 만든다
     */
    static EditCommand planGuard(Snapshot snapshot, EditCommand command, String content) {
        if (command == null || content == null) return command;
        String intent = String.valueOf(command.intent());
        boolean asks = notBlank(command.clarifyQuestion());
        if (TRIP_CONDITION_TALK.matcher(content).find() && !asks && !List.of("CONFIRM", "CANCEL", "CHOOSE", "UNDO").contains(intent)) {
            return new EditCommand("OTHER", null, null, null, null, null, null, TRIP_CONDITION_GUIDE);
        }
        if ("OTHER".equals(intent) && !asks) {
            EditCommand start = startOnly(snapshot, content);
            return start != null ? start : command;
        }
        if (!"PLAN".equals(intent) || command.plan() == null) return command;
        String said = squeeze(content);
        boolean timeSaid = TIME.matcher(content).find();
        List<EditCommand.DayPlan> kept = new ArrayList<>();
        for (EditCommand.DayPlan pl : command.plan()) {
            if (pl == null) continue;
            // 말하지 않았는데 지금 일정에 있는 이름이면 AI 가 일정을 보고 옮겨 적은 것 → 뺀다 ("USJ" → "유니버설 스튜디오 재팬"처럼
            // 말을 풀어 쓴 새 장소는 둔다)
            List<String> places = pl.places() == null ? List.of() : pl.places().stream()
                    .filter(x -> mentioned(said, x) || snapshot.refs().values().stream().noneMatch(r -> sameName(x, r.name())))
                    .toList();
            EditCommand.DayPlan fixed = new EditCommand.DayPlan(pl.day(), places, pl.only(),
                    mentioned(said, pl.area()) ? pl.area() : null, timeSaid ? pl.start() : null,
                    // 끼니를 말하지 않았으면 그대로 (12-05: "야사카 신사·기요미즈데라·후시미 이나리 가고 싶다"에 "점심은 빼요"만 나왔다.
                    // 하루짜리 파크 날의 점심 빼기는 서버가 따로 한다)
                    LUNCH_TALK.matcher(content).find() ? pl.lunch() : "KEEP",
                    mentioned(said, pl.lunchPlace()) || isHotel(pl.lunchPlace()) ? pl.lunchPlace() : null, pl.lunchFood(),
                    DINNER_TALK.matcher(content).find() ? pl.dinner() : "KEEP",
                    mentioned(said, pl.dinnerPlace()) || isHotel(pl.dinnerPlace()) ? pl.dinnerPlace() : null, pl.dinnerFood(),
                    pl.wants(), mentioned(said, pl.luggage()) ? pl.luggage() : null, pl.note());
            boolean empty = fixed.places().isEmpty() && fixed.area() == null && fixed.start() == null && fixed.luggage() == null
                    && "KEEP".equals(mode(fixed.lunch())) && "KEEP".equals(mode(fixed.dinner()))
                    && (fixed.wants() == null || fixed.wants().isEmpty()) && !notBlank(fixed.note());
            if (!empty) kept.add(fixed);
        }
        if (kept.isEmpty()) {
            return clarify("어떻게 바꿀지 정확히 모르겠어요. 예: \"3일차는 지브리 파크에서 놀고 저녁은 나고야역 근처\", "
                    + "\"2일차는 11시에 출발\"처럼 날과 하고 싶은 것을 같이 말씀해 주세요.");
        }
        return new EditCommand("PLAN", null, null, null, null, null, null, null, "", null, kept);
    }

    /** 사용자가 이 이름을 말했는지 (띄어쓰기 무시, 끝의 "역·근처·신사" 같은 말은 떼고 2자 이상) */
    static boolean mentioned(String saidSqueezed, String name) {
        if (name == null || name.isBlank()) return false;
        String n = squeeze(name);
        if (saidSqueezed.contains(n)) return true;
        String core = PLACE_SUFFIX.matcher(n.replaceAll("(역|근처|주변|쪽)$", "")).replaceFirst("");
        return core.length() >= 2 && saidSqueezed.contains(core);
    }

    private static boolean isHotel(String place) {
        return place != null && HOTEL_WORDS.matcher(place).find();
    }

    /** "2일차랑 3일차 둘 다 10시 반에 출발할래" → 날마다 출발 시각만 바꾸는 PLAN (날·시각·출발 말이 다 있을 때만) */
    static EditCommand startOnly(Snapshot snapshot, String content) {
        if (!START_TALK.matcher(content).find()) return null;
        Matcher tm = TIME.matcher(content);
        if (!tm.find()) return null;
        String time = tm.group();
        List<Integer> days = new ArrayList<>();
        Matcher dm = DAY_ALL.matcher(content);
        List<String> korean = List.of("첫", "둘", "셋", "넷", "다섯");
        while (dm.find()) {
            int d = dm.group(1) != null ? Integer.parseInt(dm.group(1)) : korean.indexOf(dm.group(3)) + 1;
            if (snapshot.day(d) != null && !days.contains(d)) days.add(d);
        }
        if (days.isEmpty() || minutesOf(time) == null) return null;
        String start = (content.contains("오후") ? "오후 " : "") + time;
        List<EditCommand.DayPlan> plans = days.stream().map(d -> new EditCommand.DayPlan(d, List.of(), null, null, start,
                "KEEP", null, null, "KEEP", null, null, List.of(), null, null)).toList();
        return new EditCommand("PLAN", null, null, null, null, null, null, null, "", null, plans);
    }

    static final String PLAN_START = "PLAN_START";
    /** 끝 시각을 넘기면 뒤쪽 관광지부터 빼기 (afterKey 칸에 남길 관광지 id 들, 쉼표) */
    static final String PLAN_TRIM = "PLAN_TRIM";
    /** 짐 맡길 곳 (afterKey 칸에 장소 이름, 적용할 때 좌표를 찾는다) */
    static final String PLAN_LUGGAGE = "PLAN_LUGGAGE";
    /** 그날 안내 한 줄 (afterKey 칸에 안내 글) */
    static final String PLAN_NOTE = "PLAN_NOTE";
    /** 끼니를 고른 식당으로 바꾸기 (key = 지금 끼니, optionId = 식당) */
    static final String PLAN_MEAL = "PLAN_MEAL";
    static final int MAX_PLAN_DAYS = 7;
    static final int MAX_PLAN_ITEMS = 30;
    /** "○○ 근처에서 놀기"로 넣을 관광지 수 (꼭 갈 곳 포함) */
    static final int AREA_PLACES = 3;
    /** "○○ 근처"의 반경 */
    static final double AREA_METERS = 1500;
    /** 같은 이름 역을 찾을 때 그날 출발 지점에서 이 안의 것만 */
    static final double STATION_MAX_METERS = 60_000;
    private static final Pattern TIME = Pattern.compile("(\\d{1,2})\\s*[:시]\\s*(\\d{1,2})?\\s*(분|반)?");
    private static final Pattern LUNCH_TALK = Pattern.compile("점심|런치|아점|브런치|끼니|밥|식사|먹");
    private static final Pattern DINNER_TALK = Pattern.compile("저녁|디너|끼니|밥|식사|먹");
    private static final Pattern KEEP_WORDS = Pattern.compile("(꼭|반드시)\\s*(남겨|둬|두고|놔)");
    private static final Pattern HOTEL_WORDS = Pattern.compile("숙소|호텔|료칸|게스트하우스");
    private static final Pattern SHOPPING_WORDS = Pattern.compile("쇼핑|아울렛|기념품|백화점|쇼핑몰");
    private static final Pattern CAFE_WORDS = Pattern.compile("카페|디저트|커피");

    /** 날마다 조건을 일정 변경 목록으로 바꿔서 한 번에 확인받는다 (적용은 여러 변경과 같은 방식) */
    private Outcome proposePlan(Long userId, Long tripId, Snapshot snapshot, EditCommand command) {
        List<EditCommand.DayPlan> plans = command.plan() == null ? List.of()
                : command.plan().stream().filter(java.util.Objects::nonNull).filter(pl -> pl.day() != null)
                .limit(MAX_PLAN_DAYS).toList();
        if (plans.isEmpty()) {
            return Outcome.reply("몇 일차를 어떻게 바꿀지 알려주세요. 예: \"3일차는 지브리 파크에서 놀고 저녁은 나고야역 근처에서\"");
        }
        List<PendingEdit.Item> items = new ArrayList<>();
        StringBuilder sb = new StringBuilder(plans.size() > 1 ? "이렇게 바꿀까요?\n" : "");
        List<String> problems = new ArrayList<>();
        for (EditCommand.DayPlan plan : plans) {
            DayView view = snapshot.day(plan.day());
            if (view == null) {
                problems.add("DAY" + plan.day() + "는 일정에 없어요.");
                continue;
            }
            DayPlanResult r = planDay(userId, tripId, snapshot, view, plan);
            problems.addAll(r.problems());
            if (r.items().isEmpty()) continue;
            items.addAll(r.items());
            sb.append(plans.size() > 1 ? "[DAY" + view.day() + "]\n" : "DAY" + view.day() + "를 이렇게 바꿀까요?\n");
            r.lines().forEach(l -> sb.append("- ").append(l).append('\n'));
        }
        if (items.isEmpty()) {
            // 말한 곳이 이미 그날에 다 있으면 그렇다고 (12-05)
            List<String> already = new ArrayList<>();
            for (EditCommand.DayPlan plan : plans) {
                if (plan.places() == null) continue;
                for (String place : plan.places()) {
                    snapshot.refs().values().stream()
                            .filter(r -> r.day() == plan.day() && r.type() == StopType.ATTRACTION
                                    && (sameName(place, r.name()) || namesPlace(place, r.name(), r.name(), null)))
                            .findFirst().ifPresent(r -> already.add("'" + r.name() + "'"));
                }
            }
            if (!already.isEmpty() && problems.isEmpty()) {
                return Outcome.reply(String.join(", ", already) + "은(는) 이미 DAY" + plans.get(0).day()
                        + " 일정에 있어요. 다른 곳을 빼거나 순서를 바꾸려면 \"○○ 빼줘\", \"○○ 맨 앞으로\"처럼 말씀해 주세요.");
            }
            String why = problems.isEmpty() ? "바꿀 내용을 찾지 못했어요." : String.join(" ", problems);
            return Outcome.reply(why + " 예: \"3일차는 지브리 파크에서 놀고 저녁은 나고야역 근처에서\"");
        }
        if (items.size() > MAX_PLAN_ITEMS) {
            return Outcome.reply("한 번에 바꾸기엔 내용이 너무 많아요. 하루씩 나눠서 말씀해 주세요.");
        }
        if (!problems.isEmpty()) sb.append("못 하는 것: ").append(String.join(" ", problems)).append('\n');
        sb.append("\"네\"라고 하시면 바꾸고 시간도 다시 계산할게요.");
        PendingEdit pending = new PendingEdit(PendingEdit.BATCH, snapshot.version(), null, null, null, null, List.of(),
                null, null, null, null, items);
        log.info("[ChatEdit] 그날 다시 짜기 제안 tripId={} 날 {}개 변경 {}건", tripId, plans.size(), items.size());
        return Outcome.reply(sb.toString().strip(), pending);
    }

    record DayPlanResult(List<PendingEdit.Item> items, List<String> lines, List<String> problems) {
    }

    /** 이름으로 찾은 관광지 (이미 그날에 있으면 ref, 다른 날에 있으면 ref + 다른 날, 새로 넣을 곳이면 id) */
    private record PlannedPlace(String said, StopRef ref, Long id, String name, String category, PendingEdit.Item link) {
        String display() {
            return ref != null ? ref.name() : name;
        }
    }

    /** 하루 조건 → 변경 목록. 순서: 출발 시각 → 빼기 → 넣기·옮기기 → 머무는 시간 → 끼니 → 동선 정리 → 안내 */
    DayPlanResult planDay(Long userId, Long tripId, Snapshot snapshot, DayView view, EditCommand.DayPlan plan) {
        int d = view.day();
        List<PendingEdit.Item> start = new ArrayList<>(), removes = new ArrayList<>(), adds = new ArrayList<>(),
                stays = new ArrayList<>(), meals = new ArrayList<>(), tail = new ArrayList<>();
        List<String> lines = new ArrayList<>(), problems = new ArrayList<>();

        // 출발 시각
        Integer startMinutes = minutesOf(plan.start());
        if (startMinutes != null) {
            start.add(new PendingEdit.Item(PLAN_START, d, null, null, null, (long) startMinutes, null,
                    "DAY" + d + " 출발 " + hhmm(startMinutes)));
            lines.add(hhmm(startMinutes) + "에 출발해요.");
        } else if (notBlank(plan.start())) {
            problems.add("출발 시각 '" + plan.start() + "'을(를) 알아듣지 못했어요.");
        }

        // 짐 맡길 곳 (마지막 날이면 거기서 공항으로)
        String luggage = blankToNull(plan.luggage());
        if (luggage != null) {
            TravelPoint at = areaPoint(userId, tripId, d, luggage);
            if (at == null) {
                problems.add("짐 맡길 '" + luggage + "'이(가) 어디인지 찾지 못했어요.");
            } else {
                boolean last = snapshot.days().stream().mapToInt(DayView::day).max().orElse(d) == d;
                start.add(new PendingEdit.Item(PLAN_LUGGAGE, d, null, null, luggage, null, null, "DAY" + d + " 짐: " + luggage));
                lines.add(last ? "짐은 " + luggage + "에 맡기고, 공항은 거기서 바로 가요."
                        : "짐은 " + luggage + "에 맡겨요 (안내에 남겨요).");
            }
        }

        // 꼭 갈 곳
        List<PlannedPlace> places = new ArrayList<>();
        for (String name : plan.places() == null ? List.<String>of() : plan.places()) {
            if (!notBlank(name)) continue;
            PlannedPlace found = findPlace(userId, tripId, snapshot, d, name.strip());
            if (found == null) problems.add("'" + name.strip() + "'은(는) 우리 장소 목록에 없어요. 구글 지도 링크를 보내 주시면 넣을게요.");
            else places.add(found);
        }
        boolean fullDay = places.stream().anyMatch(pl -> FULL_DAY.matcher(pl.display() + " " + nullToEmpty(pl.category())).find());
        String area = blankToNull(plan.area());
        boolean shopping = plan.wants() != null && plan.wants().stream().anyMatch(w -> w != null && SHOPPING_WORDS.matcher(w).find());
        boolean only = Boolean.TRUE.equals(plan.only()) || fullDay;
        boolean clearDay = only || area != null;   // 그날 관광지를 다시 고른다
        Set<String> keepKeys = new java.util.HashSet<>();
        places.forEach(pl -> keepKeys.add(pl.ref() != null ? pl.ref().key() : pl.link() != null ? pl.link().key() : "A:" + pl.id()));
        String lunchMode = mode(plan.lunch());
        boolean autoSkipLunch = fullDay && "KEEP".equals(lunchMode);

        List<String> removed = new ArrayList<>();
        if (clearDay) {
            for (StopRef st : view.stops()) {
                if (keepKeys.contains(st.key())) continue;
                if (st.type() == StopType.ATTRACTION || (st.type() == StopType.CAFE && only)) {
                    removes.add(deleteItem(st));
                    removed.add(st.name());
                }
            }
        }
        // 넣기·옮기기
        for (PlannedPlace pl : places) {
            if (pl.ref() != null && pl.ref().day() == d) continue;
            if (pl.ref() != null) {
                adds.add(new PendingEdit.Item(PendingEdit.MOVE_DAY, pl.ref().day(), pl.ref().key(), d, null, null, null,
                        "'" + pl.ref().name() + "' DAY" + pl.ref().day() + " → DAY" + d));
                lines.add("'" + pl.ref().name() + "'을(를) DAY" + pl.ref().day() + "에서 옮겨 와요.");
            } else if (pl.link() != null) {
                adds.add(new PendingEdit.Item(ADD_PLACE, d, pl.link().key(), null, null, pl.link().optionId(), PlaceItem_ATTRACTION,
                        "DAY" + d + " '" + pl.name() + "' 넣기"));
                lines.add("'" + pl.name() + "'을(를) 넣어요.");
            } else {
                adds.add(new PendingEdit.Item(ADD_PLACE, d, "A:" + pl.id(), null, null, pl.id(), PlaceItem_ATTRACTION,
                        "DAY" + d + " '" + pl.name() + "' 넣기"));
                lines.add("'" + pl.name() + "'을(를) 넣어요.");
            }
        }
        if (!removed.isEmpty()) lines.add("빼는 곳: " + String.join(", ", removed));
        // 하루를 다 쓰는 곳·그곳만 가는 곳은 오래 머물기
        if (only && places.size() == 1) {
            PlannedPlace pl = places.get(0);
            String key = pl.ref() != null ? pl.ref().key() : pl.link() != null ? pl.link().key() : "A:" + pl.id();
            int stay = fullDay ? FULL_DAY_STAY : ONLY_STAY;
            stays.add(new PendingEdit.Item(STAY, d, key, null, null, (long) stay, null,
                    "'" + pl.display() + "' 머무는 시간 " + (stay / 60) + "시간"));
            lines.add("'" + pl.display() + "'에 " + (stay / 60) + "시간 머물러요.");
        }
        // 동네: 그 근처 관광지로 (쇼핑을 원하면 쇼핑 장소 먼저)
        if (area != null && !only) {
            TravelPoint point = areaPoint(userId, tripId, d, area);
            if (point == null) {
                problems.add("'" + area + "'이(가) 어디인지 찾지 못했어요.");
            } else {
                int want = AREA_PLACES - places.size();
                List<String> picked = new ArrayList<>();
                if (want > 0 && placeSearch != null) {
                    Set<String> used = snapshot.refs().values().stream().map(StopRef::key).collect(java.util.stream.Collectors.toSet());
                    List<com.example.japantravelplanner.place.PlaceItem> list = new ArrayList<>(
                            placeSearch.attractionsNear(point.lat(), point.lng(), AREA_METERS, 20).stream()
                                    .filter(x -> !used.contains("A:" + x.id()) && !keepKeys.contains("A:" + x.id()))
                                    .filter(x -> !FULL_DAY.matcher(x.name() + " " + nullToEmpty(x.nameKo())).find())
                                    .toList());
                    if (shopping) list.sort(Comparator.comparing(x -> !"SHOPPING".equals(x.category())));
                    for (var x : list) {
                        if (picked.size() >= want) break;
                        String name = display(x.nameKo(), x.name());
                        adds.add(new PendingEdit.Item(ADD_PLACE, d, "A:" + x.id(), null, null, x.id(), PlaceItem_ATTRACTION,
                                "DAY" + d + " '" + name + "' 넣기"));
                        picked.add(name);
                    }
                }
                lines.add("'" + area + "' 근처에서 다녀요" + (picked.isEmpty() ? "." : ": " + String.join(", ", picked)));
                if (want > 0 && picked.isEmpty()) problems.add("'" + area + "' 근처에 넣을 관광지를 찾지 못했어요.");
            }
        } else if (shopping) {
            problems.add("쇼핑할 곳은 머물 동네와 같이 말씀해 주시면 그 근처에서 찾을게요.");
        }

        // 끼니
        // 테마파크 날을 다른 계획으로 바꾸면 점심이 없다 → 점심도 넣는다 (머물 동네가 있으면 그 근처)
        boolean noLunch = view.stops().stream().noneMatch(st -> st.type() == StopType.LUNCH);
        boolean needLunch = "KEEP".equals(lunchMode) && !fullDay && noLunch && clearDay && !adds.isEmpty();
        // 끼니 장소를 말하지 않았으면 그날 머물 동네 근처에서
        String lunchMode2 = autoSkipLunch ? "SKIP" : needLunch ? "CHANGE" : lunchMode;
        String lunchPlace = plan.lunchPlace() == null && area != null && !"KEEP".equals(lunchMode2) ? area : plan.lunchPlace();
        String lunchLine = mealPlan(userId, tripId, view, StopType.LUNCH, lunchMode2, lunchPlace, plan.lunchFood(), removes, meals, problems);
        if (autoSkipLunch && view.stops().stream().anyMatch(st -> st.type() == StopType.LUNCH)) {
            lines.add("점심은 안에서 드시는 걸로 보고 뺐어요.");
        } else if (lunchLine != null) {
            lines.add(lunchLine);
        }
        String dinnerMode = mode(plan.dinner());
        String dinnerPlace = plan.dinnerPlace() == null && area != null && !"KEEP".equals(dinnerMode) ? area : plan.dinnerPlace();
        String dinnerLine = mealPlan(userId, tripId, view, StopType.DINNER, dinnerMode, dinnerPlace, plan.dinnerFood(), removes, meals, problems);
        if (dinnerLine != null) lines.add(dinnerLine);
        boolean cafe = plan.wants() != null && plan.wants().stream().anyMatch(w -> w != null && CAFE_WORDS.matcher(w).find());
        if (cafe && view.stops().stream().noneMatch(st -> st.type() == StopType.CAFE)) {
            problems.add("카페는 바꾼 뒤 \"" + d + "일차 카페 넣어줘\"라고 말씀해 주세요.");
        }

        // 관광지를 바꿨으면 동선 정리 (식당·카페 자리는 그대로)
        if (!adds.isEmpty() && !fullDay) {
            tail.add(new PendingEdit.Item(OPTIMIZE, d, null, null, null, null, null, "DAY" + d + " 동선 정리"));
        }
        if (!adds.isEmpty() && !fullDay) {
            String keepIds = places.stream().map(pl -> pl.ref() != null ? pl.ref().key() : pl.link() != null ? pl.link().key() : "A:" + pl.id())
                    .filter(k -> k.startsWith("A:")).map(k -> k.substring(2)).collect(java.util.stream.Collectors.joining(","));
            tail.add(new PendingEdit.Item(PLAN_TRIM, d, null, null, keepIds, null, null, "DAY" + d + " 시간 맞추기"));
            lines.add("시간이 모자라면 뒤쪽 관광지부터 뺄게요.");
        }
        if (notBlank(plan.note())) {
            String note = plan.note().strip();
            tail.add(new PendingEdit.Item(PLAN_NOTE, d, null, null, note, null, null, "DAY" + d + " 안내: " + note));
            lines.add("안내에 남겨요: " + note);
        }
        List<PendingEdit.Item> items = new ArrayList<>();
        items.addAll(start);
        items.addAll(removes);
        items.addAll(adds);
        items.addAll(stays);
        items.addAll(meals);
        items.addAll(tail);
        return new DayPlanResult(items, lines, problems);
    }

    private static PendingEdit.Item deleteItem(StopRef st) {
        return new PendingEdit.Item(PendingEdit.DELETE, st.day(), st.key(), null, null, null, null,
                "DAY" + st.day() + " '" + st.name() + "' 빼기");
    }

    private static String mode(String m) {
        String v = m == null ? "KEEP" : m.strip().toUpperCase(Locale.ROOT);
        return List.of("SKIP", "CHANGE").contains(v) ? v : "KEEP";
    }

    private static boolean isShopping(List<String> labels) {
        return labels != null && labels.stream().anyMatch(l -> l != null && SHOPPING_WORDS.matcher(l + "").find()
                || "쇼핑".equals(l) || "시장".equals(l));
    }

    /** 끼니 하나: SKIP = 빼기, CHANGE = (말한 곳 근처 · 말한 음식) 식당으로 바꾸거나 넣기. 안내 한 줄 (바꾸지 않으면 null) */
    private String mealPlan(Long userId, Long tripId, DayView view, StopType type, String mode, String place, String food,
                            List<PendingEdit.Item> removes, List<PendingEdit.Item> meals, List<String> problems) {
        String label = kindLabel(type);
        StopRef existing = view.stops().stream().filter(st -> st.type() == type).findFirst().orElse(null);
        if ("SKIP".equals(mode)) {
            if (existing == null) return null;
            removes.add(deleteItem(existing));
            return label + "은 빼요.";
        }
        if (!"CHANGE".equals(mode) && !notBlank(place) && !notBlank(food)) return null;
        String where = blankToNull(place);
        TravelPoint point = where == null ? null : areaPoint(userId, tripId, view.day(), where);
        if (where != null && point == null) {
            problems.add(label + "을 먹을 '" + where + "'이(가) 어디인지 찾지 못했어요.");
            return null;
        }
        Set<String> genres = notBlank(food) ? foodDictionary.findGenres(food, FoodPreferenceType.PREFER) : Set.of();
        StopCandidatesResponseDto found;
        if (point != null) {
            found = editService.suggestionsNear(userId, tripId, view.day(), type, point.lat(), point.lng(), genres);
        } else if (existing != null) {
            found = editService.candidates(userId, tripId, existing.stopId(), genres);
        } else {
            found = editService.suggestions(userId, tripId, view.day(), type, view.defaultPosition(type));
        }
        var best = found == null ? null : found.candidates().stream()
                .filter(c -> !c.closedOnVisitDay())
                .filter(c -> existing == null || !existing.key().equals("R:" + c.id()))
                .filter(c -> genres.isEmpty() || !Collections.disjoint(genresOf(c.genre()), genres)
                        || matchesPlace(food, c.name(), c.nameKo(), c.genreLabels(), false))
                .findFirst().orElse(null);
        if (best == null) {
            problems.add(label + " 식당을 " + (where != null ? "'" + where + "' 근처에서 " : "") + "찾지 못했어요.");
            return null;
        }
        String name = display(best.nameKo(), best.name());
        String why = (where != null ? "'" + where + "' 근처 " : "") + (notBlank(food) ? food.strip() + " " : "");
        if (existing != null) {
            meals.add(new PendingEdit.Item(PLAN_MEAL, view.day(), existing.key(), null, null, best.id(), type.name(),
                    "DAY" + view.day() + " " + label + " " + existing.name() + " → " + name));
            return label + ": " + existing.name() + " → " + name + (why.isBlank() ? "" : " (" + why.strip() + ")");
        }
        meals.add(new PendingEdit.Item(PendingEdit.ADD_MEAL, view.day(), null, null, null, best.id(), type.name(),
                "DAY" + view.day() + " " + label + " " + name + " 넣기"));
        return label + ": " + name + " 넣기" + (why.isBlank() ? "" : " (" + why.strip() + ")");
    }

    /** 장소 이름 → 그날 일정에 있는 곳 / 다른 날에 있는 곳 / 기다리는 링크 장소 / 우리 데이터의 관광지 (없으면 null) */
    private PlannedPlace findPlace(Long userId, Long tripId, Snapshot snapshot, int day, String name) {
        PendingEdit pending = snapshot.pending();
        if (isLinkPending(pending) && sameName(name, linkName(pending))) {
            PendingEdit.Item link = pending.items().get(0);
            StopRef in = snapshot.refs().values().stream().filter(st -> st.key().equals(link.key())).findFirst().orElse(null);
            return new PlannedPlace(name, in, null, linkName(pending), null, in == null ? link : null);
        }
        StopRef same = snapshot.refs().values().stream()
                .filter(st -> st.type() == StopType.ATTRACTION && (sameName(name, st.name()) || namesPlace(name, st.name(), st.name(), null)))
                .min(Comparator.comparingInt(st -> Math.abs(st.day() - day))).orElse(null);
        if (same != null) return new PlannedPlace(name, same, null, same.name(), same.detail(), null);
        if (placeSearch == null) return null;
        String core = PLACE_SUFFIX.matcher(squeeze(name)).replaceFirst("");
        List<com.example.japantravelplanner.place.PlaceItem> found = readTransaction.execute(st -> {
            Trip trip = tripRepository.findById(tripId).orElse(null);
            if (trip == null) return List.<com.example.japantravelplanner.place.PlaceItem>of();
            List<com.example.japantravelplanner.place.PlaceItem> r = placeSearch.search(trip, name, PlaceItem_ATTRACTION, 3);
            if (r.isEmpty() && core.length() >= 2 && !core.equals(squeeze(name))) r = placeSearch.search(trip, core, PlaceItem_ATTRACTION, 3);
            return r;
        });
        if (found == null || found.isEmpty()) return null;
        var p = found.get(0);
        return new PlannedPlace(name, null, p.id(), display(p.nameKo(), p.name()), p.category(), null);
    }

    /**
     * "산노미야", "나고야역", "숙소", "오사카성" → 좌표. 숙소 → 그날 출발 지점, 역 이름 → 역, 그다음 우리 관광지 이름.
     * 같은 이름이 여러 도시에 있으면 그날 출발 지점에서 가까운 것
     */
    private TravelPoint areaPoint(Long userId, Long tripId, int day, String name) {
        TravelPoint base = stopEditService.dayStartPoint(userId, tripId, day);
        if (HOTEL_WORDS.matcher(name).find()) return base;
        String text = name.replaceAll("\\s*(근처|주변|쪽|부근|일대|에서|앞)\\s*$", "").strip();
        if (transitGuide != null && base != null) {
            var st = transitGuide.station(text, base.lat(), base.lng(), STATION_MAX_METERS);
            if (st.isPresent()) return st.get();
        }
        if (placeSearch != null) {
            List<com.example.japantravelplanner.place.PlaceItem> found = readTransaction.execute(stx -> {
                Trip trip = tripRepository.findById(tripId).orElse(null);
                return trip == null ? List.<com.example.japantravelplanner.place.PlaceItem>of()
                        : placeSearch.search(trip, text, PlaceItem_ATTRACTION, 5);
            });
            if (found != null && !found.isEmpty()) {
                var p = base == null ? found.get(0) : found.stream().min(Comparator.comparingDouble(
                        (com.example.japantravelplanner.place.PlaceItem x) -> GeoUtils.distanceMeters(base.lat(), base.lng(), x.lat(), x.lng()))).get();
                return new TravelPoint(p.name(), p.lat(), p.lng());
            }
        }
        return null;
    }

    /**
     * 끼니를 먹을 곳 → 좌표. "기요미즈데라 가는 길에" · "니넨자카 산넨자카 쪽에서" 처럼 꾸미는 말을 떼고,
     * 통째로 못 찾으면 낱말마다 (뒤에서부터) 찾는다
     */
    private TravelPoint mealArea(Long userId, Long tripId, int day, String target) {
        String text = target.replaceAll("(가는\\s*길에?|가는\\s*길|근처|주변|부근|쪽|일대|에서|앞)", " ").replaceAll("\\s+", " ").strip();
        if (text.length() < 2) return null;
        TravelPoint point = areaPoint(userId, tripId, day, text);
        if (point != null) return point;
        List<String> words = new ArrayList<>(List.of(text.split(" ")));
        Collections.reverse(words);
        for (String w : words) {
            if (w.length() < 2 || w.equals(text)) continue;
            point = areaPoint(userId, tripId, day, w);
            if (point != null) return point;
        }
        return null;
    }

    /** "10:00", "10시", "10시 반", "9시30분" → 분 (0~1439, 못 읽으면 null) */
    static Integer minutesOf(String text) {
        if (text == null || text.isBlank()) return null;
        var m = TIME.matcher(text.strip());
        if (!m.find()) return null;
        int h = Integer.parseInt(m.group(1));
        int min = m.group(2) != null ? Integer.parseInt(m.group(2)) : "반".equals(m.group(3)) ? 30 : 0;
        if (text.contains("오후") && h < 12) h += 12;
        if (h > 23 || min > 59) return null;
        return h * 60 + min;
    }

    private static String hhmm(int minutes) {
        return String.format("%d:%02d", minutes / 60, minutes % 60);
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    // ===================== 여러 변경 한 번에 (11-29) =====================

    /** 여러 변경을 하나씩 정해서(바꾸기·넣기는 가장 맞는 곳 하나) 목록으로 보여 주고 한 번에 확인받는다 */
    private Outcome proposeBatch(Long userId, Long tripId, Snapshot snapshot, EditCommand command) {
        List<PendingEdit.Item> items = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        int n = 0;
        java.util.Set<String> deleted = new java.util.HashSet<>();
        for (EditCommand.Step step : command.steps()) {
            if (++n > MAX_STEPS) break;
            try {
                EditCommand c = afterDeleted(snapshot, EditCommand.of(step), deleted);
                PendingEdit.Item item = batchItem(userId, tripId, snapshot, c);
                if (item != null && PendingEdit.DELETE.equals(item.kind())) deleted.add(normalizeRef(c.stopRef()));
                if (item == null) skipped.add(stepLabel(step));
                else items.add(item);
            } catch (BadRequestException | NotFoundException | ConflictException e) {
                skipped.add(stepLabel(step) + " (" + e.getMessage() + ")");
            }
        }
        if (items.isEmpty()) {
            return Outcome.reply("말씀하신 변경을 찾지 못했어요. 하나씩 말씀해 주세요. " + HELP);
        }
        StringBuilder sb = new StringBuilder("이렇게 한 번에 바꿀까요?\n");
        for (int i = 0; i < items.size(); i++) sb.append(i + 1).append(". ").append(items.get(i).label()).append('\n');
        if (!skipped.isEmpty()) sb.append("이건 찾지 못해 뺐어요: ").append(String.join(", ", skipped)).append('\n');
        sb.append("'네'라고 하면 순서대로 바꾸고, 하나씩 고르고 싶으면 따로 말씀해 주세요.");
        PendingEdit pending = new PendingEdit(PendingEdit.BATCH, snapshot.version(), null, null, null, null, List.of(),
                null, null, null, null, items);
        return Outcome.reply(sb.toString(), pending);
    }

    /**
     * 같은 묶음에서 앞서 빼는 곳 "뒤로" 옮기라는 단계는 그 곳의 앞 항목 뒤로 (12-05: "니조성 빼고 아사카 신사를 그 자리로" →
     * "니조성 뒤로"가 니조성이 빠진 뒤라 실패했다). 빼는 곳이 그날 맨 앞이면 맨 앞으로
     */
    static EditCommand afterDeleted(Snapshot snapshot, EditCommand c, java.util.Set<String> deleted) {
        if (!"MOVE".equals(c.intent()) || c.afterRef() == null) return c;
        String after = normalizeRef(c.afterRef());
        while (after != null && deleted.contains(after)) {
            StopRef gone = snapshot.refs().get(after);
            if (gone == null) return c;
            after = gone.index() == 0 ? "START" : "D" + gone.day() + "-" + gone.index();
        }
        return after == null || after.equals(normalizeRef(c.afterRef())) ? c
                : new EditCommand(c.intent(), c.stopRef(), after, c.day(), c.target(), c.slot(), c.choiceIndex(),
                c.clarifyQuestion(), c.reply(), null);
    }

    private static String stepLabel(EditCommand.Step step) {
        return (step.stopRef() != null ? step.stopRef() + " " : step.day() != null ? "DAY" + step.day() + " " : "")
                + switch (String.valueOf(step.intent())) {
                    case "REPLACE" -> "바꾸기";
                    case "DELETE" -> "빼기";
                    case "MOVE" -> "옮기기";
                    case "ADD" -> "넣기";
                    default -> "요청";
                };
    }

    /** 한 단계 → 적용할 변경 (항목은 "종류:id" 로 가리킨다). 못 정하면 null */
    private PendingEdit.Item batchItem(Long userId, Long tripId, Snapshot snapshot, EditCommand c) {
        String intent = String.valueOf(c.intent());
        StopRef stop = snapshot.refs().get(normalizeRef(c.stopRef()));
        String target = blankToNull(c.target());
        switch (intent) {
            case "DELETE" -> {
                if (stop == null) return null;
                return new PendingEdit.Item(PendingEdit.DELETE, stop.day(), stop.key(), null, null, null, null,
                        "DAY" + stop.day() + " '" + stop.name() + "' 빼기");
            }
            case "MOVE" -> {
                if (stop == null) return null;
                boolean toStart = "START".equalsIgnoreCase(String.valueOf(c.afterRef()));
                StopRef after = toStart ? null : snapshot.refs().get(normalizeRef(c.afterRef()));
                Integer toDay = c.day() != null && c.day() != stop.day() ? c.day()
                        : after != null && after.day() != stop.day() ? Integer.valueOf(after.day()) : null;
                String afterKey = toStart ? "START" : after == null ? null : after.key();
                if (toDay != null) {
                    if (snapshot.day(toDay) == null) return null;
                    return new PendingEdit.Item(PendingEdit.MOVE_DAY, stop.day(), stop.key(), toDay, afterKey, null, null,
                            "'" + stop.name() + "' DAY" + stop.day() + " → DAY" + toDay);
                }
                if (afterKey == null) return null;
                return new PendingEdit.Item(PendingEdit.MOVE, stop.day(), stop.key(), null, afterKey, null, null,
                        "DAY" + stop.day() + " '" + stop.name() + "' " + (toStart ? "맨 앞으로" : "'" + after.name() + "' 뒤로"));
            }
            case "REPLACE" -> {
                if (stop == null) return null;
                List<Scored> options = stop.type() == StopType.ATTRACTION
                        ? attractionOptions(userId, tripId, stop, target) : mealReplaceOptions(userId, tripId, stop, target);
                Scored best = best(options, target);
                if (best == null) return null;
                String label = withKoreanNames(List.of(best)).get(0).label();
                return new PendingEdit.Item(stop.type() == StopType.ATTRACTION ? PendingEdit.REPLACE_ATTRACTION
                        : PendingEdit.REPLACE_MEAL, stop.day(), stop.key(), null, null, best.id(), null,
                        "DAY" + stop.day() + " " + stop.kindLabel() + ": " + stop.name() + " → " + label
                                + (target != null && !best.matches() ? " ('" + target + "'에 맞는 곳이 없어 대신)" : ""));
            }
            case "ADD" -> {
                StopRef after = "START".equalsIgnoreCase(String.valueOf(c.afterRef())) ? null
                        : snapshot.refs().get(normalizeRef(c.afterRef()));
                Integer day = c.day() != null ? c.day() : after == null ? null : after.day();
                DayView view = day == null ? null : snapshot.day(day);
                if (view == null) return null;
                PendingEdit waiting = snapshot.pending();
                if (isLinkPending(waiting) && target != null && sameName(target, linkName(waiting))) {   // 기다리는 링크 장소
                    PendingEdit.Item link = waiting.items().get(0);
                    String afterKey = "START".equalsIgnoreCase(String.valueOf(c.afterRef())) ? "START"
                            : after != null && after.day() == day ? after.key() : null;
                    return new PendingEdit.Item(ADD_PLACE, day, link.key(), null, afterKey, link.optionId(), PlaceItem_ATTRACTION,
                            "DAY" + day + " '" + linkName(waiting) + "' 넣기");
                }
                StopType slot = slotOf(c.slot());
                String afterKey = "START".equalsIgnoreCase(String.valueOf(c.afterRef())) ? "START"
                        : after != null && after.day() == day ? after.key() : null;
                int position = "START".equals(afterKey) ? 0 : after != null && after.day() == day ? after.index() + 1
                        : slot == StopType.ATTRACTION ? view.defaultAddPosition() : view.defaultPosition(slot);
                List<Scored> options;
                if (slot == StopType.ATTRACTION) {
                    options = new ArrayList<>();
                    for (var a : stopEditService.addCandidates(userId, tripId, day, position).candidates()) {
                        options.add(new Scored(a.id(), false, a.name(), a.nameKo(),
                                attractionDetail(a.labels(), a.travel(), a.fitsInDay()),
                                matchesPlace(target, a.name(), a.nameKo(), a.labels(), true), false));
                    }
                } else {
                    options = mealOptions(userId, tripId, day, position, slot, target);
                }
                Scored best = best(options, target);
                // 12-04: "링크로 준 게 지브리 파크야" → 후보에 없는 이름이라 레고랜드를 '대신' 넣자고 했다.
                // 이름을 말했는데 맞는 곳이 없으면 넣지 않는다 (아래에서 링크를 달라고 안내)
                if (best == null || (target != null && !best.matches())) return null;
                String label = withKoreanNames(List.of(best)).get(0).label();
                return new PendingEdit.Item(slot == StopType.ATTRACTION ? PendingEdit.ADD : PendingEdit.ADD_MEAL, day, null,
                        null, afterKey, best.id(), slot == StopType.ATTRACTION ? null : slot.name(),
                        "DAY" + day + "에 " + kindLabel(slot) + " 넣기: " + label
                                + (target != null && !best.matches() ? " ('" + target + "'에 맞는 곳이 없어 대신)" : ""));
            }
            default -> {
                return null;
            }
        }
    }

    /** 원하는 것과 맞는 곳이 있으면 그 첫 번째, 없으면 첫 후보 */
    private static Scored best(List<Scored> options, String target) {
        if (options.isEmpty()) return null;
        if (target != null) {
            for (Scored s : options) if (s.matches()) return s;
        }
        return options.get(0);
    }

    private List<Scored> attractionOptions(Long userId, Long tripId, StopRef stop, String target) {
        List<Scored> options = new ArrayList<>();
        for (var c : attractionEditService.candidates(userId, tripId, stop.stopId()).candidates()) {
            options.add(new Scored(c.id(), false, c.name(), c.nameKo(), attractionDetail(c.labels(), c.travel(), c.fitsInDay()),
                    matchesPlace(target, c.name(), c.nameKo(), c.labels(), true), false));
        }
        return options;
    }

    private List<Scored> mealReplaceOptions(Long userId, Long tripId, StopRef stop, String target) {
        Set<String> genres = target == null || stop.type() == StopType.CAFE ? Set.of()
                : foodDictionary.findGenres(target, FoodPreferenceType.PREFER);
        StopCandidatesResponseDto found = genres.isEmpty() ? null : editService.candidates(userId, tripId, stop.stopId(), genres);
        if (found == null || found.candidates().isEmpty()) found = editService.candidates(userId, tripId, stop.stopId());
        List<Scored> options = new ArrayList<>();
        for (var c : found.candidates()) {
            boolean match = target != null && (!Collections.disjoint(genresOf(c.genre()), genres)
                    || matchesPlace(target, c.name(), c.nameKo(), c.genreLabels(), false));
            options.add(new Scored(c.id(), true, c.name(), c.nameKo(),
                    mealDetail(c.genre(), c.rating(), c.travel(), c.budgetRelaxed(), c.closedOnVisitDay()), match,
                    c.closedOnVisitDay()));
        }
        options.sort(Comparator.comparing(Scored::closed));
        return options;
    }

    /** 여러 변경 적용: 하나씩 지금 일정에서 항목을 다시 찾아 적용한다. 중간에 막히면 거기서 멈추고 알려 준다 */
    private Outcome applyBatch(Long userId, Long tripId, Snapshot snapshot, PendingEdit pending) {
        if (pending.version() != snapshot.version()) {
            return Outcome.reply("그 사이에 일정이 바뀌어서 이 변경은 적용하지 않았어요. 다시 말씀해 주세요.");
        }
        List<String> done = new ArrayList<>();
        ItineraryResponseDto last = null;
        String failed = null;
        for (PendingEdit.Item item : pending.items()) {
            Snapshot now = readTransaction.execute(st -> snapshot(tripId));
            try {
                last = applyItem(userId, tripId, now, item);
                done.add(item.label());
            } catch (IllegalArgumentException | ConflictException | NotFoundException e) {
                // 동선 정리는 이미 짧으면, 시간 맞추기는 이미 들어오면 거절된다 — 나머지는 계속 (12-05)
                if (OPTIMIZE.equals(item.kind()) || PLAN_TRIM.equals(item.kind())) continue;
                failed = item.label() + ": " + e.getMessage();
                break;
            }
        }
        if (last == null) return Outcome.reply("바꾸지 못했어요. " + failed);
        ItineraryResponseDto named = koreanNames.fill(last);
        StringBuilder sb = new StringBuilder("바꿨어요. 시간도 다시 계산했어요.\n");
        done.forEach(d -> sb.append("- ").append(d).append('\n'));
        if (failed != null) sb.append("이건 바꾸지 못했어요: ").append(failed).append('\n');
        sb.append("되돌리려면 \"방금 거 취소\"라고 말씀해 주세요.");
        log.info("[ChatEdit] 여러 변경 적용 tripId={} {}건 → 버전 {}", tripId, done.size(), named.version());
        return Outcome.applied(sb.toString().strip(), named, snapshot.version());
    }

    /** 변경 하나를 지금 일정에 적용 (항목을 종류:id 로 다시 찾는다) */
    private ItineraryResponseDto applyItem(Long userId, Long tripId, Snapshot now, PendingEdit.Item item) {
        if (ADD_PLACE.equals(item.kind())) {
            DayView view = now.day(item.day());
            if (view == null) throw new NotFoundException("그 날을 찾지 못했어요.");
            boolean google = item.key().startsWith("G:");
            return stopEditService.addPlace(userId, tripId, item.day(),
                    new com.example.japantravelplanner.itinerary.dto.PlaceStopRequestDto(google ? "GOOGLE" : "OUR_DATA",
                            "ATTRACTION", google ? null : item.optionId(), google ? item.key().substring(2) : null, null,
                            view.defaultAddPosition(), null, now.version()));
        }
        StopRef stop = item.key() == null ? null : now.find(item.day(), item.key());
        if (item.key() != null && stop == null) throw new NotFoundException("일정에서 그 항목을 찾지 못했어요.");
        return switch (item.kind()) {
            case PendingEdit.DELETE -> stopEditService.deleteStop(userId, tripId, stop.stopId());
            case STAY -> stopEditService.setStay(userId, tripId, stop.stopId(), item.optionId().intValue(), now.version());
            case PLAN_START -> stopEditService.setDayStart(userId, tripId, item.day(),
                    java.time.LocalTime.ofSecondOfDay(item.optionId() * 60), now.version());
            case PLAN_NOTE -> stopEditService.addNote(userId, tripId, item.day(), item.afterKey(), now.version());
            case PLAN_TRIM -> stopEditService.trimOverflow(userId, tripId, item.day(),
                    item.afterKey() == null || item.afterKey().isBlank() ? Set.of()
                            : java.util.Arrays.stream(item.afterKey().split(",")).map(Long::valueOf).collect(java.util.stream.Collectors.toSet()),
                    now.version());
            case PLAN_LUGGAGE -> {
                TravelPoint at = areaPoint(userId, tripId, item.day(), item.afterKey());
                if (at == null) throw new NotFoundException("짐 맡길 곳을 찾지 못했어요.");
                yield stopEditService.setLuggage(userId, tripId, item.day(), item.afterKey(), at.lat(), at.lng(), now.version());
            }
            case PLAN_MEAL -> stopEditService.replacePlace(userId, tripId, stop.stopId(),
                    placeRequest(item.optionId(), slotOf(item.stopType()), null, now.version()));
            case OPTIMIZE -> stopEditService.optimize(userId, tripId, item.day(), now.version());
            case PendingEdit.REPLACE_MEAL -> editService.replace(userId, tripId, stop.stopId(), item.optionId());
            case PendingEdit.REPLACE_ATTRACTION -> attractionEditService.replace(userId, tripId, stop.stopId(), item.optionId());
            case PendingEdit.MOVE -> {
                List<StopRef> order = new ArrayList<>(now.day(item.day()).stops());
                order.remove(stop);
                StopRef after = "START".equals(item.afterKey()) ? null : now.find(item.day(), item.afterKey());
                if (!"START".equals(item.afterKey()) && after == null) throw new NotFoundException("옮길 자리를 찾지 못했어요.");
                order.add(after == null ? 0 : order.indexOf(after) + 1, stop);
                yield stopEditService.reorder(userId, tripId, item.day(), order.stream().map(StopRef::stopId).toList(),
                        now.version());
            }
            case PendingEdit.MOVE_DAY -> {
                DayView target = now.day(item.toDay());
                int position = positionIn(now, target, item.toDay(), item.afterKey(), stop.type());
                yield stopEditService.moveStop(userId, tripId, stop.stopId(), item.toDay(), position, now.version());
            }
            case PendingEdit.ADD -> {
                DayView view = now.day(item.day());
                yield stopEditService.addAttraction(userId, tripId, item.day(), item.optionId(),
                        positionIn(now, view, item.day(), item.afterKey(), StopType.ATTRACTION), now.version());
            }
            case PendingEdit.ADD_MEAL -> {
                DayView view = now.day(item.day());
                StopType type = slotOf(item.stopType());
                yield stopEditService.addPlace(userId, tripId, item.day(), placeRequest(item.optionId(), type,
                        positionIn(now, view, item.day(), item.afterKey(), type), now.version()));
            }
            default -> throw new BadRequestException("알 수 없는 변경이에요.");
        };
    }

    private static int positionIn(Snapshot now, DayView view, int day, String afterKey, StopType type) {
        if (view == null) throw new NotFoundException("그 날을 찾지 못했어요.");
        if ("START".equals(afterKey)) return 0;
        StopRef after = afterKey == null ? null : now.find(day, afterKey);
        if (after != null) return after.index() + 1;
        return type == StopType.ATTRACTION ? view.defaultAddPosition() : view.defaultPosition(type);
    }

    private static com.example.japantravelplanner.itinerary.dto.PlaceStopRequestDto placeRequest(Long id, StopType type,
                                                                                                Integer position, int version) {
        return new com.example.japantravelplanner.itinerary.dto.PlaceStopRequestDto("OUR_DATA",
                type == StopType.CAFE ? "CAFE" : "RESTAURANT", id, null, type.name(), position, null, version);
    }

    /** 대기 중인 변경을 기존 수정 서비스로 적용한다. 서비스가 거절하면(400·404·409) 이유를 답으로 */
    private Outcome apply(Long userId, Long tripId, Snapshot snapshot, PendingEdit pending, PendingEdit.Option option) {
        if (pending.version() != snapshot.version()) {
            return Outcome.reply("그 사이에 일정이 바뀌어서 이 변경은 적용하지 않았어요. 다시 말씀해 주세요.");
        }
        try {
            ItineraryResponseDto result = switch (pending.kind()) {
                case PendingEdit.REPLACE_MEAL -> editService.replace(userId, tripId, pending.stopId(), option.id());
                case PendingEdit.REPLACE_ATTRACTION ->
                        attractionEditService.replace(userId, tripId, pending.stopId(), option.id());
                case PendingEdit.DELETE -> stopEditService.deleteStop(userId, tripId, pending.stopId());
                case PendingEdit.MOVE -> stopEditService.reorder(userId, tripId, pending.day(), pending.stopIds(),
                        pending.version());
                case PendingEdit.ADD -> stopEditService.addAttraction(userId, tripId, pending.day(), option.id(),
                        pending.position(), pending.version());
                case PendingEdit.ADD_MEAL -> stopEditService.addPlace(userId, tripId, pending.day(),
                        placeRequest(option.id(), slotOf(pending.stopType()), pending.position(), pending.version()));
                case PendingEdit.MOVE_DAY -> stopEditService.moveStop(userId, tripId, pending.stopId(), pending.day(),
                        pending.position(), pending.version());
                case PendingEdit.UNDO -> editService.restore(userId, tripId, pending.restoreTo());
                default -> throw new BadRequestException("알 수 없는 변경이에요.");
            };
            ItineraryResponseDto named = koreanNames.fill(result);
            log.info("[ChatEdit] 적용 tripId={} {} → 버전 {}", tripId, pending.kind(), named.version());
            return Outcome.applied(doneMessage(pending, option, named), named, snapshot.version());
        } catch (IllegalArgumentException | ConflictException | NotFoundException e) {
            log.info("[ChatEdit] 적용 거절 tripId={} {}: {}", tripId, pending.kind(), e.getMessage());
            return Outcome.reply("바꾸지 못했어요. " + e.getMessage());
        }
    }

    /** 적용한 뒤 사용자에게 보여 줄 한 줄 (무엇이 바뀌었는지 + 시간 안내) */
    static String doneMessage(PendingEdit pending, PendingEdit.Option option, ItineraryResponseDto result) {
        String what = switch (pending.kind()) {
            case PendingEdit.DELETE -> "DAY" + pending.day() + "에서 '" + pending.before() + "' 항목을 뺐어요.";
            case PendingEdit.MOVE -> "DAY" + pending.day() + " 순서를 바꿨어요.";
            case PendingEdit.ADD, PendingEdit.ADD_MEAL -> "DAY" + pending.day() + "에 " + nameOnly(option.label()) + " 항목을 넣었어요.";
            case PendingEdit.MOVE_DAY -> "'" + pending.before() + "'을(를) DAY" + pending.fromDay() + "에서 DAY"
                    + pending.day() + "로 옮겼어요.";
            case PendingEdit.UNDO -> "버전 " + pending.restoreTo() + " 일정으로 되돌렸어요.";
            default -> "DAY" + pending.day() + " 항목을 바꿨어요: "
                    + (pending.before() == null ? "" : pending.before() + " → ") + nameOnly(option.label()) + ".";
        };
        StringBuilder sb = new StringBuilder(what).append(PendingEdit.UNDO.equals(pending.kind()) ? "" : " 시간도 다시 계산했어요.");
        if (pending.day() == null) return sb.toString();
        result.days().stream().filter(d -> d.dayNumber() == pending.day()).findFirst()
                .filter(d -> !d.warnings().isEmpty())
                .ifPresent(d -> sb.append("\n참고: ").append(d.warnings().get(0)));
        return sb.toString();
    }

    // ===================== 저장 =====================

    /** 사용자 말과 답을 저장한다 (확인을 기다리는 변경이 있으면 답 메시지에 붙인다) */
    private ChatReplyResponseDto save(Long tripId, String content, Outcome outcome) {
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new NotFoundException("여행을 찾을 수 없습니다."));
        ChatMessage userMessage = chatMessageRepository.save(ChatMessage.builder()
                .trip(trip).role(ChatRole.USER).content(content).build());
        ChatMessage assistantMessage = chatMessageRepository.save(ChatMessage.builder()
                .trip(trip).role(ChatRole.ASSISTANT).content(outcome.reply())
                .pendingEdit(outcome.pending() != null ? jsonMapper.writeValueAsString(outcome.pending())
                        : outcome.marker() != null ? jsonMapper.writeValueAsString(outcome.marker()) : null)
                .build());
        return new ChatReplyResponseDto(ChatMessageResponseDto.from(userMessage),
                ChatMessageResponseDto.from(assistantMessage), false, false, trip.getStatus(),
                ChatReplyResponseDto.MODE_EDIT, outcome.pending() != null, outcome.itinerary(),
                outcome.pending() == null ? null : outcome.pending().needsChoice() ? ChatReplyResponseDto.CONFIRM_CHOOSE
                        : ChatReplyResponseDto.CONFIRM_YES_NO);
    }

    // ===================== 지금 일정 읽기 =====================

    /** AI에게 줄 지금 일정(항목마다 D2-3 같은 표시), 대기 중인 변경, 최근 대화. 트랜잭션 안에서 */
    private Snapshot snapshot(Long tripId) {
        Itinerary latest = itineraryRepository.findFirstByTripIdOrderByVersionNoDesc(tripId)
                .orElseThrow(() -> new NotFoundException("아직 만들어진 일정이 없습니다."));
        List<DayView> days = new ArrayList<>();
        Map<String, StopRef> refs = new LinkedHashMap<>();
        StringBuilder sb = new StringBuilder("[현재 일정] (버전 ").append(latest.getVersionNo()).append(")\n");
        for (ItineraryDay day : latest.getDays()) {
            sb.append("DAY ").append(day.getDayNumber()).append(" (").append(day.getDate().getMonthValue()).append('/')
                    .append(day.getDate().getDayOfMonth()).append(", ").append(day.getZone().getLabel()).append(")\n");
            List<StopRef> stops = new ArrayList<>();
            for (int i = 0; i < day.getStops().size(); i++) {
                ItineraryStop stop = day.getStops().get(i);
                StopRef ref = toRef(day.getDayNumber(), i, stop);
                stops.add(ref);
                refs.put(ref.ref(), ref);
                sb.append("- ").append(ref.ref()).append(' ').append(ref.kindLabel()).append(' ').append(ref.name())
                        .append(ref.detail().isEmpty() ? "" : " (" + ref.detail() + ")").append('\n');
            }
            if (stops.isEmpty()) sb.append("(일정 없음)\n");
            days.add(new DayView(day.getDayNumber(), stops));
        }

        List<ChatMessage> recent = new ArrayList<>(chatMessageRepository.findTop10ByTripIdOrderByIdDesc(tripId));
        PendingEdit pending = null;
        if (!recent.isEmpty() && recent.get(0).getRole() == ChatRole.ASSISTANT && recent.get(0).getPendingEdit() != null) {
            pending = readPending(recent.get(0).getPendingEdit());
            if (pending != null && !pending.awaiting()) pending = null;   // "방금 바꿈" 표시는 기다리는 변경이 아니다
        }
        // 되돌리기용: 최근 대화에서 마지막으로 채팅으로 바꾼 표시
        PendingEdit lastApplied = recent.stream().filter(m -> m.getRole() == ChatRole.ASSISTANT && m.getPendingEdit() != null)
                .map(m -> readPending(m.getPendingEdit())).filter(p -> p != null && !p.awaiting()).findFirst().orElse(null);
        if (pending != null) {
            sb.append("\n[대기 중인 변경]\n").append(recent.get(0).getContent()).append('\n');
        }
        List<ChatMessage> lastFew = new ArrayList<>(recent.subList(0, Math.min(RECENT_MESSAGES, recent.size())));
        Collections.reverse(lastFew);
        sb.append("\n[최근 대화]\n");
        lastFew.forEach(m -> sb.append(m.getRole() == ChatRole.USER ? "사용자: " : "AI: ")
                .append(m.getContent().replace("<<<", "").replace(">>>", "")).append('\n'));
        boolean manual = latest.getTrip() != null && latest.getTrip().isManual();
        return new Snapshot(latest.getVersionNo(), days, refs, sb.toString(), pending, lastApplied,
                latest.getChangeNote(), manual);
    }

    /** 일정 항목 → AI 에 보여 줄 참조(D1-2 등)와 이름·종류 */
    private StopRef toRef(int dayNumber, int index, ItineraryStop stop) {
        String ref = "D" + dayNumber + "-" + (index + 1);
        if (stop.isGooglePlace()) {
            return new StopRef(ref, stop.getId(), dayNumber, index, stop.getType(),
                    display(stop.getPlaceNameKo(), stop.getPlaceName()), stop.getPlaceCategory() == null ? "" : stop.getPlaceCategory(),
                    "G:" + stop.getPlaceId());
        }
        if (stop.getType() == StopType.ATTRACTION) {
            var a = stop.getAttraction();
            return new StopRef(ref, stop.getId(), dayNumber, index, stop.getType(), display(a.getNameKo(), a.getName()),
                    String.join(", ", typeLabels.toVisibleLabels(a.typesOrKind())), "A:" + a.getId());
        }
        var r = stop.getRestaurant();
        String genre = GenreLabels.joined(r.genreOrBrand());
        return new StopRef(ref, stop.getId(), dayNumber, index, stop.getType(), display(r.getNameKo(), r.getName()),
                genre == null ? "" : genre, "R:" + r.getId());
    }

    /** 메시지에 저장된 대기 중인 변경(JSON) 읽기 (못 읽으면 null) */
    private PendingEdit readPending(String json) {
        try {
            return jsonMapper.readValue(json, PendingEdit.class);
        } catch (JacksonException e) {
            log.warn("[ChatEdit] 대기 중인 변경을 읽지 못함: {}", e.getMessage());
            return null;
        }
    }

    // ===================== 도움 =====================

    /** "d2-3", "D2 - 3" → "D2-3" */
    static String normalizeRef(String ref) {
        if (ref == null) return null;
        Matcher m = REF.matcher(ref.toUpperCase(Locale.ROOT).replace(" ", ""));
        return m.find() ? "D" + m.group(1) + "-" + m.group(2) : null;
    }

    /** 원하는 말이 이름(한국어·원래)이나 종류·장르 이름에 들어 있는지 (띄어쓰기 무시) */
    /**
     * @param labelInTarget true면 사용자 말 안에 종류 이름이 들어 있어도 맞는 것으로 본다 ("조용한 정원" ⊃ "정원", 관광지용)
     */
    static boolean matchesPlace(String target, String name, String nameKo, List<String> labels, boolean labelInTarget) {
        if (target == null) return false;
        String t = squeeze(target);
        if (t.isEmpty()) return false;
        if (contains(name, t) || contains(nameKo, t)) return true;
        return labels != null && labels.stream().anyMatch(l -> contains(l, t)
                || (labelInTarget && l != null && squeeze(l).length() >= 2 && t.contains(squeeze(l))));
    }

    /** 장소를 가리키는 말 끝에 붙는 종류 말 ("후시미 이나리 신사", "니조 성") — 이름 비교 전에 뗀다 */
    private static final Pattern PLACE_SUFFIX = Pattern.compile("(신사|신궁|대사|타이샤|절|사원|공원|정원|성|박물관|미술관|수족관|동물원|시장|거리|타워|전망대)$");

    /**
     * 사용자가 말한 이름이 이 관광지를 가리키는지 (12-04, 이름으로 도시 전체를 찾을 때). 종류(라벨)로는 맞추지 않는다.
     * 일본어·영어 이름에 포함되거나, 한국어 이름과 서로 포함 (3자 이상, 끝의 "신사"·"성" 같은 말은 떼고)
     */
    static boolean namesPlace(String target, String name, String nameKo, String nameEn) {
        if (target == null) return false;
        String t = squeeze(target);
        String core = PLACE_SUFFIX.matcher(t).replaceFirst("");
        if (core.length() < 2) return false;   // "신사"·"공원"처럼 종류만 말한 것은 이름이 아니다
        if (contains(name, t) || contains(nameEn, t) || contains(nameKo, core)) return true;
        String ko = nameKo == null ? "" : PLACE_SUFFIX.matcher(squeeze(nameKo)).replaceFirst("");
        return ko.length() >= 3 && core.contains(ko);
    }

    /** "후시미 이나리 신사"처럼 종류 말 앞에 이름이 붙어 있는지 ("신사"만이면 아니다) */
    static boolean namesProperPlace(String target) {
        if (target == null) return false;
        String t = squeeze(target);
        Matcher m = PLACE_SUFFIX.matcher(t);
        return m.find() && m.start() >= 2;
    }

    /** 공백·대소문자를 무시하고 포함되는지 */
    private static boolean contains(String text, String part) {
        return text != null && squeeze(text).contains(part);
    }

    /** 공백을 모두 지우고 소문자로 */
    private static String squeeze(String s) {
        return s.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    /** 타베로그 장르 문자열(쉼표 구분) → 장르 집합 */
    private static Set<String> genresOf(String genre) {
        if (genre == null) return Set.of();
        Set<String> result = new java.util.HashSet<>();
        for (String g : genre.split(",")) if (!g.isBlank()) result.add(g.trim());
        return result;
    }

    /** 식당 선택지 옆에 붙이는 설명 (장르, 타베로그 평점, 이동, 예산 초과, 휴일) */
    private static String mealDetail(String genre, Double rating, ItineraryResponseDto.TravelDto travel,
                                     boolean overBudget, boolean closed) {
        List<String> parts = new ArrayList<>();
        String g = GenreLabels.joined(genre);
        if (g != null) parts.add(g);
        if (rating != null) parts.add("타베로그 " + String.format(Locale.ROOT, "%.2f", rating));
        if (travel != null) parts.add(moveLabel(travel));
        if (overBudget) parts.add("예산 조금 넘음");
        if (closed) parts.add("이 날 정기 휴일");
        return parts.isEmpty() ? "" : " (" + String.join(" · ", parts) + ")";
    }

    /** 관광지 선택지 옆에 붙이는 설명 (종류, 이동, 시간 넘침) */
    private static String attractionDetail(List<String> labels, ItineraryResponseDto.TravelDto travel, boolean fits) {
        List<String> parts = new ArrayList<>();
        if (labels != null && !labels.isEmpty()) parts.add(labels.get(0));
        if (travel != null) parts.add(moveLabel(travel));
        if (!fits) parts.add("시간이 넘칠 수 있어요");
        return parts.isEmpty() ? "" : " (" + String.join(" · ", parts) + ")";
    }

    /** 이동 표시 ("걸어서 6분", "대중교통 12분") */
    private static String moveLabel(ItineraryResponseDto.TravelDto travel) {
        String how = switch (travel.mode()) {
            case WALK -> "걸어서";
            case DRIVE -> "차로";
            default -> "대중교통";
        };
        return how + " " + travel.minutes() + "분";
    }

    /** 명령이 대기 중인 변경과 같은 자리를 말하는지 (다른 날·다른 항목을 말하면 새 요청으로 본다). 말하지 않았으면 같다고 본다 */
    private static boolean samePlaceAsPending(Snapshot snapshot, PendingEdit pending, EditCommand command) {
        if (pending == null) return false;
        if (notBlank(command.stopRef())) {
            StopRef ref = snapshot.refs().get(normalizeRef(command.stopRef()));
            if (ref != null && pending.stopId() != null && !ref.stopId().equals(pending.stopId())) return false;
        }
        return command.day() == null || pending.day() == null || command.day().equals(pending.day());
    }

    /** 대기 중인 선택지 중 이름이 target과 맞는 것의 번호 (1부터). 없거나 여러 개면 null */
    static Integer optionNamed(PendingEdit pending, String target) {
        if (pending == null || pending.options() == null || !notBlank(target)) return null;
        String t = squeeze(target);
        Integer found = null;
        for (int i = 0; i < pending.options().size(); i++) {
            String name = squeeze(nameOnly(pending.options().get(i).label()));
            if (name.length() < 2 || t.length() < 2) continue;
            if (t.contains(name) || name.contains(t)) {
                if (found != null) return null;
                found = i + 1;
            }
        }
        return found;
    }

    /** 선택지 이름표에서 괄호 설명을 뺀 이름 */
    static String nameOnly(String label) {
        int at = label.lastIndexOf(" (");
        return at > 0 ? label.substring(0, at) : label;
    }

    /** 한국어 이름이 있으면 그것, 없으면 원래 이름 */
    private static String display(String nameKo, String name) {
        return nameKo == null || nameKo.isBlank() ? name : nameKo;
    }

    /** 비어 있지 않은지 */
    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    /** 공백을 정리하고, 비어 있으면 null */
    private static String blankToNull(String s) {
        return notBlank(s) ? s.strip() : null;
    }

    // ===================== 내부 자료 =====================

    /** @param key 항목을 버전이 바뀌어도 가리키는 이름 (A:관광지 id · R:식당 id · G:구글 장소 id) */
    record StopRef(String ref, Long stopId, int day, int index, StopType type, String name, String detail, String key) {
        /** 항목 종류 → 한국어 (점심·저녁·카페·관광지) */
        String kindLabel() {
            return switch (type) {
                case LUNCH -> "점심";
                case DINNER -> "저녁";
                case CAFE -> "카페";
                default -> "관광지";
            };
        }
    }

    record DayView(int day, List<StopRef> stops) {
        /** 점심·저녁·카페를 넣을 기본 자리: 점심 = 첫 관광지 뒤, 카페 = 저녁 앞(없으면 끝), 저녁 = 끝 (11-29) */
        int defaultPosition(StopType type) {
            return switch (type) {
                case LUNCH -> {
                    for (int i = 0; i < stops.size(); i++) if (stops.get(i).type() == StopType.ATTRACTION) yield i + 1;
                    yield 0;
                }
                case CAFE -> defaultAddPosition();
                default -> stops.size();
            };
        }

        /** 넣을 자리를 말하지 않으면 저녁 앞 (저녁이 없으면 맨 끝) */
        int defaultAddPosition() {
            for (int i = 0; i < stops.size(); i++) {
                if (stops.get(i).type() == StopType.DINNER) return i;
            }
            return stops.size();
        }
    }

    /**
     * @param lastApplied 최근 대화에서 마지막으로 채팅으로 바꾼 표시 (되돌리기용, 없으면 null)
     * @param changeNote  지금 버전의 변경 메모
     * @param manual      직접 짜기 여행 (하루 마지막 항목도 빼기·옮기기 가능)
     */
    record Snapshot(int version, List<DayView> days, Map<String, StopRef> refs, String text, PendingEdit pending,
                    PendingEdit lastApplied, String changeNote, boolean manual) {

        Snapshot(int version, List<DayView> days, Map<String, StopRef> refs, String text, PendingEdit pending) {
            this(version, days, refs, text, pending, null, null, false);
        }

        /** 그날 key 인 항목 */
        StopRef find(int day, String key) {
            DayView d = day(day);
            return d == null || key == null ? null : d.stops().stream().filter(s -> key.equals(s.key())).findFirst().orElse(null);
        }

        /** n일차 (없으면 null) */
        DayView day(int number) {
            return days.stream().filter(d -> d.day() == number).findFirst().orElse(null);
        }
    }

    /** 후보 하나 (이름표는 한국어 이름을 채운 뒤에 만든다) */
    private record Scored(Long id, boolean restaurant, String name, String nameKo, String detail, boolean matches,
                          boolean closed) {
    }

    /** 보여줄 후보의 한국어 이름이 없으면 만들어서(저장됨) 이름표를 만든다. 실패하면 원래 이름 */
    private List<PendingEdit.Option> withKoreanNames(List<Scored> shown) {
        Map<Long, String> attractions = new LinkedHashMap<>();
        Map<Long, String> restaurants = new LinkedHashMap<>();
        shown.stream().filter(c -> c.nameKo() == null || c.nameKo().isBlank())
                .forEach(c -> (c.restaurant() ? restaurants : attractions).put(c.id(), c.name()));
        KoreanNameService.Names made = attractions.isEmpty() && restaurants.isEmpty()
                ? new KoreanNameService.Names(Map.of(), Map.of())
                : koreanNames.namesFor(attractions, restaurants);
        return shown.stream().map(c -> {
            String ko = c.nameKo() != null && !c.nameKo().isBlank() ? c.nameKo()
                    : (c.restaurant() ? made.restaurants() : made.attractions()).get(c.id());
            return new PendingEdit.Option(c.id(), display(ko, c.name()) + c.detail());
        }).toList();
    }

    /** @param marker 적용했을 때 "방금 채팅으로 바꿈" 표시 (되돌리기용, 메시지에 저장) */
    record Outcome(String reply, PendingEdit pending, ItineraryResponseDto itinerary, PendingEdit marker) {
        /** 답만 (변경 없음) */
        static Outcome reply(String reply) {
            return new Outcome(reply, null, null, null);
        }

        /** 답 + 확인을 기다리는 변경 */
        static Outcome reply(String reply, PendingEdit pending) {
            return new Outcome(reply, pending, null, null);
        }

        /** 변경을 적용했다 (새 일정 포함) */
        static Outcome applied(String reply, ItineraryResponseDto itinerary) {
            return new Outcome(reply, null, itinerary, null);
        }

        /** 변경을 적용했다 + 되돌릴 버전 표시 */
        static Outcome applied(String reply, ItineraryResponseDto itinerary, int fromVersion) {
            return new Outcome(reply, null, itinerary, new PendingEdit(PendingEdit.APPLIED, itinerary.version(), null,
                    null, null, null, List.of(), null, null, null, fromVersion, null));
        }
    }
}

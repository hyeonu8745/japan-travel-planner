package com.example.japantravelplanner.place;

import com.example.japantravelplanner.global.exception.BadRequestException;
import com.example.japantravelplanner.global.google.GooglePlacesClient;
import com.example.japantravelplanner.global.util.GeoUtils;
import com.example.japantravelplanner.itinerary.naming.KoreanNameTranslator;
import com.example.japantravelplanner.trip.entity.Trip;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * 구글 지도 링크 → 넣을 장소 (11-26 사용자 결정, 7·8단계 C).
 * ① 짧은 링크 따라가기(무료) → ② 링크의 장소 id 가 우리 데이터에 있으면 그것 (Google 호출 없음)
 * → ③ 없으면 Google 기본 정보 1건(장소 id 로, 없으면 이름+좌표 검색) → ④ 그 자리(120m)에 이름이 비슷한 우리 데이터가 있으면 그것
 * → ⑤ 아니면 Google 장소 (저장은 넣을 때 placeId 와 표시 이름만) → 검사(PlaceCheck).
 * 넣는 것은 하지 않는다 (공통 넣기·바꾸기 단계).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PlaceLinkService {

    static final double SAME_PLACE_METERS = 120;

    private final MapsLinkResolver resolver;
    private final PlaceSearchService search;
    private final GooglePlacesClient places;
    private final KoreanNameTranslator translator;
    private final LinkQuota quota;
    private final LinkPlaceCache cache;

    /** 링크로 찾은 장소와 검사 결과 */
    public record LinkPlace(PlaceItem place, PlaceCheck check) {
    }

    public LinkPlace resolve(Long userId, Trip trip, String text) {
        MapsLink link = resolver.resolve(text);
        if (link.directions()) {
            throw new BadRequestException("길찾기 링크예요. 넣을 장소를 하나씩 열어서 링크를 복사해 주세요.");
        }
        if (link.placeId() != null) {
            Optional<PlaceItem> ours = search.byPlaceId(link.placeId());
            if (ours.isPresent()) return checked(ours.get(), trip, null, null, null);
        }
        if (link.placeId() == null && link.name() == null) {
            throw new BadRequestException("지도 위치만 있는 링크예요. 장소를 눌러 연 뒤 링크를 복사해 주세요.");
        }
        quota.use(userId);
        Optional<GooglePlacesClient.BasicPlace> basic = link.placeId() != null
                ? places.basics(link.placeId())
                : places.findBasic(link.name(), link.lat(), link.lng());
        GooglePlacesClient.BasicPlace g = basic.orElseThrow(() -> new BadRequestException("구글 지도에서 이 장소를 찾지 못했어요."));
        if (g.location() == null || g.location().latitude() == null) {
            throw new BadRequestException("이 장소의 위치를 알 수 없어요.");
        }
        double lat = g.location().latitude(), lng = g.location().longitude();

        Optional<PlaceItem> same = search.near(lat, lng, SAME_PLACE_METERS).stream()
                .filter(p -> similar(p.name(), g.nameText()) || similar(p.nameKo(), g.nameText()))
                .findFirst();
        if (same.isPresent()) {
            log.info("[Link] 링크 장소가 우리 데이터에 있음: {}", same.get().name());
            return checked(same.get(), trip, g.types(), g.primaryType(), g.businessStatus());
        }
        PlaceItem item = new PlaceItem(PlaceCheck.kindOf(g.types() == null ? List.of() : g.types(), g.primaryType()),
                PlaceItem.GOOGLE, null, g.id(), g.nameText(), koreanName(g.nameText()), null, null, g.primaryType(),
                null, null, null, null, null, null, false, null, g.formattedAddress(), lat, lng);
        log.info("[Link] 구글 장소 {} ({})", g.nameText(), g.primaryType());
        LinkPlace result = checked(item, trip, g.types(), g.primaryType(), g.businessStatus());
        cache.put(userId, result);   // 넣을 때 이 값을 쓴다
        return result;
    }

    private static LinkPlace checked(PlaceItem item, Trip trip, List<String> types, String primaryType, String status) {
        PlaceCheck check = PlaceCheck.of(item.name(), types, primaryType, status, item.lat(), item.lng(), trip);
        // 우리 데이터의 종류(관광지·식당·카페)가 Google 짐작보다 정확하다
        if (PlaceItem.OUR_DATA.equals(item.source())) {
            check = new PlaceCheck(check.allowed(), check.blocks(), check.warnings(), item.type());
        }
        return new LinkPlace(item, check);
    }

    /** 같은 가게로 볼 만큼 이름이 비슷한지 (NFKC·공백 무시, 한쪽이 다른 쪽을 포함) */
    static boolean similar(String a, String b) {
        if (a == null || b == null) return false;
        String x = key(a), y = key(b);
        if (x.length() < 2 || y.length() < 2) return x.equals(y);
        return x.contains(y) || y.contains(x);
    }

    private static String key(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("[\\s・･·\\-()（）「」]", "");
    }

    /** 일본어 이름 → 한국어 (실패하면 null, 화면은 원래 이름) */
    private String koreanName(String name) {
        if (name == null) return null;
        try {
            return translator.translate(Map.of("g", name)).get("g");
        } catch (RuntimeException e) {
            log.warn("[Link] 한국어 이름 만들기 실패: {}", e.getMessage());
            return null;
        }
    }
}

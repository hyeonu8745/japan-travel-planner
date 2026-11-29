package com.example.japantravelplanner.place;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 구글 지도 주소에서 장소 정보 뽑기 (11-26 사용자 결정, AI 에게 링크를 해석시키지 않는다).
 * 예: https://www.google.com/maps/place/清水寺/@34.99,135.78,17z/data=!3m1!4b1!4m6!3m5!1s0x…!8m2!3d34.9948!4d135.785!16s…
 *     https://www.google.com/maps/search/?api=1&query=清水寺&query_place_id=ChIJ…
 *     https://maps.google.com/?q=place_id:ChIJ…
 *
 * @param placeId Google 장소 id (있을 때만)
 * @param name    장소 이름 (주소의 /place/이름/ 또는 query)
 * @param lat     좌표 (장소 표시 !3d!4d 우선, 없으면 지도 가운데 @lat,lng). 없으면 null
 */
public record MapsLink(String placeId, String name, Double lat, Double lng, boolean directions) {

    /** 따라가도 되는 주소 (짧은 링크와 구글 지도). 그 밖의 주소는 받지 않는다 (SSRF 방지) */
    static final Set<String> SHORT_HOSTS = Set.of("maps.app.goo.gl", "goo.gl", "g.co");
    static final Set<String> MAP_HOSTS = Set.of("www.google.com", "google.com", "maps.google.com",
            "www.google.co.jp", "google.co.jp", "maps.google.co.jp", "www.google.co.kr", "google.co.kr", "maps.google.co.kr");

    private static final Pattern PIN = Pattern.compile("!3d(-?\\d+\\.\\d+)!4d(-?\\d+\\.\\d+)");
    private static final Pattern AT = Pattern.compile("/@(-?\\d+\\.\\d+),(-?\\d+\\.\\d+)");
    private static final Pattern PLACE_ID = Pattern.compile("(ChIJ[0-9A-Za-z_\\-]{10,})");
    private static final Pattern PLACE_NAME = Pattern.compile("/maps/place/([^/@?]+)");

    /** 받을 수 있는 주소인지 (https, 허용한 곳) */
    public static boolean isShort(URI uri) {
        return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                && SHORT_HOSTS.contains(uri.getHost().toLowerCase(Locale.ROOT));
    }

    public static boolean isMap(URI uri) {
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                && MAP_HOSTS.contains(host) && (host.startsWith("maps.") || uri.getPath().startsWith("/maps"));
    }

    /** 구글 지도 긴 주소 → 장소 정보 (장소가 아니면 empty) */
    public static Optional<MapsLink> parse(URI uri) {
        if (!isMap(uri)) return Optional.empty();
        String raw = uri.toString();
        String decoded = URLDecoder.decode(raw.replace("+", "%2B"), StandardCharsets.UTF_8);
        boolean directions = uri.getPath().startsWith("/maps/dir");

        String placeId = null;
        String query = queryParam(uri, "query_place_id");
        if (query == null) {
            String q = queryParam(uri, "q");
            if (q != null && q.startsWith("place_id:")) query = q.substring("place_id:".length());
        }
        if (query != null && PLACE_ID.matcher(query).matches()) placeId = query;
        if (placeId == null) {
            Matcher m = PLACE_ID.matcher(decoded);
            if (m.find()) placeId = m.group(1);
        }

        String name = null;
        Matcher n = PLACE_NAME.matcher(raw);
        if (n.find()) name = URLDecoder.decode(n.group(1).replace("+", " "), StandardCharsets.UTF_8).strip();
        if (name == null) {
            String q = queryParam(uri, "query");
            if (q == null) q = queryParam(uri, "q");
            if (q != null && !q.startsWith("place_id:") && !q.matches("-?\\d+\\.\\d+\\s*,\\s*-?\\d+\\.\\d+")) name = q.strip();
        }

        Double lat = null, lng = null;
        Matcher pin = PIN.matcher(decoded);
        if (pin.find()) {
            lat = Double.parseDouble(pin.group(1));
            lng = Double.parseDouble(pin.group(2));
        } else {
            Matcher at = AT.matcher(decoded);
            if (at.find()) {
                lat = Double.parseDouble(at.group(1));
                lng = Double.parseDouble(at.group(2));
            } else {
                String q = queryParam(uri, "q");
                if (q == null) q = queryParam(uri, "query");
                if (q != null && q.matches("-?\\d+\\.\\d+\\s*,\\s*-?\\d+\\.\\d+")) {
                    String[] xy = q.split(",");
                    lat = Double.parseDouble(xy[0].strip());
                    lng = Double.parseDouble(xy[1].strip());
                }
            }
        }
        if (placeId == null && name == null && lat == null) return Optional.empty();
        return Optional.of(new MapsLink(placeId, name, lat, lng, directions));
    }

    /** 주소의 ?이름=값 (디코딩, 없으면 null) */
    static String queryParam(URI uri, String key) {
        String q = uri.getRawQuery();
        if (q == null) return null;
        for (String pair : q.split("&")) {
            int i = pair.indexOf('=');
            String k = i < 0 ? pair : pair.substring(0, i);
            if (k.equals(key)) {
                return i < 0 ? "" : URLDecoder.decode(pair.substring(i + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }
}

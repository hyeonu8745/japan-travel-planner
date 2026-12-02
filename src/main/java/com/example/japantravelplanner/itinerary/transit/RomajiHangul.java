package com.example.japantravelplanner.itinerary.transit;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 일본어 로마자(헵번식) 역 이름 → 한글 (12-02). 한국어 이름이 없는 역에만 쓴다 ("Ebisu-cho" → "에비스초").
 * 국립국어원 일본어 표기 원칙을 따른다: 첫 글자의 か·た·ちゃ 줄은 예사소리(교토·도쿄), 가운데는 거센소리,
 * っ → ㅅ 받침, ん → ㄴ 받침, 장음은 적지 않는다. 일본어 로마자로 읽을 수 없는 글자(영어 단어 등)가 있으면 null
 */
final class RomajiHangul {

    // 초성 번호 (ㄱ0 ㄴ2 ㄷ3 ㄹ5 ㅁ6 ㅂ7 ㅅ9 ㅆ10 ㅇ11 ㅈ12 ㅊ14 ㅋ15 ㅌ16 ㅍ17 ㅎ18)
    private static final int G = 0, N = 2, D = 3, R = 5, M = 6, B = 7, S = 9, SS = 10, O = 11, J = 12, CH = 14,
            K = 15, T = 16, P = 17, H = 18;
    // 중성 번호
    private static final int A = 0, YA = 2, E = 5, WA = 9, OO = 8, YO = 12, U = 13, YU = 17, EU = 18, I = 20;
    private static final int FINAL_N = 4, FINAL_S = 19;

    /** 로마자 음절 → {가운데 초성, 중성, 첫 글자일 때 초성} */
    private static final Map<String, int[]> SYLLABLES = syllables();

    private RomajiHangul() {
    }

    private static Map<String, int[]> syllables() {
        Map<String, int[]> m = new java.util.HashMap<>();
        String[] vowels = {"a", "i", "u", "e", "o"};
        int[] med = {A, I, U, E, OO};
        Object[][] rows = {
                {"", O, O}, {"k", K, G}, {"g", G, G}, {"s", S, S}, {"z", J, J}, {"t", T, D}, {"d", D, D},
                {"n", N, N}, {"h", H, H}, {"b", B, B}, {"p", P, P}, {"m", M, M}, {"r", R, R},
        };
        for (Object[] row : rows) {
            for (int v = 0; v < 5; v++) {
                m.put(row[0] + vowels[v], new int[]{(int) row[1], med[v], (int) row[2]});
            }
        }
        // 예외 음절
        m.put("su", new int[]{S, EU, S});
        m.put("zu", new int[]{J, EU, J});
        m.put("du", new int[]{J, EU, J});
        m.put("tsu", new int[]{SS, EU, SS});
        m.put("shi", new int[]{S, I, S});
        m.put("ji", new int[]{J, I, J});
        m.put("chi", new int[]{CH, I, J});
        m.put("fu", new int[]{H, U, H});
        m.put("ya", new int[]{O, YA, O});
        m.put("yu", new int[]{O, YU, O});
        m.put("yo", new int[]{O, YO, O});
        m.put("wa", new int[]{O, WA, O});
        m.put("wo", new int[]{O, OO, O});
        m.put("sha", new int[]{S, YA, S});
        m.put("shu", new int[]{S, YU, S});
        m.put("sho", new int[]{S, YO, S});
        m.put("ja", new int[]{J, A, J});
        m.put("ju", new int[]{J, U, J});
        m.put("jo", new int[]{J, OO, J});
        m.put("cha", new int[]{CH, A, J});
        m.put("chu", new int[]{CH, U, J});
        m.put("cho", new int[]{CH, OO, J});
        Object[][] yoon = {{"ky", K, G}, {"gy", G, G}, {"ny", N, N}, {"hy", H, H}, {"by", B, B}, {"py", P, P},
                {"my", M, M}, {"ry", R, R}};
        for (Object[] y : yoon) {
            m.put(y[0] + "a", new int[]{(int) y[1], YA, (int) y[2]});
            m.put(y[0] + "u", new int[]{(int) y[1], YU, (int) y[2]});
            m.put(y[0] + "o", new int[]{(int) y[1], YO, (int) y[2]});
        }
        return Map.copyOf(m);
    }

    /** 영어 이름 → 한글. 읽을 수 없으면 null */
    static String of(String romaji) {
        if (romaji == null || romaji.isBlank()) return null;
        String s = Normalizer.normalize(romaji, Normalizer.Form.NFD).replaceAll("\\p{M}", "")   // ō → o
                .toLowerCase(Locale.ROOT).strip();
        s = s.replaceAll("\\s*\\(.*?\\)", "").replaceAll("\\s+station$", "").strip();   // "(Botanical Gardens)" 같은 덧붙임
        List<int[]> out = new ArrayList<>();   // {초성, 중성, 종성}
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == ' ' || c == '-' || c == '\'' || c == '’') {
                i++;
                continue;
            }
            if (c >= '0' && c <= '9') {   // "3-chome" → "3초메"
                out.add(new int[]{-1, c, 0});
                i++;
                continue;
            }
            if (c < 'a' || c > 'z') return null;
            char next = i + 1 < s.length() ? s.charAt(i + 1) : 0;
            // ん: 끝, 자음 앞(y 빼고), 구분자 앞
            if (c == 'n' && !out.isEmpty() && (next == 0 || next == ' ' || next == '-' || next == '\''
                    || (!isVowel(next) && next != 'y'))) {
                if (!setFinal(out, FINAL_N)) return null;
                i++;
                continue;
            }
            // b·p·m 앞의 m 은 ん (Nippombashi → 닛폰바시)
            if (c == 'm' && (next == 'b' || next == 'p' || next == 'm') && !out.isEmpty()) {
                if (!setFinal(out, FINAL_N)) return null;
                i++;
                continue;
            }
            // っ: 같은 자음 두 번, tch
            if (!out.isEmpty() && !isVowel(c) && c != 'n' && (next == c || (c == 't' && next == 'c'))) {
                if (!setFinal(out, FINAL_S)) return null;
                i++;
                continue;
            }
            int[] syl = null;
            int len = 0;
            for (int l = 3; l >= 1; l--) {
                if (i + l > s.length()) continue;
                int[] f = SYLLABLES.get(s.substring(i, i + l));
                if (f != null) {
                    syl = f;
                    len = l;
                    break;
                }
            }
            if (syl == null) return null;
            boolean first = out.isEmpty();   // 맨 앞만 예사소리 (숫자 뒤 "3-chome" 은 초메)
            out.add(new int[]{first ? syl[2] : syl[0], syl[1], 0});
            i += len;
        }
        if (out.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        for (int[] x : out) sb.append(x[0] < 0 ? (char) x[1] : (char) (0xAC00 + (x[0] * 21 + x[1]) * 28 + x[2]));
        return sb.toString();
    }

    private static boolean isVowel(char c) {
        return c == 'a' || c == 'i' || c == 'u' || c == 'e' || c == 'o';
    }

    /** 앞 음절에 받침 (이미 받침이 있으면 읽을 수 없는 이름) */
    private static boolean setFinal(List<int[]> out, int fin) {
        int[] last = out.get(out.size() - 1);
        if (last[0] < 0 || last[2] != 0) return false;
        last[2] = fin;
        return true;
    }
}

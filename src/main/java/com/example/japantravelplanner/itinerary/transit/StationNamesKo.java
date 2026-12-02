package com.example.japantravelplanner.itinerary.transit;

import java.util.Map;

/**
 * 데이터에 한국어·영어 이름이 없는 역 중 대표 관광지 1.5km 안 철도역과 대표 관광지에서 내리는 버스 정류장의 한국어 이름
 * (12-02 전 도시 점검).
 * 국립국어원 일본어 표기법(첫 글자 예사소리, ん → ㄴ, っ → ㅅ). 다른 역은 TransitGraph 가 같은 이름 역·로마자로 채운다
 */
final class StationNamesKo {

    private StationNamesKo() {
    }

    static final Map<String, String> BY_NAME = Map.ofEntries(
            Map.entry("乙原", "오토바루"), Map.entry("雲泉寺", "운센지"),
            Map.entry("太宰府", "다자이후"), Map.entry("櫛田神社前", "구시다진자마에"),
            Map.entry("強羅", "고라"), Map.entry("七ツ屋", "나나쓰야"),
            Map.entry("ポートターミナル", "포트터미널"), Map.entry("花隈", "하나쿠마"), Map.entry("貿易センター", "보에키센터"),
            Map.entry("七条", "시치조"), Map.entry("三条", "산조"), Map.entry("伏見稲荷", "후시미이나리"),
            Map.entry("出町柳", "데마치야나기"), Map.entry("清水五条", "기요미즈고조"), Map.entry("祇園四条", "기온시조"),
            Map.entry("神宮丸太町", "진구마루타마치"), Map.entry("藤森", "후지노모리"), Map.entry("鳥羽街道", "도바카이도"),
            Map.entry("龍谷大前深草", "류코쿠다이마에후카쿠사"),
            Map.entry("壺川", "쓰보가와"), Map.entry("安里", "아사토"), Map.entry("旭橋", "아사히바시"),
            Map.entry("牧志", "마키시"), Map.entry("県庁前", "겐초마에"),
            Map.entry("中之島", "나카노시마"), Map.entry("今池", "이마이케"), Map.entry("大江橋", "오에바시"),
            Map.entry("我孫子道", "아비코미치"), Map.entry("渡辺橋", "와타나베바시"),
            Map.entry("中腹", "주후쿠"), Map.entry("山頂", "산초"), Map.entry("発寒", "핫사무"), Map.entry("苗穂", "나에보"),
            Map.entry("明治神宮前", "메이지진구마에"), Map.entry("霞ヶ関", "가스미가세키"),
            // 영어 이름이 틀린 역 (OSM "Shitannoji-mae" → 로마자 변환이 "시탄노지")
            Map.entry("四天王寺前夕陽ヶ丘", "시텐노지마에유히가오카"),
            // 버스 정류장
            Map.entry("ポーラ美術館", "폴라미술관"), Map.entry("ザ・プリンス 箱根", "더프린스하코네"),
            Map.entry("大仏前", "다이부쓰마에"), Map.entry("鎌倉八幡宮前", "가마쿠라하치만구마에"),
            Map.entry("八幡宮裏", "하치만구우라"), Map.entry("長谷観音", "하세칸논"), Map.entry("浄明寺", "조묘지"),
            Map.entry("国立工芸館・県立美術館", "국립공예관·현립미술관"), Map.entry("21世紀美術館", "21세기미술관"),
            Map.entry("武蔵ヶ辻・近江町市場", "무사시가쓰지·오미초시장"), Map.entry("本多の森ホール", "혼다노모리홀"),
            Map.entry("浅間神社前", "센겐진자마에"), Map.entry("氷室神社・国立博物館", "히무로진자·국립박물관"),
            Map.entry("高山陣屋前", "다카야마진야마에"), Map.entry("天満神社前", "덴만진자마에"));

    /** 역 이름(끝의 駅·N番線 뺀 것)으로 */
    static String of(String name) {
        if (name == null) return null;
        return BY_NAME.get(name.replaceAll("(駅)?(\\d+番線|\\d+番のりば)?$", "").replaceAll("駅$", ""));
    }
}

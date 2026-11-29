package com.example.japantravelplanner.usage;

/**
 * 돈이 드는 바깥 호출과 상한 걸림 (11-29 비용 정책). 예상 비용 단가는 설정값 app.policy.prices 의 키(이름 그대로)로 찾는다.
 * AI 는 모델별 토큰 단가(app.policy.ai-prices), 나머지는 1건 단가.
 */
public enum UsageKind {
    /** OpenAI 글 (일정 설명·취향 대화·채팅 수정·한국어 이름·리뷰 분석) — detail = 모델 */
    AI_TEXT,
    /** OpenAI 이미지 (포스터 한 장) */
    AI_IMAGE,
    /** Google 장소 상세 (리뷰·사진 목록·영업시간 포함) */
    GOOGLE_DETAILS,
    /** Google 장소 사진 주소 */
    GOOGLE_PHOTO,
    /** Google 텍스트 검색 (식당 확인·링크 장소 찾기) */
    GOOGLE_TEXT_SEARCH,
    /** Google 텍스트 검색 + 평점 */
    GOOGLE_TEXT_SEARCH_RATING,
    /** Google 장소 기본 정보 (링크·좌표 30일 갱신) */
    GOOGLE_BASIC,
    /** Google 주소 → 좌표 (숙소) */
    GOOGLE_GEOCODE,
    /** Google 길찾기 (도보 시간, 꺼져 있음) */
    GOOGLE_ROUTES,
    /** 구글 지도 링크로 장소 찾기 1번 (Google 호출은 따로 기록, 하루 상한 세기용 0원) */
    LINK_LOOKUP,
    /** 상한에 걸림 (429) — detail = 기능 */
    LIMIT_HIT
}

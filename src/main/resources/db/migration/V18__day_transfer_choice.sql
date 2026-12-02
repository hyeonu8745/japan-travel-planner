-- 당일치기 날 숙소 ↔ 출발역 구간에서 사용자가 고른 대중교통 경로 (12-02). 비어 있으면 추천 경로
ALTER TABLE itinerary_days ADD COLUMN go_transit_choice VARCHAR(500);
ALTER TABLE itinerary_days ADD COLUMN back_transit_choice VARCHAR(500);

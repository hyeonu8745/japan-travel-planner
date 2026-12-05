-- 12-05 채팅 "그날 다시 짜기": 마지막 날 짐을 숙소가 아닌 곳(역 코인로커 등)에 맡기고 거기서 공항으로 바로 가는 날
ALTER TABLE itinerary_days ADD COLUMN luggage_name VARCHAR(100);
ALTER TABLE itinerary_days ADD COLUMN luggage_lat DOUBLE PRECISION;
ALTER TABLE itinerary_days ADD COLUMN luggage_lng DOUBLE PRECISION;
-- 짐 맡긴 곳 → 출발 공항 이동 분 (맡길 때 계산해 둔다)
ALTER TABLE itinerary_days ADD COLUMN luggage_airport_minutes INTEGER;

-- 7·8단계 (11-29): 구글 지도 링크로 넣은 장소 (우리 데이터에 없는 곳). attraction_id·restaurant_id 는 비고 이 칸을 채운다.
-- Google 약관: place_id 는 계속 저장 가능, 좌표는 30일까지 → place_cached_at 으로 받은 날을 남긴다
ALTER TABLE public.itinerary_stops ADD COLUMN place_id VARCHAR(300);
ALTER TABLE public.itinerary_stops ADD COLUMN place_name VARCHAR(200);
ALTER TABLE public.itinerary_stops ADD COLUMN place_name_ko VARCHAR(200);
ALTER TABLE public.itinerary_stops ADD COLUMN place_category VARCHAR(60);
ALTER TABLE public.itinerary_stops ADD COLUMN place_lat DOUBLE PRECISION;
ALTER TABLE public.itinerary_stops ADD COLUMN place_lng DOUBLE PRECISION;
ALTER TABLE public.itinerary_stops ADD COLUMN place_cached_at DATE;

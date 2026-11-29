-- 7·8단계 A (11-29): 사용자가 고른 대중교통 경로 (앞 장소 → 이 항목, TransitPlan.key). 비어 있으면 추천 경로
ALTER TABLE public.itinerary_stops ADD COLUMN transit_choice VARCHAR(500);

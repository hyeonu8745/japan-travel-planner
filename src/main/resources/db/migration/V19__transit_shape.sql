-- 12-02: 노선 모양 (OSM 노선 관계의 선로·도로 way 를 이은 선). "위도,경도;위도,경도;…" 소수 5자리.
-- 지도에 정류장끼리 직선 대신 실제 선로·도로를 따라 그리는 데만 쓴다. 없으면(국토수치정보 노선·못 받은 노선) 예전처럼 역을 잇는다
ALTER TABLE public.transit_routes ADD COLUMN shape TEXT;

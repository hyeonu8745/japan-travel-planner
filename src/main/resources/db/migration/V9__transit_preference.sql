-- 7·8단계 A (11-29): 대중교통 경로 안내 우선 (ANY 상관없음 / RAIL 전철 우선 / BUS 버스 우선). 비어 있으면 ANY
ALTER TABLE public.trips ADD COLUMN transit_preference VARCHAR(10);

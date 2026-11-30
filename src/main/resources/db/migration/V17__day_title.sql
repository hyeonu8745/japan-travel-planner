-- 사용자가 정한 날 제목 (11-30). 비어 있으면 지역 이름을 제목으로 쓴다. 일정을 새로 만들면 비워진다
ALTER TABLE itinerary_days ADD COLUMN title VARCHAR(40);

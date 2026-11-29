-- 11-29 7·8단계 취향 받기: 동행·스타일·하루 시작·밤 일정·피하고 싶은 것·다녀온 곳·카페·음식 취향 (모두 선택, 비면 지금과 같음)
ALTER TABLE public.trips ADD COLUMN taste_companion VARCHAR(10);
ALTER TABLE public.trips ADD COLUMN taste_style VARCHAR(10);
ALTER TABLE public.trips ADD COLUMN taste_day_start VARCHAR(10);
ALTER TABLE public.trips ADD COLUMN taste_night_out BOOLEAN;
ALTER TABLE public.trips ADD COLUMN taste_avoids VARCHAR(100);
ALTER TABLE public.trips ADD COLUMN taste_visited VARCHAR(1000);
ALTER TABLE public.trips ADD COLUMN taste_cafe_break BOOLEAN;
ALTER TABLE public.trips ADD COLUMN taste_food_style VARCHAR(10);
ALTER TABLE public.trips ADD COLUMN taste_drinks BOOLEAN;
ALTER TABLE public.trips ADD COLUMN taste_smoke_free BOOLEAN;
ALTER TABLE public.trips ADD COLUMN taste_korean_menu BOOLEAN;
ALTER TABLE public.trips ADD COLUMN taste_food_likes VARCHAR(300);
ALTER TABLE public.trips ADD COLUMN taste_food_avoids VARCHAR(300);

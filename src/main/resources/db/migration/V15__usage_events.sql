-- 사용량 기록 (11-29 비용 정책): AI·Google 호출과 상한 걸림. 관리자 페이지 사용량·비용 화면에서 읽는다.
-- created_at 은 서버 Clock(UTC) 기준. 회원을 지워도 비용 기록은 남게 외래키를 걸지 않는다.
CREATE TABLE public.usage_events (
    id            bigserial PRIMARY KEY,
    user_id       bigint,
    trip_id       bigint,
    feature       character varying(80),
    kind          character varying(30) NOT NULL,
    detail        character varying(60),
    units         integer NOT NULL DEFAULT 1,
    input_tokens  integer,
    output_tokens integer,
    cost_usd      numeric(12, 6) NOT NULL DEFAULT 0,
    created_at    timestamp without time zone NOT NULL
);

CREATE INDEX idx_usage_events_created ON public.usage_events (created_at);
CREATE INDEX idx_usage_events_user_kind ON public.usage_events (user_id, kind, created_at);

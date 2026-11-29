-- 관리자 페이지 (11-29). 권한·설정값 덮어쓰기·교통 경로 값 덮어쓰기·고친 기록
ALTER TABLE public.users ADD COLUMN role character varying(10) NOT NULL DEFAULT 'USER';

-- 화면에서 바꾼 상한 (없으면 application.yaml 값)
CREATE TABLE public.admin_settings (
    setting_key  character varying(60) PRIMARY KEY,
    value        character varying(200) NOT NULL,
    updated_by   bigint,
    updated_at   timestamp without time zone NOT NULL
);

-- 당일치기·숙소 이동 경로의 시간·운임·확인 여부 (없으면 코드 값)
CREATE TABLE public.route_overrides (
    route_kind   character varying(10) NOT NULL,   -- DAY_TRIP · MOVE
    route_code   character varying(40) NOT NULL,   -- OSAKA_KYOTO 등
    minutes      integer NOT NULL,
    fare_yen     integer NOT NULL,
    label        character varying(100) NOT NULL,
    verified     boolean NOT NULL,
    note         character varying(300),
    updated_by   bigint,
    updated_at   timestamp without time zone NOT NULL,
    PRIMARY KEY (route_kind, route_code)
);

-- 관리자가 고친 기록 (누가·언제·무엇을, 전후 값)
CREATE TABLE public.admin_audit (
    id           bigserial PRIMARY KEY,
    admin_id     bigint NOT NULL,
    action       character varying(40) NOT NULL,
    target       character varying(100) NOT NULL,
    before_value text,
    after_value  text,
    created_at   timestamp without time zone NOT NULL
);
CREATE INDEX idx_admin_audit_created ON public.admin_audit (created_at);

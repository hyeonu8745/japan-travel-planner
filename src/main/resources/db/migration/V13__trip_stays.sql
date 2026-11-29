-- 11-29 7·8단계 숙소 여러 곳 (2~3곳일 때만, 한 곳이면 trips 의 숙소 칸 그대로)
CREATE TABLE public.trip_stays (
    trip_id bigint NOT NULL REFERENCES public.trips(id) ON DELETE CASCADE,
    stay_order integer NOT NULL,
    name character varying(255),
    address character varying(500),
    city character varying(20),
    check_in date,
    check_out date,
    day_trip_cities character varying(200),
    location geometry(Point,4326),
    PRIMARY KEY (trip_id, stay_order)
);

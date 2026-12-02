package com.example.japantravelplanner.admin;

import com.example.japantravelplanner.admin.AdminDto.*;
import com.example.japantravelplanner.global.exception.BadRequestException;
import com.example.japantravelplanner.global.exception.NotFoundException;
import com.example.japantravelplanner.trip.region.City;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * 꼭 가는 곳 관리 (11-29, 관리자 페이지 3번 일부). 예전에 tsv·SQL 로 하던 일. 바꾸면 새로 만드는 일정부터 반영된다.
 * PC 데이터 파일(must_see.tsv·clean_attractions.json)은 고치지 않는다 → 다시 가져오기 전에 관리자 기록(admin_audit)을 보고 파일에도 옮길 것
 */
@Service
@RequiredArgsConstructor
public class AdminAttractionService {

    /** 한 번에 받는 최대 개수: 꼭 가는 곳(약 212곳)을 한 화면에 다 보이게 (12-02, 예전 200) */
    static final int MAX_LIMIT = 500;

    private final JdbcTemplate jdbc;
    private final AuditLog audit;

    private static final String SELECT = """
            SELECT a.id, a.name, a.name_ko, a.city, a.kind, coalesce(a.must_see, false) AS must_see, a.popularity,
                   a.rating, a.review_cnt, a.photo_thumb FROM attractions a
            """;

    @Transactional(readOnly = true)
    public List<AttractionRow> search(String city, String q, Boolean mustSee, int limit) {
        if (limit < 1 || limit > MAX_LIMIT) throw new BadRequestException("개수는 1에서 " + MAX_LIMIT + " 사이로 정해 주세요.");
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (city != null && !city.isBlank()) {
            City c = City.of(city.trim()).orElseThrow(() -> new BadRequestException("도시 코드를 확인해 주세요. (예: OSAKA)"));
            where.append(" AND a.city = ?");
            args.add(c.name());
        }
        if (q != null && !q.isBlank()) {
            String like = "%" + q.strip().replace("%", "\\%").replace("_", "\\_") + "%";
            where.append(" AND (a.name ILIKE ? OR a.name_ko ILIKE ? OR a.name_en ILIKE ?)");
            args.add(like);
            args.add(like);
            args.add(like);
        }
        if (mustSee != null) {
            where.append(" AND coalesce(a.must_see, false) = ?");
            args.add(mustSee);
        }
        args.add(limit);
        return jdbc.query(SELECT + where + " ORDER BY coalesce(a.must_see, false) DESC, a.popularity DESC NULLS LAST, a.id LIMIT ?",
                (rs, i) -> row(rs), args.toArray());
    }

    private static AttractionRow row(java.sql.ResultSet rs) throws java.sql.SQLException {
        String city = rs.getString("city");
        return new AttractionRow(rs.getLong("id"), rs.getString("name"), rs.getString("name_ko"), city,
                City.of(city).map(City::label).orElse(null), rs.getString("kind"), rs.getBoolean("must_see"),
                (Integer) rs.getObject("popularity"), (Double) rs.getObject("rating"), (Integer) rs.getObject("review_cnt"),
                rs.getString("photo_thumb"));
    }

    /** 꼭 가는 곳 넣기·빼기 (미리보기 → 적용) */
    @Transactional
    public MustSeeChangeResult mustSee(Long adminId, Long id, MustSeeChange change) {
        AttractionRow a = jdbc.query(SELECT + " WHERE a.id = ?", (rs, i) -> row(rs), id).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("관광지를 찾을 수 없습니다."));
        if (change.mustSee() == null) throw new BadRequestException("mustSee 를 true 또는 false 로 보내 주세요.");
        long before = cityCount(a.city());
        boolean changed = a.mustSee() != change.mustSee();
        long after = before + (changed ? (change.mustSee() ? 1 : -1) : 0);
        if (change.applying() && changed) {
            jdbc.update("UPDATE attractions SET must_see = ?, updated_at = now() WHERE id = ?", change.mustSee(), id);
            audit.write(adminId, change.mustSee() ? "MUST_SEE_ADD" : "MUST_SEE_REMOVE", "attraction:" + id + " " + a.name(),
                    String.valueOf(a.mustSee()), String.valueOf(change.mustSee()));
        }
        return new MustSeeChangeResult(a, a.mustSee(), change.mustSee(), before, after, change.applying() && changed);
    }

    private long cityCount(String city) {
        Long n = jdbc.queryForObject("SELECT count(*) FROM attractions WHERE city = ? AND must_see", Long.class, city);
        return n == null ? 0 : n;
    }
}

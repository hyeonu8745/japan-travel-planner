package com.example.japantravelplanner.facility.repository;

import com.example.japantravelplanner.facility.entity.Facility;
import com.example.japantravelplanner.facility.entity.FacilityType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

/** 편의 시설 저장소 */
public interface FacilityRepository extends JpaRepository<Facility, Long> {

    /** 이미 들어간 OSM 아이디인지 (다시 가져올 때 중복 방지) */
    boolean existsByOsmId(String osmId);

    /** 한 종류의 가까운 곳 (반경 안, 가까운 순) */
    @Query(value = """
            SELECT * FROM facilities f
            WHERE f.type = :type
              AND ST_DWithin(f.location::geography, ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography, :radius)
            ORDER BY f.location <-> ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)
            LIMIT :limit
            """, nativeQuery = true)
    List<Facility> findNearest(@Param("type") String type, @Param("lat") double lat, @Param("lng") double lng,
                               @Param("radius") double radiusMeters, @Param("limit") int limit);

    /** 한 종류가 반경 안에 몇 곳인지 */
    @Query(value = """
            SELECT count(*) FROM facilities f
            WHERE f.type = :type
              AND ST_DWithin(f.location::geography, ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography, :radius)
            """, nativeQuery = true)
    long countNear(@Param("type") String type, @Param("lat") double lat, @Param("lng") double lng,
                   @Param("radius") double radiusMeters);

    default List<Facility> findNearest(FacilityType type, double lat, double lng, double radiusMeters, int limit) {
        return findNearest(type.name(), lat, lng, radiusMeters, limit);
    }

    default long countNear(FacilityType type, double lat, double lng, double radiusMeters) {
        return countNear(type.name(), lat, lng, radiusMeters);
    }
}

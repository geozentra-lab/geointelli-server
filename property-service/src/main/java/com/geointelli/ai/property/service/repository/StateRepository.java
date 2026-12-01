package com.geointelli.ai.property.service.repository;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import com.geointelli.ai.property.service.entity.State;

public interface StateRepository extends JpaRepository<State, Long> {
    Optional<State> findByCodeIgnoreCase(String code);

    Optional<State> findByNameIgnoreCase(String name);

    /**
     * Every state that has a boundary (SCRUM-208), as one GeoJSON FeatureCollection built by PostGIS, sorted by
     * state code. Each feature carries the state's code, name, FIPS code, boundary source and vintage, and hasData
     * (at least one property in one of its counties). Geometries are simplified for display with
     * ST_SimplifyPreserveTopology (tolerance in degrees) and written with 5 decimals (about 1 m).
     */
    @Query(value = """
        SELECT CAST(json_build_object(
                   'type', 'FeatureCollection',
                   'features', COALESCE(json_agg(x.feature ORDER BY x.code), CAST('[]' AS json))) AS text)
        FROM (
            SELECT s.code,
                   json_build_object(
                       'type', 'Feature',
                       'id', s.code,
                       'properties', json_build_object(
                           'code', s.code,
                           'name', s.name,
                           'fips', s.fips_code,
                           'hasData', EXISTS (SELECT 1 FROM counties c JOIN properties p ON p.county_id = c.id
                                              WHERE c.state_id = s.id),
                           'boundarySource', s.boundary_source,
                           'boundaryVintage', s.boundary_vintage),
                       'geometry', CAST(ST_AsGeoJSON(ST_SimplifyPreserveTopology(s.boundary, :tolerance), 5) AS json)
                   ) AS feature
            FROM states s
            WHERE s.boundary IS NOT NULL
        ) x
        """, nativeQuery = true)
    String findBoundariesGeoJson(@Param("tolerance") double tolerance);
}

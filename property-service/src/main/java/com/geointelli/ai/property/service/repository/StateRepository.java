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
     * ST_SimplifyPreserveTopology (tolerance in degrees), always written as a MultiPolygon (a single-part
     * boundary comes out of the simplification as a Polygon), with 5 decimals (about 1 m).
     * <p>
     * The states holding properties are found once, in {@code with_data}, rather than with an {@code EXISTS} per
     * state (see {@link CountyRepository#findBoundariesGeoJson}).
     */
    @Query(value = """
        WITH with_data AS (
            SELECT DISTINCT c.state_id FROM counties c
            WHERE c.id IN (SELECT DISTINCT county_id FROM properties WHERE county_id IS NOT NULL))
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
                           'hasData', s.id IN (SELECT state_id FROM with_data),
                           'boundarySource', s.boundary_source,
                           'boundaryVintage', s.boundary_vintage),
                       'geometry', CAST(ST_AsGeoJSON(ST_Multi(ST_SimplifyPreserveTopology(s.boundary, :tolerance)), 5) AS json)
                   ) AS feature
            FROM states s
            WHERE s.boundary IS NOT NULL
        ) x
        """, nativeQuery = true)
    String findBoundariesGeoJson(@Param("tolerance") double tolerance);
}

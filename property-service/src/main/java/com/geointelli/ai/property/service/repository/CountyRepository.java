package com.geointelli.ai.property.service.repository;

import java.util.Optional;
import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.repository.query.Param;
import com.geointelli.ai.property.service.entity.County;

public interface CountyRepository extends JpaRepository<County, Long> {
    @EntityGraph(attributePaths = "state")
    List<County> findByIdIn(List<Long> ids);

    @EntityGraph(attributePaths = "state")
    List<County> findByState_IdOrderByNameAsc(Long stateId);

    /**
     * The counties of one state that have a boundary (SCRUM-208), as one GeoJSON FeatureCollection built by
     * PostGIS, sorted by name. Each feature carries the county's id, name, FIPS code, state code, boundary source
     * and vintage, and hasData (at least one property in the county). Geometries are simplified for display with
     * ST_SimplifyPreserveTopology (tolerance in degrees) and written with 5 decimals (about 1 m).
     */
    @Query(value = """
        SELECT CAST(json_build_object(
                   'type', 'FeatureCollection',
                   'features', COALESCE(json_agg(x.feature ORDER BY x.name, x.id), CAST('[]' AS json))) AS text)
        FROM (
            SELECT c.id, c.name,
                   json_build_object(
                       'type', 'Feature',
                       'id', c.id,
                       'properties', json_build_object(
                           'id', c.id,
                           'name', c.name,
                           'fips', c.fips_code,
                           'state', s.code,
                           'hasData', EXISTS (SELECT 1 FROM properties p WHERE p.county_id = c.id),
                           'boundarySource', c.boundary_source,
                           'boundaryVintage', c.boundary_vintage),
                       'geometry', CAST(ST_AsGeoJSON(ST_SimplifyPreserveTopology(c.boundary, :tolerance), 5) AS json)
                   ) AS feature
            FROM counties c
            JOIN states s ON s.id = c.state_id
            WHERE c.state_id = :stateId AND c.boundary IS NOT NULL
        ) x
        """, nativeQuery = true)
    String findBoundariesGeoJson(@Param("stateId") Long stateId, @Param("tolerance") double tolerance);

    @Modifying
    @Query(value = """
        INSERT INTO states (code, name) VALUES (:code, :name)
        ON CONFLICT DO NOTHING
        """, nativeQuery = true)
    void insertStateIfAbsent(@Param("code") String code, @Param("name") String name);

    @Modifying
    @Query(value = """
        INSERT INTO counties (state_id, name)
        SELECT id, :county FROM states WHERE code = :code
        ON CONFLICT DO NOTHING
        """, nativeQuery = true)
    void insertCountyIfAbsent(@Param("county") String county, @Param("code") String code);

    @Query("""
        SELECT c FROM County c JOIN FETCH c.state s
        WHERE LOWER(c.name) = LOWER(:county)
          AND (LOWER(s.code) = LOWER(:state) OR LOWER(s.name) = LOWER(:state))
        """)
    Optional<County> findByCountyAndState(@Param("county") String county, @Param("state") String state);

    /** ID of the county with this five-digit FIPS code ({@code counties.fips_code}, migration V42). */
    @Query(value = "SELECT id FROM counties WHERE fips_code = :fips", nativeQuery = true)
    Optional<Long> findIdByFipsCode(@Param("fips") String fips);

    /** The county of a property, with its state; empty when the property is missing or has no county. */
    @Query("""
        SELECT c FROM County c JOIN FETCH c.state
        WHERE c.id = (SELECT p.county.id FROM Property p WHERE p.id = :propertyId)
        """)
    Optional<County> findByPropertyId(@Param("propertyId") Long propertyId);
}

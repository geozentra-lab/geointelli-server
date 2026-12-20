package com.geointelli.ai.property.service.repository;

import java.util.Optional;
import java.util.List;
import com.geointelli.ai.property.service.util.CountyNames;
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
     * ST_SimplifyPreserveTopology (tolerance in degrees), always written as a MultiPolygon (a single-part
     * boundary comes out of the simplification as a Polygon), with 5 decimals (about 1 m).
     * <p>
     * The counties holding properties are found once, in {@code with_data}: a per-county {@code EXISTS} on
     * {@code properties} read the whole table for every county without a property (65 s for Florida's 67 counties
     * when every property is in one county; 1.4 s this way).
     */
    @Query(value = """
        WITH with_data AS (SELECT DISTINCT county_id FROM properties WHERE county_id IS NOT NULL)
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
                           'hasData', c.id IN (SELECT county_id FROM with_data),
                           'boundarySource', c.boundary_source,
                           'boundaryVintage', c.boundary_vintage),
                       'geometry', CAST(ST_AsGeoJSON(ST_Multi(ST_SimplifyPreserveTopology(c.boundary, :tolerance)), 5) AS json)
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

    /**
     * The county of this name in this state (code or name, no case), with its state, as imports name it. The exact
     * name (no case) wins; otherwise the name is compared as V59 compares it ({@link CountyNames}: no spaces,
     * punctuation or accents, "Saint" = "St."), so {@code PalmBeach} finds the Census county {@code Palm Beach}
     * instead of an import creating a second county without FIPS code, boundary or crime score (SCRUM-208).
     *
     * @return the county; empty when the state has no county of that name
     */
    default Optional<County> findByCountyAndState(String county, String state) {
        Optional<County> exact = findByExactNameAndState(county, state);
        if (exact.isPresent()) return exact;
        List<CountyNames.Candidate> candidates = findNamesInState(state).stream()
                .map(row -> new CountyNames.Candidate(((Number) row[0]).longValue(), (String) row[1],
                        Boolean.TRUE.equals(row[2])))
                .toList();
        return CountyNames.bestMatch(county, candidates).flatMap(this::findWithStateById);
    }

    /** The county whose name equals {@code county} without case, in this state (code or name, no case). */
    @Query("""
        SELECT c FROM County c JOIN FETCH c.state s
        WHERE LOWER(c.name) = LOWER(:county)
          AND (LOWER(s.code) = LOWER(:state) OR LOWER(s.name) = LOWER(:state))
        """)
    Optional<County> findByExactNameAndState(@Param("county") String county, @Param("state") String state);

    /** Every county of the state (code or name, no case) as {@code [id, name, has a FIPS code]}, for name matching. */
    @Query(value = """
        SELECT c.id, c.name, c.fips_code IS NOT NULL
        FROM counties c JOIN states s ON s.id = c.state_id
        WHERE LOWER(s.code) = LOWER(:state) OR LOWER(s.name) = LOWER(:state)
        """, nativeQuery = true)
    List<Object[]> findNamesInState(@Param("state") String state);

    /** The county with its state. */
    @Query("SELECT c FROM County c JOIN FETCH c.state WHERE c.id = :id")
    Optional<County> findWithStateById(@Param("id") Long id);

    /** ID of the county with this five-digit FIPS code ({@code counties.fips_code}, migration V42). */
    @Query(value = "SELECT id FROM counties WHERE fips_code = :fips", nativeQuery = true)
    Optional<Long> findIdByFipsCode(@Param("fips") String fips);

    /** Five-digit FIPS code of the county; empty when the county is missing or has no code. */
    @Query(value = "SELECT CAST(fips_code AS VARCHAR) FROM counties WHERE id = :id AND fips_code IS NOT NULL",
            nativeQuery = true)
    Optional<String> findFipsCodeById(@Param("id") Long id);

    /** The county of a property, with its state; empty when the property is missing or has no county. */
    @Query("""
        SELECT c FROM County c JOIN FETCH c.state
        WHERE c.id = (SELECT p.county.id FROM Property p WHERE p.id = :propertyId)
        """)
    Optional<County> findByPropertyId(@Param("propertyId") Long propertyId);
}

package com.geointelli.ai.property.service.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.geointelli.ai.property.service.entity.CountySubdivision;

/**
 * Reads the county subdivisions (V68, SCRUM-224). Only <b>towns</b> (no parent subdivision) are used for parcel
 * numbers: a borough or city inside a town does not assess property on its own.
 */
public interface CountySubdivisionRepository extends JpaRepository<CountySubdivision, Long> {

    /** True when the county has towns (Connecticut): its properties must then name their town (SCRUM-226). */
    @Query("""
        SELECT COUNT(s) > 0 FROM CountySubdivision s
        WHERE s.county.id = :countyId AND s.parentSubdivision IS NULL
        """)
    boolean hasTowns(@Param("countyId") Long countyId);

    /** The town of the county with this 10-digit Census code; empty when the code belongs to no town of the county. */
    @Query("""
        SELECT s FROM CountySubdivision s
        WHERE s.county.id = :countyId AND s.parentSubdivision IS NULL AND s.geoid = :geoid
        """)
    Optional<CountySubdivision> findTownByGeoid(@Param("countyId") Long countyId, @Param("geoid") String geoid);

    /**
     * The towns of the county with this name, case ignored. A list, so that a name shared by two towns of the same
     * county is reported instead of guessed.
     */
    @Query("""
        SELECT s FROM CountySubdivision s
        WHERE s.county.id = :countyId AND s.parentSubdivision IS NULL AND LOWER(s.name) = LOWER(:name)
        ORDER BY s.id
        """)
    List<CountySubdivision> findTownsByName(@Param("countyId") Long countyId, @Param("name") String name);
}

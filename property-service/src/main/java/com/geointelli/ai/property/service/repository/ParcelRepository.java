package com.geointelli.ai.property.service.repository;

import java.time.LocalDateTime;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.geointelli.ai.property.service.entity.Parcel;

@Repository
public interface ParcelRepository extends JpaRepository<Parcel,Long>{
    List<Parcel> findByFolioAndProperty_County_Id(String folio, Long countyId);

    /**
     * Up to 500 parcels intersecting the box. With {@code stateId} (SCRUM-208), only parcels whose property is in
     * a county of that state; null means every state.
     */
    @Query(value = """
                    SELECT *
                    FROM parcels p
                    WHERE p.geom && ST_MakeEnvelope(:xmin, :ymin, :xmax, :ymax, 4326)
                    AND ST_Intersects(p.geom, ST_MakeEnvelope(:xmin, :ymin, :xmax, :ymax, 4326))
                    AND (CAST(:stateId AS bigint) IS NULL OR EXISTS (
                        SELECT 1 FROM properties pr JOIN counties c ON c.id = pr.county_id
                        WHERE pr.id = p.property_id AND c.state_id = :stateId))
                    LIMIT 500
                    """, nativeQuery = true)
    List<Parcel> findWithinBoundingBox(@Param("xmin") double xmin,@Param("ymin") double ymin,@Param("xmax") double xmax,@Param("ymax") double ymax,
                                       @Param("stateId") Long stateId);

    @Query("SELECT DISTINCT p.folio FROM Parcel p WHERE p.property.county.id = :countyId")
    List<String> findAllFolios(@Param("countyId") Long countyId);

    // COUNT(*) lets PostgreSQL answer from the partial mapped-parcel index without reading rows.
    @Query(value = "SELECT COUNT(*) FROM parcels WHERE geom IS NOT NULL", nativeQuery = true)
    Long countByGeomIsNotNull();

    @Query("SELECT MAX(p.updatedAt) FROM Parcel p WHERE p.geom IS NOT NULL")
    LocalDateTime findMaxUpdatedAt();

    /**
     * Counties with at least one mapped parcel, by name. The lateral lookup runs only for counties that have
     * properties (SCRUM-214): with every US county loaded (V57) it otherwise read all properties once per empty county.
     * with_properties steps through the county_id index one county at a time instead of reading every property, and
     * LIMIT 1 stops at a county's first mapped parcel; a plain EXISTS is planned as a join over every parcel.
     */
    @Query(value = """
            WITH RECURSIVE with_properties AS (
                (SELECT county_id FROM properties WHERE county_id IS NOT NULL ORDER BY county_id LIMIT 1)
                UNION ALL
                SELECT (SELECT pr.county_id FROM properties pr WHERE pr.county_id > w.county_id
                        ORDER BY pr.county_id LIMIT 1)
                FROM with_properties w WHERE w.county_id IS NOT NULL)
            SELECT DISTINCT c.name FROM counties c
            JOIN with_properties w ON w.county_id = c.id
            CROSS JOIN LATERAL (
                SELECT 1 FROM properties pr JOIN parcels p ON p.property_id = pr.id
                WHERE pr.county_id = c.id AND p.geom IS NOT NULL
                LIMIT 1) mapped
            ORDER BY c.name
            """, nativeQuery = true)
    List<String> findDistinctCountyNames();

    /**
     * Mapped parcels intersecting the box, in fid order, at most {@code limit}. With {@code stateId} (SCRUM-208),
     * only parcels whose property is in a county of that state; null means every state.
     */
    @Query(value = """
                SELECT *
                FROM parcels p
                WHERE p.geom IS NOT NULL
                AND p.geom && ST_MakeEnvelope(:xmin, :ymin, :xmax, :ymax, 4326)
                AND ST_Intersects(p.geom, ST_MakeEnvelope(:xmin, :ymin, :xmax, :ymax, 4326))
                AND (CAST(:stateId AS bigint) IS NULL OR EXISTS (
                    SELECT 1 FROM properties pr JOIN counties c ON c.id = pr.county_id
                    WHERE pr.id = p.property_id AND c.state_id = :stateId))
                ORDER BY p.fid
                LIMIT :limit
                """, nativeQuery = true)
    List<Parcel> findFeaturesWithinBoundingBox(@Param("xmin") double xmin,
                                               @Param("ymin") double ymin,
                                               @Param("xmax") double xmax,
                                               @Param("ymax") double ymax,
                                               @Param("limit") int limit,
                                               @Param("stateId") Long stateId);
}

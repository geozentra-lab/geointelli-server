package com.geointelli.ai.property.service.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import com.geointelli.ai.property.service.entity.Property;

@Repository
public interface PropertyRepository extends JpaRepository<Property, Long>{

    /** Location of a property for the lender collateral analysis (SCRUM-181); empty when no property has this ID. */
    @Query("""
            SELECT p.folio AS folio, a.address AS address, a.city AS city, a.zip AS zip,
                   c.name AS countyName, s.code AS stateCode
            FROM Property p LEFT JOIN p.address a LEFT JOIN p.county c LEFT JOIN c.state s
            WHERE p.id = :id
            """)
    Optional<CollateralLocationView> findCollateralLocation(@Param("id") Long id);

    /** Columns of {@link #findCollateralLocation}; any of them may be null. */
    interface CollateralLocationView {
        String getFolio();
        String getAddress();
        String getCity();
        String getZip();
        String getCountyName();
        String getStateCode();
    }

    /**
     * The property with this folio in the county. Only for counties without towns (Miami-Dade ingestion): where a
     * county has towns (Connecticut) two towns may share a folio, and two matches throw. Lookups that may reach such
     * a county use {@link #findAllByFolioAndCounty_Id} and {@link #findByFolioAndCounty_IdAndCountySubdivision_Id}.
     */
    Optional<Property> findByFolioAndCounty_Id(String folio, Long countyId);

    /**
     * Two-letter code of the state the property lies in, through its county (SCRUM-250).
     *
     * @param id property ID
     * @return the state code, or empty when the property does not exist or has no county
     */
    @Query(value = """
        SELECT s.code FROM properties p
        JOIN counties c ON c.id = p.county_id
        JOIN states s ON s.id = c.state_id
        WHERE p.id = :id
        """, nativeQuery = true)
    Optional<String> findStateCode(@Param("id") Long id);

    /** Every property of the county with this folio, whatever its town: several only where the county has towns. */
    List<Property> findAllByFolioAndCounty_Id(String folio, Long countyId);

    /** The property with this folio in this town of the county (SCRUM-226); unique by uq_properties_county_folio. */
    Optional<Property> findByFolioAndCounty_IdAndCountySubdivision_Id(String folio, Long countyId, Long subdivisionId);

    /**
     * The towns in which this folio exists in the county, by name; one row with null values for the properties that
     * have no town. More than one row means the folio is ambiguous without a town (SCRUM-226).
     */
    @Query("""
            SELECT DISTINCT new com.geointelli.ai.property.service.repository.FolioTown(s.id, s.name)
            FROM Property p LEFT JOIN p.countySubdivision s
            WHERE p.folio = :folio AND p.county.id = :countyId
            ORDER BY s.name, s.id
            """)
    List<FolioTown> findTownsOfFolio(@Param("folio") String folio, @Param("countyId") Long countyId);

    @Query("SELECT p.folio FROM Property p WHERE p.county.id = :countyId")
    List<String> findAllFolios(@Param("countyId") Long countyId);

    @Query("SELECT p.id from Property p")
    List<Long> findAllIds();

    @Query("SELECT p.folio FROM Property p WHERE p.county.id = :countyId AND p.address IS NULL")
    List<String> findFoliosWithoutAddress(@Param("countyId") Long countyId);

    @Query("SELECT p.folio FROM Property p WHERE p.county.id = :countyId AND p.extraFeatures IS EMPTY")
    List<String> findFoliosWithoutExtraFeature(@Param("countyId") Long countyId);

    @Query("SELECT p.folio FROM Property p WHERE p.county.id = :countyId AND p.sales IS EMPTY")
    List<String> findFoliosWithoutSales(@Param("countyId") Long countyId);

    @Query("""
        SELECT a.property
        FROM Address a
        WHERE LOWER(a.address) LIKE LOWER(CONCAT(:address, '%'))
        AND LOWER(a.zip) LIKE LOWER(CONCAT(:zip, '%'))
    """)
    Optional<Property> findByAddress_ZipAndAddress_Address(String zip, String address);

    @Query("SELECT p FROM Property p LEFT JOIN FETCH p.images LEFT JOIN FETCH p.address")
    List<Property> findAllWithImagesAndAddress();

    @Query("SELECT p FROM Property p LEFT JOIN FETCH p.address")
    List<Property> findAllWithAddress();

    @EntityGraph(attributePaths = {"county", "county.state", "address"})
    @Query(value = """
        SELECT p FROM Property p
        WHERE p.parentProperty.id = :parentId
        ORDER BY p.id ASC
        """,
            countQuery = "SELECT COUNT(p) FROM Property p WHERE p.parentProperty.id = :parentId")
    Page<Property> findChildPropertiesByParentId(@Param("parentId") Long parentId, Pageable pageable);

    /**
     * Street address and city named in a contact request, and the property's state through its county, which the
     * chosen realtor must be licensed in; empty when no property has this ID.
     */
    @Query("""
        SELECT a.address AS address, a.city AS city, s.code AS stateCode
        FROM Property p LEFT JOIN p.address a LEFT JOIN p.county c LEFT JOIN c.state s
        WHERE p.id = :id
        """)
    Optional<ContactAddressView> findContactAddress(@Param("id") Long id);

    /**
     * Columns of {@link #findContactAddress}: address and city are null when the property has no address, the state
     * code when it has no county.
     */
    interface ContactAddressView {
        String getAddress();
        String getCity();
        /** Two-letter code of the property's state, e.g. FL; null when the property has no county. */
        String getStateCode();
    }
}

package com.geointelli.ai.property.service.repository;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import com.geointelli.ai.property.service.entity.CrmTransaction;
import com.geointelli.ai.property.service.entity.CrmTransactionStage;
import com.geointelli.ai.property.service.entity.LeadStage;
import jakarta.persistence.LockModeType;

/** Owned deal reads and stage counts; transitions lock only the affected deal. */
public interface CrmTransactionRepository extends JpaRepository<CrmTransaction, Long> {
    Page<CrmTransaction> findByUserId(Long userId, Pageable pageable);
    Page<CrmTransaction> findByUserIdAndStage(Long userId, CrmTransactionStage stage, Pageable pageable);
    Optional<CrmTransaction> findByIdAndUserId(Long id, Long userId);
    boolean existsByClientId(Long clientId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM CrmTransaction t WHERE t.id = :id AND t.userId = :owner")
    Optional<CrmTransaction> findOwnedForUpdate(@Param("id") Long id, @Param("owner") Long owner);

    /** Counts by stage, with the sum and count of sale prices per stage (SCRUM-243), in one query. */
    @Query("SELECT t.stage AS stage, COUNT(t) AS count, SUM(t.salePrice) AS priceSum, COUNT(t.salePrice) AS pricedCount "
        + "FROM CrmTransaction t WHERE t.userId = :owner GROUP BY t.stage")
    List<CrmPipelineCount> pipeline(@Param("owner") Long owner);

    /**
     * The different properties of this user's open deals and open leads (SCRUM-111): deals first, then leads, newest
     * first. A property with several open records appears once, with its newest deal, or its newest lead when it has
     * no open deal. Closed, cancelled, converted and lost records are left out, and so are leads without a property.
     * The open stages are taken from {@link CrmTransactionStage#isOpen()} and {@link LeadStage#isOpen()}, so a stage
     * added to either enum is followed here.
     */
    default List<ActivePropertyRow> findActiveProperties(Long owner) {
        return findActiveProperties(owner,
            Arrays.stream(CrmTransactionStage.values()).filter(CrmTransactionStage::isOpen).map(Enum::name).toList(),
            Arrays.stream(LeadStage.values()).filter(LeadStage::isOpen).map(Enum::name).toList());
    }

    /** {@link #findActiveProperties(Long)} with the open stages given: those of the deals, then those of the leads. */
    @Query(value = """
        WITH active AS (
            SELECT t.property_id, 'DEAL' AS source, t.id AS record_id, t.stage, 1 AS priority
            FROM crm_transactions t
            WHERE t.user_id = :owner AND t.stage IN (:dealStages)
            UNION ALL
            SELECT l.property_id, 'LEAD' AS source, l.id AS record_id, l.stage, 2 AS priority
            FROM crm_leads l
            WHERE l.user_id = :owner AND l.stage IN (:leadStages) AND l.property_id IS NOT NULL
        ), picked AS (
            SELECT DISTINCT ON (property_id) property_id, source, record_id, stage, priority
            FROM active
            ORDER BY property_id, priority, record_id DESC
        )
        SELECT picked.property_id AS "propertyId", picked.source AS "source", picked.record_id AS "recordId",
               picked.stage AS "stage", a.address AS "address", a.city AS "city", a.zip AS "zip",
               c.id AS "countyId", c.name AS "countyName", s.code AS "stateCode",
               CAST(c.fips_code AS VARCHAR) AS "fipsCode"
        FROM picked
        JOIN properties p ON p.id = picked.property_id
        LEFT JOIN counties c ON c.id = p.county_id
        LEFT JOIN states s ON s.id = c.state_id
        LEFT JOIN LATERAL (
            SELECT ad.address, ad.city, ad.zip FROM addresses ad
            WHERE ad.property_id = picked.property_id ORDER BY ad.id LIMIT 1
        ) a ON true
        ORDER BY picked.priority, picked.record_id DESC
        """, nativeQuery = true)
    List<ActivePropertyRow> findActiveProperties(@Param("owner") Long owner,
        @Param("dealStages") Collection<String> dealStages, @Param("leadStages") Collection<String> leadStages);

    /** Projection for {@link #findActiveProperties(Long)}: the property, the record it comes from and its county. */
    interface ActivePropertyRow {
        Long getPropertyId();
        /** DEAL or LEAD. */
        String getSource();
        Long getRecordId();
        String getStage();
        String getAddress();
        String getCity();
        String getZip();
        /** Null when the property has no county, like the county fields below. */
        Long getCountyId();
        String getCountyName();
        String getStateCode();
        /** Five-digit FIPS code, or null when the county has none. */
        String getFipsCode();
    }
}

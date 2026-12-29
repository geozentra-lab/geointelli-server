package com.geointelli.ai.property.service.entity;

import java.math.BigDecimal;
import java.time.Instant;

import org.hibernate.annotations.Immutable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Read-only view of the {@code listings} table (V66) for the listing filters of the property search (SCRUM-123):
 * only the columns those filters read. Listings are written by the import through {@code ListingJdbcRepository}, never
 * through this entity.
 */
@Entity
@Immutable
@Table(name = "listings")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SearchListing {

    @Id
    private Long id;

    /** Code of the listing source, see {@link ListingSource#getCode()}. */
    @Column(name = "source_code", nullable = false, length = 64)
    private String sourceCode;

    /** Empty when the home was never listed at the source: such a record is not a listing. */
    @Column(name = "source_listing_id", nullable = false, length = 40)
    private String sourceListingId;

    /** FOR_SALE, PENDING, SOLD, OFF_MARKET or OTHER ({@link ListingStatus}). */
    @Column(name = "listing_status", nullable = false, length = 16)
    private String listingStatus;

    /** The seller's asking price in USD; null when the source gives none. */
    @Column(name = "asking_price", precision = 14, scale = 2)
    private BigDecimal askingPrice;

    @Column(name = "listed_at")
    private Instant listedAt;

    @Column(name = "source_updated_at")
    private Instant sourceUpdatedAt;
}

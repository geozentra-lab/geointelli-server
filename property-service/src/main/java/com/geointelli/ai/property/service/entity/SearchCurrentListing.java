package com.geointelli.ai.property.service.entity;

import java.math.BigDecimal;

import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.Subselect;
import org.hibernate.annotations.Synchronize;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Read-only view of the current listing of each property, for the listing filters of the property search: the listing
 * {@code GET /api/properties/id/{id}/listings} shows, chosen by the rules of
 * {@code PropertyListingJdbcRepository.findCurrent}. Among the listings of an authorized source linked to the property
 * (link status MATCHED, V70) that are real listings (a record of a home never listed at the source has an empty
 * {@code source_listing_id}, V66): the latest {@code listed_at}, then the latest {@code source_updated_at}, then the
 * highest id; a missing date sorts after every known one.
 *
 * <p>One row per property, found in one pass over the links ({@code DISTINCT ON}) rather than listing by listing.
 * The dates are selected only because H2, which the tests use, requires the sort columns of {@code DISTINCT ON} in
 * the result. Mapped with {@link Subselect}, not a table: Hibernate checks no table for it at startup, so the
 * application starts where V66 or V70 is not applied yet. The search checks those tables before it reads this view.
 */
@Entity
@Immutable
@Subselect("""
    SELECT DISTINCT ON (m.property_id) m.property_id, l.id AS listing_id, l.listing_status, l.asking_price,
           l.listed_at, l.source_updated_at
    FROM listing_property_matches m
    JOIN listings l ON l.id = m.listing_id
    JOIN listing_sources s ON s.code = l.source_code
    WHERE m.status = 'MATCHED' AND s.authorization_status = 'AUTHORIZED' AND l.source_listing_id <> ''
    ORDER BY m.property_id, l.listed_at DESC NULLS LAST, l.source_updated_at DESC NULLS LAST, l.id DESC""")
@Synchronize({ "listing_property_matches", "listings", "listing_sources" })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SearchCurrentListing {

    /** The property: one row per property. */
    @Id
    @Column(name = "property_id")
    private Long propertyId;

    /** The current listing ({@code listings.id}). */
    @Column(name = "listing_id")
    private Long listingId;

    /** FOR_SALE, PENDING, SOLD, OFF_MARKET or OTHER ({@link ListingStatus}). */
    @Column(name = "listing_status")
    private String listingStatus;

    /** The seller's asking price in USD; null when the source gives none. */
    @Column(name = "asking_price", precision = 14, scale = 2)
    private BigDecimal askingPrice;
}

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
 * Read-only view of {@code listing_observations} (V72) for the price-reduction filter of the property search: the
 * asking prices a listing had, in the order they were observed. Written by the import, never through this entity.
 *
 * <p>Mapped with {@link Subselect}, not a table, like {@link SearchCurrentListing}: the application starts where V72
 * is not applied yet, and the search checks the table before the price-reduction filter reads it.
 */
@Entity
@Immutable
@Subselect("SELECT id, listing_id, asking_price FROM listing_observations")
@Synchronize("listing_observations")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SearchListingObservation {

    /** Increases with each observation, so the lowest id of a listing is its first observation. */
    @Id
    private Long id;

    @Column(name = "listing_id", nullable = false)
    private Long listingId;

    /** Asking price after that import, in USD; null when the source gave none. */
    @Column(name = "asking_price", precision = 14, scale = 2)
    private BigDecimal askingPrice;
}

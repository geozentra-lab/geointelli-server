package com.geointelli.ai.property.service.entity;

import java.math.BigDecimal;

import org.hibernate.annotations.Immutable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Read-only view of {@code listing_observations} (V72) for the price-reduction filter of the property search
 * (SCRUM-123): the asking prices a listing had, in the order they were observed. Written by the import, never through
 * this entity.
 */
@Entity
@Immutable
@Table(name = "listing_observations")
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

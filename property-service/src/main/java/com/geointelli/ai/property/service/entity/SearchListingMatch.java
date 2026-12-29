package com.geointelli.ai.property.service.entity;

import org.hibernate.annotations.Immutable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Read-only view of {@code listing_property_matches} (V70) for the listing filters of the property search
 * (SCRUM-123): which property a listing is linked to. Written by the matching job, never through this entity.
 */
@Entity
@Immutable
@Table(name = "listing_property_matches")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SearchListingMatch {

    @Id
    @Column(name = "listing_id")
    private Long listingId;

    /** MATCHED, CONFLICT, AMBIGUOUS, UNMATCHED or UNRESOLVED; only MATCHED links a listing to its property. */
    @Column(nullable = false, length = 16)
    private String status;

    /** The linked property; set only for MATCHED and CONFLICT. */
    @Column(name = "property_id")
    private Long propertyId;
}

package com.geointelli.ai.property.service.entity;

import java.io.Serializable;

import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.Subselect;
import org.hibernate.annotations.Synchronize;

import com.geointelli.ai.property.service.enums.Amenity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Read-only view of {@code property_amenities} (migration V78): one row per property and amenity it has, for the
 * amenity filters of the property search. Filled by {@code AmenityIndexServiceImpl}, never through JPA. Mapped with
 * {@link Subselect}, not a table: Hibernate checks no table for it at startup, so the application starts where V78
 * is not applied yet. The search checks that the index is built before it reads this view.
 */
@Entity
@Immutable
@Subselect("SELECT property_id, amenity FROM property_amenities")
@Synchronize("property_amenities")
@IdClass(PropertyAmenity.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PropertyAmenity {

    /** The property. */
    @Id
    @Column(name = "property_id")
    private Long propertyId;

    /** An amenity it has. */
    @Id
    @Enumerated(EnumType.STRING)
    @Column(name = "amenity")
    private Amenity amenity;

    /** Identifier of a row: the property and the amenity. */
    @Getter
    @EqualsAndHashCode
    @NoArgsConstructor
    public static class Key implements Serializable {
        private Long propertyId;
        private Amenity amenity;
    }
}

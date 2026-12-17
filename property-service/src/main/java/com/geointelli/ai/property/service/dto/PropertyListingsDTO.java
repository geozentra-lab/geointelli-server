package com.geointelli.ai.property.service.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.geointelli.ai.property.service.entity.ListingStatus;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * The listing of one property (SCRUM-121, story SCRUM-51), read from the stored listings (SCRUM-119) linked to the
 * property by the matching of SCRUM-120. No provider is contacted. A value the source does not give is null, never 0.
 *
 * @param propertyId property ID
 * @param status     {@link Status#LISTED} when the property has a linked listing, {@link Status#NO_LISTING} otherwise
 * @param current    the most recent linked listing; null when {@code status} is {@link Status#NO_LISTING}
 */
public record PropertyListingsDTO(Long propertyId, Status status, CurrentListing current) {

    /** Whether the property has a listing. An unknown property is a 404, never one of these. */
    public enum Status {
        /** At least one listing of an authorized source is linked to the property; {@code current} is the latest. */
        LISTED,
        /** The property exists but no listing of an authorized source is linked to it. */
        NO_LISTING
    }

    /**
     * Builds the response of a property without a listing.
     *
     * @param propertyId property ID
     * @return the response with status {@link Status#NO_LISTING}
     */
    public static PropertyListingsDTO noListing(Long propertyId) {
        return new PropertyListingsDTO(propertyId, Status.NO_LISTING, null);
    }

    /**
     * Builds the response of a property with a listing.
     *
     * @param propertyId property ID
     * @param current    the most recent linked listing
     * @return the response with status {@link Status#LISTED}
     */
    public static PropertyListingsDTO listed(Long propertyId, CurrentListing current) {
        return new PropertyListingsDTO(propertyId, Status.LISTED, current);
    }

    /**
     * The most recent listing of the property, as the source last gave it.
     *
     * @param listingId       stored listing ID
     * @param listingStatus   status at the source: FOR_SALE, PENDING, SOLD, OFF_MARKET or OTHER
     * @param askingPrice     price asked by the seller, USD; never the completed-sale price
     * @param hoaFeeMonthly   monthly homeowners association fee, USD
     * @param listedAt        when the home was listed
     * @param statusChangedAt when the status last changed at the source
     * @param source          where the listing comes from
     * @param freshness       how recent the listing is
     */
    public record CurrentListing(
            Long listingId,
            ListingStatus listingStatus,
            BigDecimal askingPrice,
            BigDecimal hoaFeeMonthly,
            @JsonFormat(shape = JsonFormat.Shape.STRING) Instant listedAt,
            @JsonFormat(shape = JsonFormat.Shape.STRING) Instant statusChangedAt,
            Source source,
            Freshness freshness) {
    }

    /**
     * The listing source.
     *
     * @param code source code, for example {@code REALTOR_COM}
     * @param name source name, for example {@code Realtor.com}
     * @param url  page of the listing at the source; null when the source gives none
     */
    public record Source(String code, String name, String url) {
    }

    /**
     * How recent the listing is.
     *
     * @param sourceUpdatedAt when the record last changed at the source
     * @param lastSeenAt      when an import last found the listing at the source
     */
    public record Freshness(
            @JsonFormat(shape = JsonFormat.Shape.STRING) Instant sourceUpdatedAt,
            @JsonFormat(shape = JsonFormat.Shape.STRING) Instant lastSeenAt) {
    }
}

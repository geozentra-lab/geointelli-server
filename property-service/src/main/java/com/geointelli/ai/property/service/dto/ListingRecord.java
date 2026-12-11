package com.geointelli.ai.property.service.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.geointelli.ai.property.service.entity.ListingStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * One listing record of the source after normalization (SCRUM-119), one field per column of the {@code listings}
 * table (migration V66), in the order of docs/listing-source-field-mapping.md. A value the source does not give is
 * null, never 0. The asking price and the last completed sale are separate fields and are never copied into each
 * other. Amounts are in USD with two decimals.
 */
public record ListingRecord(
        // Identifiers
        String sourcePropertyId,
        /* Empty string when the home was never listed at the source. */
        String sourceListingId,
        String mlsNumber,
        String mlsSet,
        String sourcePermalink,
        String sourcePublicRecordId,
        String sourceTaxParcelId,
        // Status
        ListingStatus listingStatus,
        String mlsStatus,
        Boolean flagPending,
        Boolean flagContingent,
        Boolean flagNewConstruction,
        List<String> tags,
        // Asking price
        BigDecimal askingPrice,
        BigDecimal askingPriceMin,
        BigDecimal askingPriceMax,
        /* Kept only when the status is FOR_SALE or PENDING: on a sold record it comes from the sale price. */
        BigDecimal askingPricePerSqft,
        BigDecimal hoaFeeMonthly,
        // Last completed sale
        BigDecimal lastSoldPrice,
        LocalDate lastSoldAt,
        // Timestamps of the source
        @JsonFormat(shape = JsonFormat.Shape.STRING) Instant listedAt,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Instant pendingAt,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Instant statusChangedAt,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Instant sourceUpdatedAt,
        LocalDate taxRecordUpdatedAt,
        // Address and location
        String addressLine,
        String streetNumber,
        String streetDirection,
        String streetName,
        String streetSuffix,
        String unit,
        String city,
        String stateCode,
        String zipCode,
        BigDecimal latitude,
        BigDecimal longitude,
        String countyName,
        String countyFips,
        String neighborhoodName,
        // Home description as listed
        String propertyType,
        Integer bedrooms,
        Integer bathroomsFull,
        Integer bathroomsHalf,
        Integer livingSqft,
        Integer lotSqft,
        Integer yearBuilt,
        Integer stories,
        Integer garageSpaces
) {
}

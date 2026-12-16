package com.geointelli.ai.property.service.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;

/**
 * The stored matching outcome of one listing (SCRUM-120), with the listing's identity and location for review.
 *
 * @param listingId            id in listings
 * @param sourceCode           listing source
 * @param sourcePropertyId     provider property id
 * @param sourceListingId      provider listing id; empty when the home was never listed
 * @param listingStatus        FOR_SALE, PENDING, SOLD, OFF_MARKET or OTHER
 * @param addressLine          listing address as given by the source
 * @param unit                 listing unit
 * @param city                 listing city as given by the source (a postal name, not necessarily the town)
 * @param zipCode              listing ZIP code
 * @param countyFips           listing county or region FIPS
 * @param countyName           name of that county or region in our counties table; null when unknown
 * @param status               MATCHED, CONFLICT, AMBIGUOUS, UNMATCHED or UNRESOLVED
 * @param reason               why it is not (clearly) linked; null when MATCHED
 * @param reasonCategory       REFERENCE_DATA_MISSING, LISTING_DATA_MISSING, NO_PROPERTY_MATCH, AMBIGUOUS_EVIDENCE or
 *                             LINK_CONFLICT; null when MATCHED, or for a stored reason this version does not know
 * @param propertyId           linked property (MATCHED and CONFLICT)
 * @param propertyFolio        folio of the linked property
 * @param townGeoid            Census code of the linked property's assessing town (Connecticut); null elsewhere
 * @param townName             name of that town
 * @param method               ADDRESS_AND_PARCEL or ADDRESS for a link
 * @param candidatePropertyIds the properties the evidence pointed to
 * @param evidence             details of the decision (address and parcel candidates, towns, latest outcome)
 * @param matchedAt            when the link was made
 * @param checkedAt            when the listing was last checked
 */
public record ListingMatchDTO(
        long listingId,
        String sourceCode,
        String sourcePropertyId,
        String sourceListingId,
        String listingStatus,
        String addressLine,
        String unit,
        String city,
        String zipCode,
        String countyFips,
        String countyName,
        String status,
        String reason,
        String reasonCategory,
        Long propertyId,
        String propertyFolio,
        String townGeoid,
        String townName,
        String method,
        List<Long> candidatePropertyIds,
        JsonNode evidence,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Instant matchedAt,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Instant checkedAt) {
}

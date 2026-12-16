package com.geointelli.ai.property.service.service;

import com.geointelli.ai.property.service.dto.ListingMatchCoverageDTO;
import com.geointelli.ai.property.service.dto.ListingMatchPageDTO;
import com.geointelli.ai.property.service.dto.ListingMatchRunResultDTO;

/**
 * Links imported listings (SCRUM-119) to our properties (SCRUM-120, parent SCRUM-50) with verified geography and
 * address/parcel evidence, keeps the listings that cannot be linked for review, and reports the coverage.
 *
 * <p>A listing is linked only when the evidence points to exactly one property; nothing is guessed and no first
 * candidate is chosen. In a town-scoped county (a Connecticut planning region, county_subdivisions V68 and
 * properties.subdivision_id V69) the assessing town is resolved and checked first, from the properties the evidence
 * points to; the provider's city name and the ZIP code never select a town. A folio is never used to choose a
 * property. Repeated runs are safe: one row per listing, and an existing link is never replaced silently.
 */
public interface ListingMatchingService {

    /** Listings checked by a run when no limit is given. */
    int DEFAULT_MAX_LISTINGS = 10_000;
    /** Most listings checked by one run; a larger backlog is checked by running again. */
    int MAX_LISTINGS = 50_000;
    /** Outcomes per page of {@link #findMatches} when no size is given. */
    int DEFAULT_PAGE_SIZE = 50;
    /** Most outcomes per page of {@link #findMatches}. */
    int MAX_PAGE_SIZE = 200;

    /**
     * Checks the listings that need it, by id, and stores one outcome per listing: those never checked and those
     * updated since their last check; with {@code recheckMatched} also the MATCHED ones, and with
     * {@code recheckUnmatched} also the ones not MATCHED (after loading properties, towns or parcels that may resolve
     * them). A link stays when the new evidence agrees; when it disagrees the link is kept and the listing becomes
     * CONFLICT for review. One run at a time in this service instance.
     *
     * <p>Without a recheck, a checked listing is not selected again until it changes, so calling again with the same
     * parameters continues with the next listings, and calls until {@code more} is false check every listing once. A
     * rechecked listing stays selectable: to continue a recheck, pass the {@code lastListingId} of the previous result
     * as {@code afterListingId}.
     *
     * @param sourceCode       listing source code, any letter case; null for every source
     * @param countyFips       5-digit county or region FIPS; null for every county
     * @param recheckMatched   true to check the MATCHED listings again; null for false
     * @param recheckUnmatched true to check the listings not MATCHED again; null for false
     * @param afterListingId   only listings with a larger id, 0 or more; null for 0
     * @param maxListings      most listings to check, 1 to {@link #MAX_LISTINGS}; null for
     *                         {@link #DEFAULT_MAX_LISTINGS}
     * @return the counts of the run, the last listing checked, and whether listings are still waiting
     * @throws IllegalArgumentException when a value is invalid (400)
     * @throws com.geointelli.ai.property.service.exception.ListingSourceNotFoundException unknown source (404)
     * @throws org.springframework.web.server.ResponseStatusException 409 when a migration (V66, V68, V69 or V70) is not
     *                                                                applied, or a run is already going on
     */
    ListingMatchRunResultDTO run(String sourceCode, String countyFips, Boolean recheckMatched, Boolean recheckUnmatched,
                                 Long afterListingId, Integer maxListings);

    /**
     * Stored outcomes for review, most recently checked first, optionally of one status, reason, source, county or
     * property (linked to it, or among the candidates).
     *
     * @param status     MATCHED, CONFLICT, AMBIGUOUS, UNMATCHED or UNRESOLVED, any letter case; null for every status
     * @param reason     a reason such as TOWN_CONFLICT, any letter case; null for every reason
     * @param sourceCode listing source code, any letter case; null for every source
     * @param countyFips 5-digit county or region FIPS; null for every county
     * @param propertyId a property id; null for every property
     * @param page       page number from 0; null for 0
     * @param size       outcomes per page, 1 to {@link #MAX_PAGE_SIZE}; null for {@link #DEFAULT_PAGE_SIZE}
     * @return the page; empty content when nothing matches
     * @throws IllegalArgumentException when a value is invalid (400)
     * @throws com.geointelli.ai.property.service.exception.ListingSourceNotFoundException unknown source (404)
     * @throws org.springframework.web.server.ResponseStatusException 409 when a migration is not applied
     */
    ListingMatchPageDTO findMatches(String status, String reason, String sourceCode, String countyFips,
                                    Long propertyId, Integer page, Integer size);

    /**
     * Match coverage of the imported listings: linked, conflict, ambiguous, unmatched, unresolved and not checked,
     * with the reasons grouped so that missing reference or listing data is told apart from no property match, the
     * links by method, and the same counts per county or region. Zeros and empty lists when there is no listing.
     *
     * @param sourceCode listing source code, any letter case; null for every source
     * @param countyFips 5-digit county or region FIPS; null for every county
     * @return the coverage report
     * @throws IllegalArgumentException when a value is invalid (400)
     * @throws com.geointelli.ai.property.service.exception.ListingSourceNotFoundException unknown source (404)
     * @throws org.springframework.web.server.ResponseStatusException 409 when a migration is not applied
     */
    ListingMatchCoverageDTO coverage(String sourceCode, String countyFips);
}

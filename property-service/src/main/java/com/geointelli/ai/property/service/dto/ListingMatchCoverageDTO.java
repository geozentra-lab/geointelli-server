package com.geointelli.ai.property.service.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * Match coverage of the imported listings (SCRUM-120): how many are linked, waiting for review, or not checked yet.
 * listings = matched + conflict + ambiguous + unmatched + unresolved + notChecked. Percentages are of listings, with
 * one decimal, and null when there is no listing.
 *
 * @param sourceCode       source the report is limited to; null for every source
 * @param countyFips       county or region the report is limited to; null for every county
 * @param listings         imported listings in scope
 * @param matched          linked to one property
 * @param conflict         linked, with newer evidence pointing elsewhere (review)
 * @param ambiguous        several properties or conflicting evidence (review)
 * @param unmatched        no property at the listing's location (review)
 * @param unresolved       county, town or reference data missing (review)
 * @param notChecked       not checked by a matching run yet
 * @param matchedPercent   matched share of listings
 * @param byReasonCategory the outcomes not matched by category: missing reference data, missing listing data, no
 *                         property, ambiguous evidence, link conflict
 * @param byReason         the outcomes not matched by status and reason
 * @param byMethod         the links by method
 * @param byCounty         the same counts per county or region
 */
public record ListingMatchCoverageDTO(
        String sourceCode,
        String countyFips,
        long listings,
        long matched,
        long conflict,
        long ambiguous,
        long unmatched,
        long unresolved,
        long notChecked,
        BigDecimal matchedPercent,
        List<CategoryCount> byReasonCategory,
        List<ReasonCount> byReason,
        List<MethodCount> byMethod,
        List<CountyCoverage> byCounty) {

    /** Outcomes of one reason category. */
    public record CategoryCount(String category, long count) {
    }

    /** Outcomes of one status and reason; category null for a stored reason this version does not know. */
    public record ReasonCount(String status, String reason, String category, long count) {
    }

    /** Links made by one method. */
    public record MethodCount(String method, long count) {
    }

    /**
     * Coverage of one county or region.
     *
     * @param countyFips     listing county FIPS
     * @param countyName     name in our counties table; null when the FIPS is unknown
     * @param countyType     COUNTY, REGION, ...; null when unknown
     * @param listings       listings of the county
     * @param matched        linked
     * @param conflict       linked, conflicting evidence
     * @param ambiguous      ambiguous
     * @param unmatched      no property
     * @param unresolved     reference data missing
     * @param notChecked     not checked yet
     * @param matchedPercent matched share of the county's listings
     */
    public record CountyCoverage(String countyFips, String countyName, String countyType, long listings,
                                 long matched, long conflict, long ambiguous, long unmatched, long unresolved,
                                 long notChecked, BigDecimal matchedPercent) {
    }
}

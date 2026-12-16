package com.geointelli.ai.property.service.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.Instant;
import java.util.List;

/**
 * Result of one matching run (SCRUM-120). checked = matched + conflict + ambiguous + unmatched + unresolved; the
 * counts are the outcomes stored by this run.
 *
 * @param sourceCode     listing source the run was limited to; null for every source
 * @param countyFips     county or region the run was limited to; null for every county
 * @param recheckMatched   whether listings already MATCHED were checked again
 * @param recheckUnmatched whether listings not MATCHED (CONFLICT, AMBIGUOUS, UNMATCHED, UNRESOLVED) were checked again
 * @param afterListingId   the run started after this listing id (0: from the first listing)
 * @param lastListingId    the id of the last listing checked; null when none was. To continue a recheck, pass it as
 *                         afterListingId
 * @param startedAt        when the run started
 * @param finishedAt       when the run ended
 * @param checked          listings checked
 * @param matched          listings linked to one property (newlyMatched of them linked by this run)
 * @param newlyMatched     listings that had no link before this run
 * @param conflict         linked listings whose new evidence points elsewhere; the link is kept for review
 * @param ambiguous        listings with several properties or conflicting evidence
 * @param unmatched        listings with no property at their location
 * @param unresolved       listings without the county, town or reference data needed to decide
 * @param reasonCounts     the not-matched listings of this run by reason, only reasons that occurred
 * @param more             true when the run stopped at its limit and listings are still waiting: run again (with
 *                         afterListingId = lastListingId for a recheck)
 */
public record ListingMatchRunResultDTO(
        String sourceCode,
        String countyFips,
        boolean recheckMatched,
        boolean recheckUnmatched,
        long afterListingId,
        Long lastListingId,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Instant startedAt,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Instant finishedAt,
        int checked,
        int matched,
        int newlyMatched,
        int conflict,
        int ambiguous,
        int unmatched,
        int unresolved,
        List<ReasonCount> reasonCounts,
        boolean more) {

    /** Listings with one reason. */
    public record ReasonCount(String reason, long count) {
    }
}

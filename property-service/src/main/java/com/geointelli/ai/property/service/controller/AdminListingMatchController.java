package com.geointelli.ai.property.service.controller;

import com.geointelli.ai.property.service.dto.ListingMatchCoverageDTO;
import com.geointelli.ai.property.service.dto.ListingMatchPageDTO;
import com.geointelli.ai.property.service.dto.ListingMatchRunResultDTO;
import com.geointelli.ai.property.service.service.ListingMatchingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Matching of imported listings to our properties, the review list and the match coverage (SCRUM-120).
 * {@code /api/admin/**} requires the admin role: no token 401, other roles 403. The listings and properties are
 * shared reference data, not records owned by a user, so there is no per-user ownership rule.
 */
@RestController
@RequestMapping("/api/admin/listings")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Admin listing matching", description = "Link imported listings to our properties with the county, "
        + "the town (Connecticut) and address/parcel evidence; keep the others for review; report the coverage. "
        + "Admin role required.")
public class AdminListingMatchController {

    private final ListingMatchingService service;

    /**
     * Runs the matching of the listings that need it.
     *
     * @return 200 with the counts of the run
     */
    @PostMapping("/matching/run")
    @Operation(summary = "Match listings to properties", description = "Checks, by listing id, the listings never "
            + "checked or updated since their last check; with recheckMatched=true also the MATCHED ones, with "
            + "recheckUnmatched=true also the ones not MATCHED (after loading properties, towns or parcels). A listing "
            + "is linked only when the evidence points to exactly one property; in a Connecticut planning region the "
            + "assessing town is resolved first. An existing link is never replaced: when new evidence disagrees the "
            + "listing becomes CONFLICT. Safe to repeat. Without a recheck, call again with the same parameters "
            + "until more=false: every listing is then checked once. With a recheck, pass lastListingId as "
            + "afterListingId on the next call until more=false.")
    @ApiResponse(responseCode = "200", description = "Run done; see the counts")
    @ApiResponse(responseCode = "400", description = "countyFips not 5 digits, afterListingId negative, or "
            + "maxListings out of range")
    @ApiResponse(responseCode = "401", description = "No token")
    @ApiResponse(responseCode = "403", description = "Not an admin")
    @ApiResponse(responseCode = "404", description = "Unknown source code")
    @ApiResponse(responseCode = "409", description = "Migration V66, V68, V69 or V70 not applied, or a run is "
            + "already going on")
    public ListingMatchRunResultDTO run(
            @Parameter(description = "Only this listing source", example = "REALTOR_COM")
            @RequestParam(required = false) String sourceCode,
            @Parameter(description = "Only this county or planning region (5-digit FIPS)", example = "12086")
            @RequestParam(required = false) String countyFips,
            @Parameter(description = "Check the MATCHED listings again too", example = "false")
            @RequestParam(required = false) Boolean recheckMatched,
            @Parameter(description = "Check the listings not MATCHED (CONFLICT, AMBIGUOUS, UNMATCHED, UNRESOLVED) "
                    + "again too", example = "false")
            @RequestParam(required = false) Boolean recheckUnmatched,
            @Parameter(description = "Only listings with a larger id: the lastListingId of the previous call, to "
                    + "continue a recheck; 0 by default", example = "0")
            @RequestParam(required = false) Long afterListingId,
            @Parameter(description = "Most listings to check, 1 to " + ListingMatchingService.MAX_LISTINGS,
                    example = "10000")
            @RequestParam(required = false) Integer maxListings) {
        return service.run(sourceCode, countyFips, recheckMatched, recheckUnmatched, afterListingId, maxListings);
    }

    /**
     * Stored outcomes, for review.
     *
     * @return 200 with one page of outcomes
     */
    @GetMapping("/matches")
    @Operation(summary = "Read matching outcomes", description = "Most recently checked first. Filter by status "
            + "(AMBIGUOUS, UNMATCHED, UNRESOLVED and CONFLICT are the review queue), reason, source, county or "
            + "property (linked to it, or among the candidates).")
    @ApiResponse(responseCode = "200", description = "One page; empty content when nothing matches")
    @ApiResponse(responseCode = "400", description = "Unknown status or reason, countyFips not 5 digits, "
            + "propertyId not positive, page or size out of range")
    @ApiResponse(responseCode = "401", description = "No token")
    @ApiResponse(responseCode = "403", description = "Not an admin")
    @ApiResponse(responseCode = "404", description = "Unknown source code")
    @ApiResponse(responseCode = "409", description = "A migration is not applied")
    public ListingMatchPageDTO matches(
            @Parameter(description = "MATCHED, CONFLICT, AMBIGUOUS, UNMATCHED or UNRESOLVED", example = "AMBIGUOUS")
            @RequestParam(required = false) String status,
            @Parameter(description = "A reason, for example TOWN_CONFLICT", example = "TOWN_CONFLICT")
            @RequestParam(required = false) String reason,
            @Parameter(description = "Listing source", example = "REALTOR_COM")
            @RequestParam(required = false) String sourceCode,
            @Parameter(description = "County or planning region (5-digit FIPS)", example = "09110")
            @RequestParam(required = false) String countyFips,
            @Parameter(description = "A property id", example = "501")
            @RequestParam(required = false) Long propertyId,
            @Parameter(description = "Page number from 0", example = "0")
            @RequestParam(required = false) Integer page,
            @Parameter(description = "Outcomes per page, 1 to " + ListingMatchingService.MAX_PAGE_SIZE,
                    example = "50")
            @RequestParam(required = false) Integer size) {
        return service.findMatches(status, reason, sourceCode, countyFips, propertyId, page, size);
    }

    /**
     * Match coverage.
     *
     * @return 200 with the coverage report
     */
    @GetMapping("/match-coverage")
    @Operation(summary = "Report the match coverage", description = "Listings matched, in conflict, ambiguous, "
            + "unmatched, unresolved and not checked, with the reasons grouped (missing reference data, missing "
            + "listing data, no property, ambiguous evidence, link conflict), the links by method, and per county or "
            + "region. Zeros when there is no listing.")
    @ApiResponse(responseCode = "200", description = "Coverage report")
    @ApiResponse(responseCode = "400", description = "countyFips not 5 digits")
    @ApiResponse(responseCode = "401", description = "No token")
    @ApiResponse(responseCode = "403", description = "Not an admin")
    @ApiResponse(responseCode = "404", description = "Unknown source code")
    @ApiResponse(responseCode = "409", description = "A migration is not applied")
    public ListingMatchCoverageDTO coverage(
            @Parameter(description = "Listing source", example = "REALTOR_COM")
            @RequestParam(required = false) String sourceCode,
            @Parameter(description = "County or planning region (5-digit FIPS)", example = "09110")
            @RequestParam(required = false) String countyFips) {
        return service.coverage(sourceCode, countyFips);
    }
}

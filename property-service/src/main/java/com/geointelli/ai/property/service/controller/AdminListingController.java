package com.geointelli.ai.property.service.controller;

import com.geointelli.ai.property.service.dto.ListingDTO;
import com.geointelli.ai.property.service.dto.ListingImportRequest;
import com.geointelli.ai.property.service.dto.ListingImportResultDTO;
import com.geointelli.ai.property.service.service.ListingImportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.List;

/**
 * Import of listing records from an authorized source, and read-back of the stored listings (SCRUM-119).
 * {@code /api/admin/**} requires the admin role: no token 401, other roles 403.
 */
@RestController
@RequestMapping("/api/admin/listings")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Admin listings", description = "Import listing records of an AUTHORIZED source (SCRUM-118) and read "
        + "them back. Asking price and last completed sale are separate fields. Admin role required.")
public class AdminListingController {

    private final ListingImportService service;

    /**
     * Imports one collector file.
     *
     * @param request source code, file name, collection time and raw records
     * @return 200 with the counts and the first rejected records
     */
    @PostMapping("/import")
    @Operation(summary = "Import listing records", description = "Raw records of the source, one JSON object per "
            + "home, as saved by the collector. A listing is found again by source, property_id and listing_id: a "
            + "re-import updates it, an identical record changes nothing, a record older at the source is not written, "
            + "a relisting is a new row. A record that cannot be stored is rejected with its reason; the others are "
            + "still imported. At most " + ListingImportService.MAX_RECORDS + " records.")
    @ApiResponse(responseCode = "200", description = "Imported; see the counts and rejections")
    @ApiResponse(responseCode = "400", description = "Missing source, collectedAt or records; collectedAt in the "
            + "future; too many records; unreadable body")
    @ApiResponse(responseCode = "401", description = "No token")
    @ApiResponse(responseCode = "403", description = "Not an admin")
    @ApiResponse(responseCode = "404", description = "Unknown source code")
    @ApiResponse(responseCode = "409", description = "Source not AUTHORIZED, migration V63 not applied, or an "
            + "import of the same source is running")
    public ListingImportResultDTO importListings(@RequestBody ListingImportRequest request, Principal principal) {
        return service.importListings(request, principal == null ? null : principal.getName());
    }

    /**
     * Stored listings of one source, by source property id and/or ZIP code.
     */
    @GetMapping
    @Operation(summary = "Read stored listings", description = "By provider property_id (every listing of the "
            + "home, most recent first) and/or ZIP code. At least one of them is required.")
    @ApiResponse(responseCode = "200", description = "Listings; empty list when none")
    @ApiResponse(responseCode = "400", description = "No filter, ZIP code not 5 digits, or limit out of range")
    @ApiResponse(responseCode = "401", description = "No token")
    @ApiResponse(responseCode = "403", description = "Not an admin")
    @ApiResponse(responseCode = "404", description = "Unknown source code")
    @ApiResponse(responseCode = "409", description = "Migration V63 not applied")
    public List<ListingDTO> find(
            @Parameter(description = "Listing source code", example = "REALTOR_COM")
            @RequestParam(defaultValue = "REALTOR_COM") String sourceCode,
            @Parameter(description = "Provider property_id", example = "9876543210")
            @RequestParam(required = false) String sourcePropertyId,
            @Parameter(description = "5-digit ZIP code", example = "33136")
            @RequestParam(required = false) String zipCode,
            @Parameter(description = "Most rows, 1 to " + ListingImportService.MAX_LISTINGS, example = "50")
            @RequestParam(required = false) Integer limit) {
        return service.find(sourceCode, sourcePropertyId, zipCode, limit);
    }
}

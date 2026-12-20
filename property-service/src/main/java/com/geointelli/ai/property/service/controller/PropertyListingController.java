package com.geointelli.ai.property.service.controller;

import com.geointelli.ai.property.service.dto.PropertyListingsDTO;
import com.geointelli.ai.property.service.service.PropertyListingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * Listing of a property (SCRUM-121, story SCRUM-51). Any signed-in user may read it (no token: 401); it is not one of
 * the guest reads of SCRUM-212, because the listing source's licence covers listing facts for our users only.
 * Property data is shared, so no ownership applies.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Property listings", description = "Current listing of a property, read from the stored listings. "
        + "Invalid ID 400; unknown property 404; property without a listing 200 NO_LISTING.")
public class PropertyListingController {

    private final PropertyListingService propertyListingService;

    /**
     * Returns the current listing of one property.
     *
     * @param id property ID
     * @return 200 with LISTED and the current listing, or NO_LISTING; 400 if the ID is invalid; 404 if the property
     *         does not exist; 503 if listing data is not installed on this server
     */
    @GetMapping("/api/properties/id/{id}/listings")
    @Operation(summary = "Current listing of a property", description = "Reads the listings imported from an "
            + "authorized source and linked to the property (link status MATCHED); no provider is contacted. A record "
            + "of a home that was never listed at the source is not a listing. current is the most recent listing: "
            + "latest listedAt, then latest source change, then highest listing id. listingStatus says whether it is "
            + "FOR_SALE, PENDING, SOLD, OFF_MARKET or OTHER. askingPrice is the seller's price, never a completed "
            + "sale. source.url is the absolute URL of the listing page at the source. freshness.sourceUpdatedAt is "
            + "the last change at the source and freshness.lastSeenAt the last import that found the listing. A value "
            + "the source does not give is null.")
    @ApiResponse(responseCode = "200", description = "LISTED with current, or NO_LISTING with current null")
    @ApiResponse(responseCode = "400", description = "ID not a positive number")
    @ApiResponse(responseCode = "401", description = "No valid bearer token")
    @ApiResponse(responseCode = "404", description = "Property not found")
    @ApiResponse(responseCode = "503", description = "Listing data is not installed on this server")
    public PropertyListingsDTO listings(@Parameter(description = "Property ID", example = "1201") @PathVariable Long id) {
        return propertyListingService.getListings(id);
    }
}

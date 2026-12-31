package com.geointelli.ai.property.service.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.geointelli.ai.property.service.dto.AmenityIndexStatusDTO;
import com.geointelli.ai.property.service.service.AmenityIndexService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

/**
 * Rebuild of the amenity index the property search filters by (hasPool, hasSpa, hasGarage, hasFireplace, hasDock;
 * migration V78). {@code /api/admin/**} requires the admin role.
 */
@RestController
@RequestMapping("/api/admin/amenity-index")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Admin amenity index", description = "Rebuild the amenity index read by the amenity filters of "
        + "GET /api/properties/search, and follow the rebuild. Admin role required.")
public class AdminAmenityIndexController {

    static final String ALREADY_RUNNING = "An amenity index rebuild is already running on this server";
    static final String TABLES_MISSING = "Migration V78 (property_amenities, county_amenity_coverage) is not applied";

    private final AmenityIndexService service;

    /**
     * Starts a rebuild in the background and returns at once.
     *
     * @return 202 with the status; 409 when a rebuild is already running or V78 is not applied
     */
    @PostMapping("/refresh")
    @Operation(summary = "Rebuild the amenity index", description = "Reads every extra feature again (latest roll "
            + "year of each property, rules of the Amenity filters) and replaces both tables in one transaction; "
            + "searches use the previous rows until it ends. Takes about 5 minutes on RDS, so it runs in the "
            + "background: follow it with GET /api/admin/amenity-index/status. Run it after importing or updating a "
            + "county's extra features. The index is also filled two minutes after the server starts while it is "
            + "empty.")
    @ApiResponse(responseCode = "202", description = "Rebuild started; the status shows running=true")
    @ApiResponse(responseCode = "401", description = "No token")
    @ApiResponse(responseCode = "403", description = "Not an admin")
    @ApiResponse(responseCode = "409", description = "A rebuild is already running on this server, or migration V78 "
            + "is not applied")
    public ResponseEntity<AmenityIndexStatusDTO> refresh() {
        switch (service.startRefresh()) {
            case ALREADY_RUNNING -> throw new ResponseStatusException(HttpStatus.CONFLICT, ALREADY_RUNNING);
            case TABLES_MISSING -> throw new ResponseStatusException(HttpStatus.CONFLICT, TABLES_MISSING);
            case STARTED -> { }
        }
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(AmenityIndexStatusDTO.from(service.status()));
    }

    /**
     * The rebuilds on the server that answers.
     *
     * @return 200 with the status
     */
    @GetMapping("/status")
    @Operation(summary = "Amenity index rebuild status", description = "Whether a rebuild is running, and how the "
            + "last one ended (SUCCESS, SKIPPED or FAILED with its error) with the properties written per amenity. "
            + "Each server keeps its own status since it started: behind several servers, ask until the one that "
            + "ran the rebuild answers.")
    @ApiResponse(responseCode = "200", description = "The status")
    @ApiResponse(responseCode = "401", description = "No token")
    @ApiResponse(responseCode = "403", description = "Not an admin")
    public AmenityIndexStatusDTO status() {
        return AmenityIndexStatusDTO.from(service.status());
    }
}

package com.geointelli.ai.property.service.controller;

import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.WebRequest;
import com.geointelli.ai.property.service.dto.CountyLocationDTO;
import com.geointelli.ai.property.service.dto.BoundariesGeoJsonDTO;
import com.geointelli.ai.property.service.dto.StateDTO;
import com.geointelli.ai.property.service.service.LocationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import lombok.RequiredArgsConstructor;

/** Supplies state and county options for user preference forms, and state boundaries for maps (SCRUM-208). */
@RestController
@RequestMapping("/api/locations")
@RequiredArgsConstructor
public class LocationController {
    private final LocationService locationService;

    /**
     * Lists every supported state, sorted by name.
     *
     * @return the states as {@code id}, {@code code} and {@code name}; empty when none are registered
     */
    @GetMapping("/states")
    public List<StateDTO> getStates() { return locationService.getStates(); }

    /**
     * Lists the counties of one supported state, sorted by name.
     *
     * @param stateId id of the state returned by {@link #getStates()}; required
     * @return the counties of that state; empty when the state has none
     * @throws org.springframework.web.server.ResponseStatusException 404 when the state does not exist
     */
    @GetMapping("/counties")
    public List<CountyLocationDTO> getCounties(@RequestParam Long stateId) {
        return locationService.getCounties(stateId);
    }

    /**
     * Every state's boundary as one GeoJSON FeatureCollection (SCRUM-208), for drawing states on a map. Each feature
     * has the state's {@code code}, {@code name}, {@code fips}, {@code hasData}, {@code boundarySource} and
     * {@code boundaryVintage}; geometries are simplified for display. The answer carries an ETag and may be kept by
     * the browser for an hour; a request whose {@code If-None-Match} matches the ETag gets {@code 304} without body.
     *
     * @param request the current request, used to compare its {@code If-None-Match} with the ETag
     * @return 200 with the FeatureCollection, or 304 when the caller already has this version
     */
    @GetMapping("/states/boundaries")
    @Operation(summary = "State boundaries (GeoJSON)", description = "One feature per state that has a boundary, "
            + "sorted by code: properties code, name, fips, hasData (at least one property), boundarySource, "
            + "boundaryVintage; geometry is a MultiPolygon in WGS 84, simplified for display. Cached for an hour "
            + "(Cache-Control) with an ETag; send If-None-Match to get 304 when nothing changed.")
    @ApiResponse(responseCode = "200", description = "The FeatureCollection")
    @ApiResponse(responseCode = "304", description = "Not modified: the If-None-Match ETag is still current")
    @ApiResponse(responseCode = "401", description = "No or invalid token")
    public ResponseEntity<String> getStateBoundaries(WebRequest request) {
        return geoJson(request, locationService.getStateBoundaries());
    }

    /**
     * The county boundaries of one state as one GeoJSON FeatureCollection (SCRUM-208), for drawing counties on a
     * map. Each feature has the county's {@code id}, {@code name}, {@code fips}, {@code state}, {@code hasData},
     * {@code boundarySource} and {@code boundaryVintage}. Cached by the browser and answered {@code 304} like the
     * state boundaries.
     *
     * @param state two-letter state code (any case) or state name; required
     * @param request the current request, used to compare its {@code If-None-Match} with the ETag
     * @return 200 with the FeatureCollection, or 304 when the caller already has this version
     * @throws IllegalArgumentException (answered 400) when the state is blank or unknown
     */
    @GetMapping("/counties/boundaries")
    @Operation(summary = "County boundaries of one state (GeoJSON)", description = "One feature per county of the "
            + "state that has a boundary, sorted by name: properties id (the countyId used by other endpoints), name, "
            + "fips, state, hasData (at least one property), boundarySource, boundaryVintage; geometry is a "
            + "MultiPolygon in WGS 84. Cached for an hour with an ETag; send If-None-Match to get 304.")
    @ApiResponse(responseCode = "200", description = "The FeatureCollection; empty when the state has no county boundary")
    @ApiResponse(responseCode = "304", description = "Not modified: the If-None-Match ETag is still current")
    @ApiResponse(responseCode = "400", description = "state missing, blank or unknown")
    @ApiResponse(responseCode = "401", description = "No or invalid token")
    public ResponseEntity<String> getCountyBoundaries(@RequestParam String state, WebRequest request) {
        return geoJson(request, locationService.getCountyBoundaries(state));
    }

    /** 304 when the browser's copy is current; otherwise 200 with the GeoJSON, its ETag and the cache period. */
    private static ResponseEntity<String> geoJson(WebRequest request, BoundariesGeoJsonDTO boundaries) {
        // sets 304 and the ETag header on the response when the browser's copy is current
        if (request.checkNotModified(boundaries.etag())) {
            return null;
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(LocationService.BOUNDARIES_CACHE).cachePrivate())
                .eTag(boundaries.etag())
                .contentType(GEO_JSON)
                .body(boundaries.geoJson());
    }

    /** RFC 7946 media type of GeoJSON. */
    private static final MediaType GEO_JSON = MediaType.parseMediaType("application/geo+json");
}

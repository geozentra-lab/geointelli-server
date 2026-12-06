package com.geointelli.ai.property.service.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.geointelli.ai.property.service.dto.MapHeatmapDTO;
import com.geointelli.ai.property.service.service.MapHeatmapService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

/**
 * The ZIP heatmap of the map (SCRUM-215). Any signed-in caller can read it: the values describe markets, not a
 * user's data, so there is no ownership check.
 */
@RestController
@RequestMapping("/api/map")
@RequiredArgsConstructor
@Tag(name = "Map heatmap", description = "Every ZIP area of a county with the values of the map's heatmap views, "
        + "from the imported market and rent evidence. Invalid input 400, no token 401.")
public class MapHeatmapController {

    private final MapHeatmapService service;

    /**
     * Every ZIP area of the county with its six heatmap values.
     *
     * @param county five-digit county FIPS code
     * @param source listing provider to use; the one covering the most ZIPs when omitted
     * @return 200 with the ZIP areas and their values; no features and a message when no ZIP area is loaded
     */
    @GetMapping("/heatmap")
    @Operation(summary = "ZIP heatmap of a county", description = "One feature per ZIP area of the county (Census "
            + "ZCTA, by ZIP code) with its outline simplified for display, a label point inside it and six values: "
            + "price (median asking price), pricePerSqft, activeListings and priceChange12m (against the same month "
            + "one year earlier) from the ZIP's newest calendar month of listing evidence; rent (median rent per "
            + "month of the newest calendar month, all sizes) and grossYield (rent x 12 / price x 100). One listing "
            + "provider and one rent provider serve the whole answer, so the ZIPs compare. Each value has its unit, "
            + "period, source and a status: AVAILABLE, INSUFFICIENT_DATA (a price for which the provider reports "
            + "fewer than 10 active listings, a rent behind fewer than 10 reported listings, leases or survey units, "
            + "or a yield whose rent and price months are more than 12 months apart) or NO_DATA with the reason, "
            + "never 0. legend gives the smallest and largest available value of each metric.")
    @ApiResponse(responseCode = "200", description = "The ZIP areas and their values; no features and a message "
            + "when no ZIP area is loaded for the county")
    @ApiResponse(responseCode = "400", description = "county missing, not five digits or unknown")
    @ApiResponse(responseCode = "401", description = "No or invalid token")
    public MapHeatmapDTO getHeatmap(
            @Parameter(description = "Five-digit county FIPS code", example = "12086") @RequestParam String county,
            @Parameter(description = "Listing provider code, e.g. REALTOR_COM_RESEARCH")
            @RequestParam(required = false) String source) {
        return service.getHeatmap(county, source);
    }
}

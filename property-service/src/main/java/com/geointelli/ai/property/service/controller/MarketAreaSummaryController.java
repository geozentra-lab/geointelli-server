package com.geointelli.ai.property.service.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.geointelli.ai.property.service.dto.MarketAreaSummaryDTO;
import com.geointelli.ai.property.service.entity.MarketGeographyLevel;
import com.geointelli.ai.property.service.service.MarketAreaSummaryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

/**
 * Area summary behind the map's analytics panel (SCRUM-217). Any signed-in caller can read it: the figures describe
 * an area, not a user's data, so there is no ownership check.
 */
@RestController
@RequestMapping("/api/market-statistics")
@RequiredArgsConstructor
@Tag(name = "Market statistics")
public class MarketAreaSummaryController {
    private final MarketAreaSummaryService service;

    /**
     * Rent, gross yield, liquidity and asking-price trend of one area.
     *
     * @param level STATE, COUNTY or ZIP
     * @param code two-letter state, five-digit county FIPS or five-digit ZIP
     * @param source market evidence provider to use; the one with the most months when omitted
     * @param rentSource rent evidence provider to use; the one with the most months when omitted
     * @return 200 with the indicators; NO_DATA indicators when nothing is imported for the area
     */
    @GetMapping("/area-summary")
    @Operation(summary = "Area summary for the map's analytics panel", description = "Rental: median rent of the "
            + "newest month (actual, monthly, all home sizes), its change over one year and the estimated gross "
            + "yield (rent x 12 / median asking price, both listed in inputs, at most 12 months apart). Liquidity: "
            + "the inventory-demand indicators median days on market, months of supply, absorption rate and "
            + "price-reduced share, unchanged. Price trend: median asking price, its change over one and three years, "
            + "and its volatility (sample standard deviation of the month-over-month changes) over 12 and 36 months. "
            + "Each indicator gives its definition, unit, period, value and status (AVAILABLE, INSUFFICIENT_DATA or "
            + "NO_DATA with a reason); missing figures are never zero. Investment grade, appreciation probability, "
            + "0-100 scores, occupancy and cash-on-cash return are listed in omittedMeasures with the reason.")
    @ApiResponse(responseCode = "200", description = "The indicators")
    @ApiResponse(responseCode = "400", description = "Unknown level, or a code that does not fit the level")
    @ApiResponse(responseCode = "401", description = "No or invalid token")
    public ResponseEntity<MarketAreaSummaryDTO> getAreaSummary(
            @Parameter(description = "STATE, COUNTY or ZIP") @RequestParam MarketGeographyLevel level,
            @Parameter(description = "FL, 12086 or 33139") @RequestParam String code,
            @Parameter(description = "Market evidence provider code, e.g. REALTOR_COM_RESEARCH")
            @RequestParam(required = false) String source,
            @Parameter(description = "Rent evidence provider code, e.g. ZILLOW_ZORI")
            @RequestParam(required = false) String rentSource) {
        return ResponseEntity.ok(service.getAreaSummary(level, code, source, rentSource));
    }
}

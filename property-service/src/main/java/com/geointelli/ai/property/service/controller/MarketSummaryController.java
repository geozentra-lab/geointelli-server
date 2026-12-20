package com.geointelli.ai.property.service.controller;

import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.geointelli.ai.property.service.dto.MarketSummaryDTO;
import com.geointelli.ai.property.service.service.MarketSummaryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

/**
 * Market summary (SCRUM-136): the price, inventory and demand sections of one market in one call. Any signed-in
 * caller may read it, as for GET /api/market-statistics/prices: a market describes no user and no property, so there
 * is no ownership check.
 */
@RestController
@RequestMapping("/api/markets")
@RequiredArgsConstructor
@Tag(name = "Markets", description = "Summary of one state, county or ZIP: prices, rents, inventory and demand, with "
        + "the status, freshness and coverage of each section. Invalid input 400, no token 401.")
public class MarketSummaryController {

    private final MarketSummaryService summaryService;

    /**
     * Summary of one market.
     *
     * @param marketId level and code joined by a hyphen: STATE-FL, COUNTY-12086 or ZIP-33139
     * @param from first day of the period; with {@code to}, or neither for the last 12 months with data
     * @param to last day of the period
     * @param source market evidence provider for sales, listings, inventory and demand; the default choice when
     *               omitted
     * @param rentSource rent evidence provider for both rent sections; the best observation when omitted
     * @return 200 with the summary; sections are NO_DATA or INSUFFICIENT_DATA when the evidence is missing or thin
     */
    @GetMapping("/{marketId}/summary")
    @Operation(summary = "Market summary", description = "Puts together GET /api/market-statistics/prices "
            + "(SCRUM-134) and GET /api/market-statistics/inventory-demand (SCRUM-135), unchanged, under prices and "
            + "inventoryDemand, and adds sections: one line per section (SALES, LISTINGS, ASKING_RENTS, "
            + "ACHIEVED_RENTS, INVENTORY, DEMAND) with its status and reason, its freshness (sourceReleaseDate, "
            + "latestDataDate) and its coverage (period, monthsWithData of monthsInPeriod, or availableIndicators of "
            + "totalIndicators). status is COMPLETE when every section is AVAILABLE, PARTIAL when some can be shown, "
            + "INSUFFICIENT_DATA when evidence exists but no section reaches its minimum, NO_DATA when nothing was "
            + "imported. Recorded sales and listing prices stay separate; a missing figure is never zero.")
    @ApiResponse(responseCode = "200", description = "The summary, possibly PARTIAL or NO_DATA")
    @ApiResponse(responseCode = "400", description = "marketId missing or not LEVEL-CODE, code not fitting the "
            + "level, only one of from and to, or from after to")
    @ApiResponse(responseCode = "401", description = "No or invalid token")
    public ResponseEntity<MarketSummaryDTO> getSummary(
            @Parameter(description = "STATE-FL, COUNTY-12086 or ZIP-33139") @PathVariable String marketId,
            @Parameter(description = "yyyy-MM-dd") @RequestParam(required = false)
                    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @Parameter(description = "yyyy-MM-dd") @RequestParam(required = false)
                    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @Parameter(description = "Provider code, for example REALTOR_COM_RESEARCH") @RequestParam(required = false)
                    String source,
            @Parameter(description = "Rent provider code, for example US_CENSUS_ACS") @RequestParam(required = false)
                    String rentSource) {
        return ResponseEntity.ok(summaryService.getSummary(marketId, from, to, source, rentSource));
    }
}

package com.geointelli.ai.property.service.controller;

import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.geointelli.ai.property.service.dto.MarketInventoryDemandDTO;
import com.geointelli.ai.property.service.entity.MarketGeographyLevel;
import com.geointelli.ai.property.service.service.MarketInventoryDemandService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

/**
 * Inventory and demand sections of a market summary (SCRUM-135). Any signed-in caller can read them: the figures
 * describe a market, not a user's data, so there is no ownership check.
 */
@RestController
@RequestMapping("/api/market-statistics")
@RequiredArgsConstructor
@Tag(name = "Market statistics", description = "Market summary sections computed from the imported market "
        + "evidence: inventory and demand indicators by state, county or ZIP. Invalid input 400, no token 401.")
public class MarketInventoryDemandController {
    private final MarketInventoryDemandService service;

    /**
     * Inventory and demand indicators of one market.
     *
     * @param level STATE, COUNTY or ZIP
     * @param code two-letter state, five-digit county FIPS or five-digit ZIP
     * @param from first day of the period; with {@code to}, or neither for the last 12 months with data
     * @param to last day of the period
     * @param source market evidence provider to use; the one with the most months when omitted
     * @return 200 with the indicators; NO_DATA indicators when nothing is imported for the market
     */
    @GetMapping("/inventory-demand")
    @Operation(summary = "Inventory and demand indicators of a market", description = "Inventory: active listings "
            + "(newest month and monthly average), new listings, median days on market, price-reduced share, months "
            + "of supply. Demand: recorded sales (newest month, period total, change over one year), absorption rate "
            + "and, for a county, population change, net migration and employment change. Each indicator gives its "
            + "definition, unit, period, value and status (AVAILABLE, INSUFFICIENT_DATA or NO_DATA with a reason). "
            + "Missing listings are NO_DATA, never zero. Demand measures without a source are listed in "
            + "omittedMeasures with the reason. Without from and to, the last 12 months with data are used.")
    @ApiResponse(responseCode = "200", description = "The indicators")
    @ApiResponse(responseCode = "400", description = "Unknown level, code that does not fit the level, only one of "
            + "from and to, or to before from")
    @ApiResponse(responseCode = "401", description = "No or invalid token")
    public ResponseEntity<MarketInventoryDemandDTO> getInventoryDemand(
            @Parameter(description = "STATE, COUNTY or ZIP") @RequestParam MarketGeographyLevel level,
            @Parameter(description = "FL, 12086 or 33139") @RequestParam String code,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @Parameter(description = "Provider code, e.g. REALTOR_COM_RESEARCH") @RequestParam(required = false)
            String source) {
        return ResponseEntity.ok(service.getInventoryDemand(level, code, from, to, source));
    }
}

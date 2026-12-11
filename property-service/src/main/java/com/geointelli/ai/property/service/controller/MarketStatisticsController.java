package com.geointelli.ai.property.service.controller;

import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.geointelli.ai.property.service.dto.MarketPriceStatisticsDTO;
import com.geointelli.ai.property.service.entity.MarketGeographyLevel;
import com.geointelli.ai.property.service.service.MarketPriceStatisticsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

/**
 * Market statistics (SCRUM-134), computed from the market evidence of SCRUM-131 and the rent evidence of
 * SCRUM-132. Any authenticated caller may
 * read them: they describe a market (a state, a county or a ZIP code), never a user or a property, so there is
 * no ownership check.
 */
@RestController
@RequestMapping("/api/market-statistics")
@RequiredArgsConstructor
@Tag(name = "Market statistics", description = "Price section of a market summary: recorded sales, listing "
        + "prices and rents of one state, county or ZIP over a documented period, each with its sample size and "
        + "source. Invalid input 400, no token 401.")
public class MarketStatisticsController {

    private final MarketPriceStatisticsService priceStatisticsService;

    /**
     * Price statistics of one market.
     *
     * @param level STATE, COUNTY or ZIP
     * @param code two-letter state, five-digit county FIPS or five-digit ZIP
     * @param from first day of the period; with {@code to}, or neither for the last 12 months with data
     * @param to last day of the period
     * @param source market evidence provider for sales and listings; by default the provider with the most months
     *               (our own recorded-sales statistics only when named here)
     * @param rentSource rent evidence provider for both rent blocks; by default the best observation
     * @return 200 with the statistics; blocks are NO_DATA or INSUFFICIENT_DATA when the evidence is missing or thin
     */
    @GetMapping("/prices")
    @Operation(summary = "Market price statistics", description = "Recorded sales (SALE evidence) and listing "
            + "prices (ASKING evidence) are two separate blocks and are never combined. Each block uses one "
            + "provider and only its ACTUAL calendar-month observations, and reports its months, sample size and "
            + "source. By default our own statistics of recorded deeds (COUNTY_APPRAISER_SALES) are not chosen; "
            + "name them with source. A block with fewer than 3 months or a sample under 10 is "
            + "INSUFFICIENT_DATA; a block without observations is NO_DATA. Price figures use only months with a "
            + "sample of at least 10 of their own. Without from and to, the period is the last 12 months ending "
            + "with the newest month that has data. Rents (block rents) come from the rent evidence: asking and "
            + "achieved rents are separate blocks; each reports the newest observation for all home sizes (ACTUAL before "
            + "ESTIMATE, labelled), its exact dates, monthly amounts (annual ones divided by 12 and marked) and its "
            + "sample or margin of error. Rents per census tract are not combined into a county or ZIP figure.")
    @ApiResponse(responseCode = "200", description = "The statistics, possibly with NO_DATA or INSUFFICIENT_DATA blocks")
    @ApiResponse(responseCode = "400", description = "Missing or invalid level or code, only one of from and to, "
            + "or from after to")
    @ApiResponse(responseCode = "401", description = "No or invalid token")
    public ResponseEntity<MarketPriceStatisticsDTO> getPriceStatistics(
            @Parameter(description = "STATE, COUNTY or ZIP") @RequestParam MarketGeographyLevel level,
            @Parameter(description = "FL, 12086 or 33139") @RequestParam String code,
            @Parameter(description = "yyyy-MM-dd") @RequestParam(required = false)
                    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @Parameter(description = "yyyy-MM-dd") @RequestParam(required = false)
                    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @Parameter(description = "Provider code, for example REALTOR_COM_RESEARCH") @RequestParam(required = false)
                    String source,
            @Parameter(description = "Rent provider code, for example US_CENSUS_ACS") @RequestParam(required = false)
                    String rentSource) {
        return ResponseEntity.ok(priceStatisticsService.getPriceStatistics(level, code, from, to, source,
                rentSource));
    }
}

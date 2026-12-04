package com.geointelli.ai.property.service.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import com.geointelli.ai.property.service.entity.MarketGeographyLevel;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Inventory and demand sections of a market summary (SCRUM-135), as returned by
 * {@code GET /api/market-statistics/inventory-demand}. Built from the market evidence observations of SCRUM-131
 * (homes offered for sale and recorded sales) and, for a county, from the economic indicators of SCRUM-133.
 *
 * <p>Every indicator states its definition, its unit and its period, and has a status: a value is given only when
 * the evidence supports it. A market without listings is reported as {@code NO_DATA}, never as zero inventory or as
 * high demand. Demand measures that no available evidence supports are listed in {@code omittedMeasures} with the
 * reason, instead of being estimated.
 */
@Data
public class MarketInventoryDemandDTO {

    /** The evidence supports the indicator: {@code value} is filled. */
    public static final String STATUS_AVAILABLE = "AVAILABLE";
    /** Some evidence, but less than the documented minimum: {@code value} is null, the sample is reported. */
    public static final String STATUS_INSUFFICIENT_DATA = "INSUFFICIENT_DATA";
    /** No actual evidence for this indicator, market and period: {@code value} is null. */
    public static final String STATUS_NO_DATA = "NO_DATA";

    @Schema(description = "STATE, COUNTY or ZIP", example = "COUNTY")
    private MarketGeographyLevel geographyLevel;

    @Schema(description = "Two-letter state, five-digit county FIPS or five-digit ZIP", example = "12086")
    private String geographyCode;

    @Schema(description = "Name of the geography as the provider reports it, when known", example = "Miami-Dade")
    private String geographyName;

    @Schema(description = "First day of the period used (inclusive)", example = "2025-12-01")
    private LocalDate periodFrom;

    @Schema(description = "Last day of the period used (inclusive)", example = "2026-11-30")
    private LocalDate periodTo;

    @Schema(description = "True when the caller gave no period and the last 12 months with data were used")
    private boolean defaultPeriod;

    @Schema(description = "Market evidence provider the inventory and demand indicators are computed from",
            example = "REALTOR_COM_RESEARCH")
    private String source;

    @Schema(description = "Other providers that have observations for the same market and period; not used")
    private List<String> otherSources = new ArrayList<>();

    @Schema(description = "Observations of the provider marked ESTIMATE, left out", example = "0")
    private int estimatesExcluded;

    @Schema(description = "Actual observations of the provider that do not cover exactly one calendar month (weekly, "
            + "quarterly or yearly figures), left out: every indicator counts calendar months", example = "0")
    private int nonMonthlyExcluded;

    @Schema(description = "How much is on the market: listings, supply, time on market and price reductions")
    private List<IndicatorDTO> inventory = new ArrayList<>();

    @Schema(description = "How much buyers take from the market: recorded sales and absorption; for a county also "
            + "the population, migration and employment behind it")
    private List<IndicatorDTO> demand = new ArrayList<>();

    @Schema(description = "Demand measures that no available evidence supports, with the reason; never estimated")
    private List<OmittedMeasureDTO> omittedMeasures = new ArrayList<>();

    /** One indicator: what it means, its period, its value and how well the evidence supports it. */
    @Data
    public static class IndicatorDTO {

        @Schema(description = "Stable code of the indicator", example = "MONTHS_OF_SUPPLY")
        private String code;

        @Schema(description = "Display name", example = "Months of supply")
        private String name;

        @Schema(description = "How the value is calculated",
                example = "Active listings of the newest month divided by the average monthly recorded sales of the "
                        + "period")
        private String definition;

        @Schema(description = "COUNT, PERCENT, MONTHS, DAYS or PERSONS", example = "MONTHS")
        private String unit;

        @Schema(description = "NEWEST_MONTH, PERIOD_TOTAL, PERIOD_MONTHLY_AVERAGE, YEAR_OVER_YEAR or NEWEST_YEAR",
                example = "NEWEST_MONTH")
        private String period;

        @Schema(description = "First day the value covers", example = "2026-11-01")
        private LocalDate periodStart;

        @Schema(description = "Last day the value covers", example = "2026-11-30")
        private LocalDate periodEnd;

        @Schema(description = "The value; null unless the status is AVAILABLE", example = "4.2")
        private BigDecimal value;

        @Schema(description = "For a YEAR_OVER_YEAR indicator, the value it is compared with; null otherwise",
                example = "395")
        private BigDecimal previousValue;

        @Schema(description = "For a YEAR_OVER_YEAR indicator, first day of the compared period", example = "2025-11-01")
        private LocalDate previousPeriodStart;

        @Schema(description = "For a YEAR_OVER_YEAR indicator, last day of the compared period", example = "2025-11-30")
        private LocalDate previousPeriodEnd;

        @Schema(description = "AVAILABLE, INSUFFICIENT_DATA or NO_DATA", example = "AVAILABLE")
        private String status;

        @Schema(description = "Why the indicator is not AVAILABLE; null when it is",
                example = "2 months of recorded sales, at least 3 are needed")
        private String statusReason;

        @Schema(description = "Source of the values", example = "REALTOR_COM_RESEARCH")
        private String source;

        @Schema(description = "Number of monthly (or yearly) observations behind the value", example = "12")
        private int observations;
    }

    /** A demand measure that is not calculated, and why. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class OmittedMeasureDTO {

        @Schema(description = "Stable code of the measure", example = "PENDING_SALES")
        private String code;

        @Schema(description = "Display name", example = "Pending sales (homes under contract)")
        private String name;

        @Schema(description = "Why it is not calculated",
                example = "No authorized source of pending or under-contract listings is imported yet")
        private String reason;
    }
}

package com.geointelli.ai.property.service.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.geointelli.ai.property.service.entity.MarketGeographyLevel;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * Market summary (SCRUM-136), as returned by {@code GET /api/markets/{marketId}/summary}. It puts together, without
 * computing anything again, the price section of SCRUM-134 ({@code prices}) and the inventory and demand sections of
 * SCRUM-135 ({@code inventoryDemand}), and adds one line per section ({@code sections}) with its status, freshness
 * and coverage, so a client sees at once which sections it can show.
 */
@Data
public class MarketSummaryDTO {

    /** Every section is AVAILABLE. */
    public static final String STATUS_COMPLETE = "COMPLETE";
    /** Some sections are AVAILABLE or PARTIAL, others are not. */
    public static final String STATUS_PARTIAL = "PARTIAL";
    /** Some evidence exists, but no section reaches its minimum. */
    public static final String STATUS_INSUFFICIENT_DATA = "INSUFFICIENT_DATA";
    /** Nothing has been imported for this market and period. */
    public static final String STATUS_NO_DATA = "NO_DATA";

    /** Section status: its own minimum is met (for inventory and demand: every indicator). */
    public static final String SECTION_AVAILABLE = "AVAILABLE";
    /** Inventory or demand only: some indicators are AVAILABLE, others are not. */
    public static final String SECTION_PARTIAL = "PARTIAL";
    /** Some evidence, under the section's minimum. */
    public static final String SECTION_INSUFFICIENT_DATA = "INSUFFICIENT_DATA";
    /** No evidence for this section. */
    public static final String SECTION_NO_DATA = "NO_DATA";

    public static final String SALES = "SALES";
    public static final String LISTINGS = "LISTINGS";
    public static final String ASKING_RENTS = "ASKING_RENTS";
    public static final String ACHIEVED_RENTS = "ACHIEVED_RENTS";
    public static final String INVENTORY = "INVENTORY";
    public static final String DEMAND = "DEMAND";

    @Schema(description = "Market as written in the path: level and code", example = "COUNTY-12086")
    private String marketId;

    @Schema(description = "STATE, COUNTY or ZIP", example = "COUNTY")
    private MarketGeographyLevel geographyLevel;

    @Schema(description = "Two-letter state, five-digit county FIPS or five-digit ZIP", example = "12086")
    private String geographyCode;

    @Schema(description = "Name of the geography as a provider reports it, when known", example = "Miami-Dade")
    private String geographyName;

    @Schema(description = "First day of the period asked for; null when the default period was used",
            example = "2025-12-01")
    private LocalDate requestedFrom;

    @Schema(description = "Last day of the period asked for; null when the default period was used",
            example = "2026-11-30")
    private LocalDate requestedTo;

    @Schema(description = "COMPLETE: every section AVAILABLE; PARTIAL: some sections can be shown, others not; "
            + "INSUFFICIENT_DATA: evidence exists but no section reaches its minimum; NO_DATA: nothing imported "
            + "for this market and period", example = STATUS_PARTIAL)
    private String status;

    @Schema(description = "One line per section, in this order: SALES, LISTINGS, ASKING_RENTS, ACHIEVED_RENTS, "
            + "INVENTORY, DEMAND")
    private List<SectionDTO> sections = new ArrayList<>();

    @Schema(description = "Price section (SCRUM-134), as GET /api/market-statistics/prices returns it")
    private MarketPriceStatisticsDTO prices;

    @Schema(description = "Inventory and demand sections (SCRUM-135), as GET /api/market-statistics/inventory-demand "
            + "returns them")
    private MarketInventoryDemandDTO inventoryDemand;

    @Schema(description = "When the summary was built (UTC)")
    @JsonFormat(shape = JsonFormat.Shape.STRING)
    private Instant generatedAt;

    @Schema(description = "How the summary is built")
    private String note;

    /** Status, freshness and coverage of one section. */
    @Data
    public static class SectionDTO {

        @Schema(description = "SALES, LISTINGS, ASKING_RENTS, ACHIEVED_RENTS, INVENTORY or DEMAND", example = SALES)
        private String section;

        @Schema(description = "AVAILABLE, PARTIAL (inventory and demand only), INSUFFICIENT_DATA or NO_DATA",
                example = SECTION_AVAILABLE)
        private String status;

        @Schema(description = "Why the section is not AVAILABLE, as the statistic service gives it; null when it is",
                example = "2 months of data, at least 3 are needed")
        private String statusReason;

        @Schema(description = "Provider the section is computed from; null when there is none",
                example = "REALTOR_COM_RESEARCH")
        private String source;

        @Schema(description = "Freshness: release date of the newest observation used, when the provider gives it",
                example = "2026-11-05")
        private LocalDate sourceReleaseDate;

        @Schema(description = "Freshness: last day covered by the newest figure used; null without data",
                example = "2026-11-30")
        private LocalDate latestDataDate;

        @Schema(description = "Coverage: first day of the period the section was computed over", example = "2025-12-01")
        private LocalDate periodFrom;

        @Schema(description = "Coverage: last day of the period the section was computed over", example = "2026-11-30")
        private LocalDate periodTo;

        @Schema(description = "Coverage: months of the period with an observation used (sales and listings only)",
                example = "12")
        private Integer monthsWithData;

        @Schema(description = "Coverage: calendar months in the period (sales and listings only)", example = "12")
        private Integer monthsInPeriod;

        @Schema(description = "Coverage: indicators with a value (inventory and demand only)", example = "5")
        private Integer availableIndicators;

        @Schema(description = "Coverage: indicators of the section (inventory and demand only)", example = "6")
        private Integer totalIndicators;
    }
}

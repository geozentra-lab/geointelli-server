package com.geointelli.ai.property.service.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import com.geointelli.ai.property.service.dto.MarketInventoryDemandDTO.IndicatorDTO;
import com.geointelli.ai.property.service.dto.MarketInventoryDemandDTO.OmittedMeasureDTO;
import com.geointelli.ai.property.service.entity.MarketGeographyLevel;
import com.geointelli.ai.property.service.entity.RentEvidenceType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * Area summary behind the map's analytics panel (SCRUM-217), as returned by
 * {@code GET /api/market-statistics/area-summary}: rent and gross yield, liquidity, and the trend and volatility of
 * the asking price of one state, county or ZIP code. Built from the market evidence of SCRUM-131, the rent evidence
 * of SCRUM-132 and the liquidity indicators of SCRUM-135.
 *
 * <p>Indicators have the shape and the statuses of {@link MarketInventoryDemandDTO}: a value is given only when the
 * evidence supports it, never as zero when it is missing. Scores that no agreed model or imported source supports
 * are listed in {@code omittedMeasures} with the reason instead of being estimated.
 */
@Data
public class MarketAreaSummaryDTO {

    @Schema(description = "STATE, COUNTY or ZIP", example = "ZIP")
    private MarketGeographyLevel geographyLevel;

    @Schema(description = "Two-letter state, five-digit county FIPS or five-digit ZIP", example = "33139")
    private String geographyCode;

    @Schema(description = "Name of the geography as a provider reports it, when known", example = "Miami Beach")
    private String geographyName;

    @Schema(description = "Market evidence provider the price and liquidity indicators come from; null when no "
            + "actual calendar-month market evidence exists for the area", example = "REALTOR_COM_RESEARCH")
    private String source;

    @Schema(description = "Other market evidence providers with observations for the area; not used")
    private List<String> otherSources = new ArrayList<>();

    @Schema(description = "Observations of the market provider marked ESTIMATE, left out", example = "0")
    private int estimatesExcluded;

    @Schema(description = "Actual observations of the market provider that do not cover exactly one calendar month, "
            + "left out", example = "0")
    private int nonMonthlyExcluded;

    @Schema(description = "Rent evidence provider the rent indicators come from; null when there is none",
            example = "ZILLOW_ZORI")
    private String rentSource;

    @Schema(description = "ASKING (advertised rents) or ACHIEVED (rents paid) for the rent provider used; the two "
            + "are never mixed", example = "ASKING")
    private RentEvidenceType rentEvidenceType;

    @Schema(description = "Other rent providers and rent types with monthly figures for the area, as "
            + "\"SOURCE TYPE\"; not used", example = "[\"HUD_FMR ACHIEVED\"]")
    private List<String> otherRentSources = new ArrayList<>();

    @Schema(description = "Rent of the area: median rent, its change over one year and the estimated gross yield")
    private List<AreaIndicatorDTO> rental = new ArrayList<>();

    @Schema(description = "How easily homes sell: the SCRUM-135 indicators median days on market, months of supply, "
            + "absorption rate and price-reduced share, unchanged")
    private List<IndicatorDTO> liquidity = new ArrayList<>();

    @Schema(description = "Median asking price, its change over one and three years, and its month-to-month "
            + "volatility over 12 and 36 months")
    private List<AreaIndicatorDTO> priceTrend = new ArrayList<>();

    @Schema(description = "Measures that are not calculated, with the reason; never estimated")
    private List<OmittedMeasureDTO> omittedMeasures = new ArrayList<>();

    /**
     * An indicator of the area summary: the fields of a SCRUM-135 indicator, plus the inputs of a value that
     * combines figures of different sources or months (the gross yield).
     */
    @Data
    @EqualsAndHashCode(callSuper = true)
    @ToString(callSuper = true)
    public static class AreaIndicatorDTO extends IndicatorDTO {

        @Schema(description = "Figures the value is computed from, each with its own month and source; empty when "
                + "the value comes from one figure")
        private List<InputDTO> inputs = new ArrayList<>();
    }

    /** One figure a combined indicator is computed from. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InputDTO {

        @Schema(description = "Stable code of the figure", example = "MEDIAN_RENT")
        private String code;

        @Schema(description = "The figure", example = "2500.00")
        private BigDecimal value;

        @Schema(description = "USD_PER_MONTH or USD", example = "USD_PER_MONTH")
        private String unit;

        @Schema(description = "First day the figure covers", example = "2026-10-01")
        private LocalDate periodStart;

        @Schema(description = "Last day the figure covers", example = "2026-10-31")
        private LocalDate periodEnd;

        @Schema(description = "Source of the figure", example = "ZILLOW_ZORI")
        private String source;
    }
}

package com.geointelli.ai.property.service.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import com.geointelli.ai.property.service.entity.MarketGeographyLevel;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * Price section of a market summary (SCRUM-134), as returned by {@code GET /api/market-statistics/prices}.
 * Built from the market evidence observations of SCRUM-131 for one geography and one period. Recorded sales and
 * listing (asking) prices are always reported in separate blocks and are never combined into one figure. Each
 * block is computed from one provider only and reports its sample size and source.
 */
@Data
public class MarketPriceStatisticsDTO {

    /** Enough observations: the figures of the block are filled. */
    public static final String STATUS_AVAILABLE = "AVAILABLE";
    /** Some observations, but fewer than the documented minimum: figures are null, the sample is reported. */
    public static final String STATUS_INSUFFICIENT_DATA = "INSUFFICIENT_DATA";
    /** No actual observation of this kind for the geography and period. */
    public static final String STATUS_NO_DATA = "NO_DATA";

    @Schema(description = "STATE, COUNTY or ZIP", example = "ZIP")
    private MarketGeographyLevel geographyLevel;

    @Schema(description = "Two-letter state, five-digit county FIPS or five-digit ZIP", example = "33139")
    private String geographyCode;

    @Schema(description = "Name of the geography as the provider reports it, when known", example = "Miami Beach")
    private String geographyName;

    @Schema(description = "First day of the period used (inclusive)", example = "2025-12-01")
    private LocalDate periodFrom;

    @Schema(description = "Last day of the period used (inclusive)", example = "2026-11-30")
    private LocalDate periodTo;

    @Schema(description = "True when the caller gave no period and the last 12 months with data were used")
    private boolean defaultPeriod;

    @Schema(description = "Currency of every price", example = "USD")
    private String currency = "USD";

    @Schema(description = "Recorded sales (SALE observations)")
    private SalesStatisticsDTO sales;

    @Schema(description = "Homes offered for sale (ASKING observations); never mixed with recorded sales")
    private ListingStatisticsDTO listings;

    /** Part shared by both blocks: status, sample and provenance. */
    @Data
    public static class BlockDTO {

        @Schema(description = "AVAILABLE, INSUFFICIENT_DATA or NO_DATA", example = "AVAILABLE")
        private String status;

        @Schema(description = "Why the block is not AVAILABLE; null when it is",
                example = "2 months of data, at least 3 are needed")
        private String statusReason;

        @Schema(description = "Provider the block is computed from", example = "REALTOR_COM_RESEARCH")
        private String source;

        @Schema(description = "Release date of the newest observation used", example = "2026-11-05")
        private LocalDate sourceReleaseDate;

        @Schema(description = "Other providers that have observations for the same market and period; not used")
        private List<String> otherSources = new ArrayList<>();

        @Schema(description = "Number of monthly observations used", example = "12")
        private int months;

        @Schema(description = "Observations marked ESTIMATE by the provider, left out", example = "0")
        private int estimatesExcluded;

        @Schema(description = "Start of the oldest observation used", example = "2025-12-01")
        private LocalDate firstPeriodStart;

        @Schema(description = "End of the newest observation used", example = "2026-11-30")
        private LocalDate latestPeriodEnd;
    }

    /** Recorded sales. Prices are the provider's monthly medians. */
    @Data
    @lombok.EqualsAndHashCode(callSuper = true)
    @lombok.ToString(callSuper = true)
    public static class SalesStatisticsDTO extends BlockDTO {

        @Schema(description = "Sample size: number of recorded sales over the months used", example = "418")
        private Integer saleCount;

        @Schema(description = "Median sale price of the newest month", example = "610000.00")
        private BigDecimal latestMedianSalePrice;

        @Schema(description = "Median sale price per square foot of the newest month", example = "712.50")
        private BigDecimal latestMedianSalePricePerSqft;

        @Schema(description = "Lowest monthly median sale price in the period", example = "575000.00")
        private BigDecimal lowestMonthlyMedianSalePrice;

        @Schema(description = "Highest monthly median sale price in the period", example = "640000.00")
        private BigDecimal highestMonthlyMedianSalePrice;

        @Schema(description = "Change of the median sale price from the oldest to the newest month, in percent",
                example = "4.3")
        private BigDecimal medianSalePriceChangePercent;
    }

    /** Homes offered for sale. Prices are the provider's monthly medians of asking prices. */
    @Data
    @lombok.EqualsAndHashCode(callSuper = true)
    @lombok.ToString(callSuper = true)
    public static class ListingStatisticsDTO extends BlockDTO {

        @Schema(description = "Sample size: active listings in the newest month", example = "236")
        private Integer activeListingCount;

        @Schema(description = "New listings over the months used", example = "1210")
        private Integer newListingCount;

        @Schema(description = "Median asking price of the newest month", example = "689000.00")
        private BigDecimal latestMedianAskingPrice;

        @Schema(description = "Median asking price per square foot of the newest month", example = "790.00")
        private BigDecimal latestMedianAskingPricePerSqft;

        @Schema(description = "Lowest monthly median asking price in the period", example = "650000.00")
        private BigDecimal lowestMonthlyMedianAskingPrice;

        @Schema(description = "Highest monthly median asking price in the period", example = "715000.00")
        private BigDecimal highestMonthlyMedianAskingPrice;

        @Schema(description = "Change of the median asking price from the oldest to the newest month, in percent",
                example = "-2.1")
        private BigDecimal medianAskingPriceChangePercent;

        @Schema(description = "Median days on market of the newest month", example = "58.0")
        private BigDecimal latestMedianDaysOnMarket;
    }
}

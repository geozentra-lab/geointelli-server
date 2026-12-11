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
 *
 * <p>Rents come from the rent evidence of SCRUM-132, in the {@code rents} block: asking rents (advertised by
 * landlords) and achieved rents (paid by tenants) are reported separately and never combined.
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

    @Schema(description = "Rents of the market (SCRUM-132 rent evidence): asking and achieved rents, never combined")
    private RentsDTO rents = new RentsDTO();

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

        @Schema(description = "Other providers with actual monthly observations for the same market and period; "
                + "not used, but can be asked for with source", example = "[\"COUNTY_APPRAISER_SALES\"]")
        private List<String> otherSources = new ArrayList<>();

        @Schema(description = "Number of monthly observations used", example = "12")
        private int months;

        @Schema(description = "Observations marked ESTIMATE by the provider, left out", example = "0")
        private int estimatesExcluded;

        @Schema(description = "Actual observations of the provider covering other periods than one calendar month "
                + "(weekly, quarterly, 3-month windows), left out", example = "0")
        private int nonMonthlyExcluded;

        @Schema(description = "Months whose own sample (recorded sales, or active listings) is under 10: they count "
                + "in the sample but not in the price figures", example = "1")
        private int monthsUnderMinimumSample;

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

        @Schema(description = "First day of the month the latest figures come from: the newest month with at least "
                + "10 recorded sales of its own", example = "2026-10-01")
        private LocalDate latestMonthStart;

        @Schema(description = "Recorded sales of that month", example = "36")
        private Integer latestMonthSaleCount;

        @Schema(description = "Median sale price of the latest month (see latestMonthStart)", example = "610000.00")
        private BigDecimal latestMedianSalePrice;

        @Schema(description = "Median sale price per square foot of the latest month", example = "712.50")
        private BigDecimal latestMedianSalePricePerSqft;

        @Schema(description = "Lowest monthly median sale price among the months with at least 10 sales",
                example = "575000.00")
        private BigDecimal lowestMonthlyMedianSalePrice;

        @Schema(description = "Highest monthly median sale price among the months with at least 10 sales",
                example = "640000.00")
        private BigDecimal highestMonthlyMedianSalePrice;

        @Schema(description = "Change of the median sale price from the oldest to the newest month with at least 10 "
                + "sales, in percent", example = "4.3")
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

        @Schema(description = "Lowest monthly median asking price among the months with at least 10 active listings",
                example = "650000.00")
        private BigDecimal lowestMonthlyMedianAskingPrice;

        @Schema(description = "Highest monthly median asking price among the months with at least 10 active "
                + "listings", example = "715000.00")
        private BigDecimal highestMonthlyMedianAskingPrice;

        @Schema(description = "Change of the median asking price from the oldest to the newest month with at least "
                + "10 active listings, in percent", example = "-2.1")
        private BigDecimal medianAskingPriceChangePercent;

        @Schema(description = "Median days on market of the newest month", example = "58.0")
        private BigDecimal latestMedianDaysOnMarket;
    }

    /** The two rent blocks. Asking and achieved rents measure different things and are never combined. */
    @Data
    public static class RentsDTO {

        @Schema(description = "Rents advertised by landlords (ASKING rent evidence, from listings)")
        private RentStatisticsDTO asking;

        @Schema(description = "Rents actually paid by tenants (ACHIEVED rent evidence: census, leases, registries)")
        private RentStatisticsDTO achieved;
    }

    /**
     * One rent block: the newest rent observation of the market for all home sizes together, from one provider,
     * with its exact period, its kind (ACTUAL or ESTIMATE) and its sample or margin of error. Amounts are monthly;
     * an amount published per year is divided by 12 and marked with {@code convertedFrom = ANNUAL}.
     */
    @Data
    public static class RentStatisticsDTO {

        @Schema(description = "AVAILABLE, INSUFFICIENT_DATA or NO_DATA", example = "AVAILABLE")
        private String status;

        @Schema(description = "Why the block is not AVAILABLE; null when it is",
                example = "6 leases in the sample, at least 10 are needed")
        private String statusReason;

        @Schema(description = "Provider of the observation used", example = "US_CENSUS_ACS")
        private String source;

        @Schema(description = "Other providers with rent observations of this type for the market; not used")
        private List<String> otherSources = new ArrayList<>();

        @Schema(description = "Provider's table or file", example = "ACS 2019-2023 5-year, table B25064")
        private String sourceDataset;

        @Schema(description = "Date the provider published the figures", example = "2024-12-12")
        private LocalDate sourceReleaseDate;

        @Schema(description = "ACTUAL (observed listings or leases) or ESTIMATE (survey or modelled value)",
                example = "ESTIMATE")
        private String observationKind;

        @Schema(description = "First day the figures cover", example = "2019-01-01")
        private LocalDate periodStart;

        @Schema(description = "Last day the figures cover", example = "2023-12-31")
        private LocalDate periodEnd;

        @Schema(description = "Unit of the amounts: always MONTHLY in this block", example = "MONTHLY")
        private String rentPeriod;

        @Schema(description = "ANNUAL when the provider published yearly amounts, divided here by 12; null otherwise")
        private String convertedFrom;

        @Schema(description = "Currency of the amounts", example = "USD")
        private String currency;

        @Schema(description = "Median monthly rent", example = "2094.00")
        private BigDecimal medianRent;

        @Schema(description = "Provider's margin of error on the median, when published", example = "236.00")
        private BigDecimal medianRentMoe;

        @Schema(description = "Average monthly rent, when published", example = "2210.00")
        private BigDecimal averageRent;

        @Schema(description = "Median monthly rent per square foot, when published", example = "2.45")
        private BigDecimal medianRentPerSqft;

        @Schema(description = "Sample size: listings, leases or survey units, when the provider publishes it",
                example = "184")
        private Integer sampleCount;

        @Schema(description = "Median rent of the same provider one year earlier (same period length); null when "
                + "not imported or when the period is longer than a year", example = "1980.00")
        private BigDecimal previousMedianRent;

        @Schema(description = "First day of the period one year earlier", example = "2025-10-01")
        private LocalDate previousPeriodStart;

        @Schema(description = "Last day of the period one year earlier", example = "2025-10-31")
        private LocalDate previousPeriodEnd;

        @Schema(description = "Change of the median rent against one year earlier, in percent", example = "5.8")
        private BigDecimal medianRentChangePercent;
    }
}

package com.geointelli.ai.property.service.service;

import java.time.LocalDate;
import com.geointelli.ai.property.service.dto.MarketPriceStatisticsDTO;
import com.geointelli.ai.property.service.entity.MarketGeographyLevel;

/**
 * Price section of a market summary (SCRUM-134). Reads the market evidence observations imported by SCRUM-131
 * for one geography and one period and summarizes them into two separate blocks: recorded sales (SALE
 * observations) and homes offered for sale (ASKING observations). The two are never combined into one figure.
 *
 * <p>Rules applied by every implementation:
 * <ul>
 *   <li>Only observations the provider marks as ACTUAL are used; ESTIMATE observations are counted and left out.</li>
 *   <li>Only observations of exactly one calendar month are months. Weekly, quarterly or 3-month figures are
 *       counted in {@code nonMonthlyExcluded} and left out: read as months they would count the same sales several
 *       times.</li>
 *   <li>Each block is computed from one provider only, so the same homes are never counted twice. The provider
 *       is the {@code source} argument when given, otherwise the one with the most months in the period among the
 *       providers that may be chosen by default; the others are listed in {@code otherSources}. Our own statistics
 *       of recorded deeds (COUNTY_APPRAISER_SALES, SCRUM-220) are used only when asked for with {@code source}, as
 *       in the area summary and the inventory and demand indicators.</li>
 *   <li>Without {@code from} and {@code to}, the period is the last 12 calendar months ending with the newest
 *       month that has an actual monthly observation of the requested provider, or of a provider that may be
 *       chosen by default.</li>
 *   <li>A block is INSUFFICIENT_DATA when it has fewer than {@value #MIN_MONTHS} months or a sample smaller than
 *       {@value #MIN_SAMPLE} (recorded sales over the period, or active listings in the newest month), and
 *       NO_DATA when it has no actual observation at all. Its figures are then null; its sample is reported.</li>
 *   <li>Price figures (latest, lowest, highest, change) use only months whose own sample reaches
 *       {@value #MIN_SAMPLE}: the latest sale figures come from the newest such month, named in
 *       {@code latestMonthStart}, so a month still being recorded never sets the latest price.</li>
 * </ul>
 *
 * <p>Rents (block {@code rents}) come from the rent evidence imported by SCRUM-132, with their own rules because
 * rent figures are published differently (often as survey estimates covering several years):
 * <ul>
 *   <li>Asking rents (advertised by landlords) and achieved rents (paid by tenants) are two separate blocks and are
 *       never combined.</li>
 *   <li>Only figures for all home sizes together are used; per-bedroom figures are never added up.</li>
 *   <li>Each block reports one observation: an ACTUAL one when there is any, otherwise an ESTIMATE, which stays
 *       labelled as such in {@code observationKind}; among those, the newest. With {@code from} and {@code to},
 *       only observations overlapping that period are considered; without them, the newest observation is used,
 *       whatever its date. Its exact dates are reported.</li>
 *   <li>The provider is the {@code rentSource} argument when given; the others are listed in
 *       {@code otherSources}.</li>
 *   <li>Amounts are monthly: amounts published per year are divided by 12 and marked {@code convertedFrom}.</li>
 *   <li>A block is INSUFFICIENT_DATA when the provider publishes a sample smaller than {@value #MIN_SAMPLE}, and
 *       NO_DATA when no observation exists. Rents published per census tract are not combined into a county or ZIP
 *       figure.</li>
 * </ul>
 */
public interface MarketPriceStatisticsService {

    /** Minimum number of monthly observations for a block to be AVAILABLE. */
    int MIN_MONTHS = 3;

    /** Minimum sample (recorded sales, or active listings in the newest month) for a block to be AVAILABLE. */
    int MIN_SAMPLE = 10;

    /** Length of the default period, in months. */
    int DEFAULT_PERIOD_MONTHS = 12;

    /**
     * Price statistics of one market.
     *
     * @param level geography level: STATE, COUNTY or ZIP (required)
     * @param code geography code in the level's format: two-letter state, five-digit county FIPS or five-digit
     *             ZIP (required)
     * @param from first day of the period, or null for the default period
     * @param to last day of the period, or null for the default period
     * @param source market evidence provider to use for the sales and listings blocks, or null to choose the
     *               provider with the most months among those that may be chosen by default
     * @param rentSource rent evidence provider to use for both rent blocks, or null to choose the best observation
     * @return the statistics; blocks are NO_DATA when nothing has been imported for the market and period
     * @throws IllegalArgumentException if the level or code is missing, the code does not fit the level, only
     *                                  one of {@code from} and {@code to} is given, or {@code from} is after
     *                                  {@code to}
     */
    MarketPriceStatisticsDTO getPriceStatistics(MarketGeographyLevel level, String code, LocalDate from,
            LocalDate to, String source, String rentSource);
}

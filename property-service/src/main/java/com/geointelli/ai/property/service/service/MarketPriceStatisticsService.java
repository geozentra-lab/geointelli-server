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
 *   <li>Each block is computed from one provider only, so the same homes are never counted twice. The provider
 *       is the {@code source} argument when given, otherwise the one with the most months in the period; the
 *       others are listed in {@code otherSources}.</li>
 *   <li>Without {@code from} and {@code to}, the period is the last 12 months ending with the newest month that
 *       has an actual observation for the geography.</li>
 *   <li>A block is INSUFFICIENT_DATA when it has fewer than {@value #MIN_MONTHS} months or a sample smaller than
 *       {@value #MIN_SAMPLE} (recorded sales over the period, or active listings in the newest month), and
 *       NO_DATA when it has no actual observation at all. Its figures are then null; its sample is reported.</li>
 * </ul>
 *
 * <p>Rents are not part of this section yet: they will be added from the rent evidence of SCRUM-132.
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
     * @param source provider code to use for both blocks, or null to choose the provider with the most months
     * @return the statistics; blocks are NO_DATA when nothing has been imported for the market and period
     * @throws IllegalArgumentException if the level or code is missing, the code does not fit the level, only
     *                                  one of {@code from} and {@code to} is given, or {@code from} is after
     *                                  {@code to}
     */
    MarketPriceStatisticsDTO getPriceStatistics(MarketGeographyLevel level, String code, LocalDate from,
            LocalDate to, String source);
}

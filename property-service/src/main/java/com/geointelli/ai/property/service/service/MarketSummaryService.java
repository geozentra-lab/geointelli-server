package com.geointelli.ai.property.service.service;

import java.time.LocalDate;
import com.geointelli.ai.property.service.dto.MarketSummaryDTO;

/**
 * Market summary (SCRUM-136): the price section of {@link MarketPriceStatisticsService} (SCRUM-134) and the inventory
 * and demand sections of {@link MarketInventoryDemandService} (SCRUM-135) for one market, with the status, freshness
 * and coverage of each section. It computes no statistic itself: every figure and every period rule stays in those
 * two services.
 *
 * <p>Rules applied by every implementation:
 * <ul>
 *   <li>{@code marketId} is the level and the code joined by a hyphen: {@code STATE-FL}, {@code COUNTY-12086} or
 *       {@code ZIP-33139} (level case ignored). The code is then checked by the statistic services, with the same
 *       rules and messages as {@code GET /api/market-statistics/prices}.</li>
 *   <li>The same level, code, period and {@code source} go to both services; {@code rentSource} only to the price
 *       service. Without {@code from} and {@code to}, each service uses its own default period (the last 12 months
 *       with data), reported per section.</li>
 *   <li>A section is never filled with zeros: a missing or thin section keeps the status and reason given by its
 *       service (NO_DATA or INSUFFICIENT_DATA). The summary is COMPLETE when every section is AVAILABLE, PARTIAL
 *       when at least one can be shown, INSUFFICIENT_DATA when evidence exists but no section reaches its minimum,
 *       and NO_DATA when nothing was imported.</li>
 *   <li>A market describes no user: there is no ownership check.</li>
 * </ul>
 */
public interface MarketSummaryService {

    /**
     * Summary of one market.
     *
     * @param marketId level and code, for example {@code COUNTY-12086} (required)
     * @param from first day of the period, or null for the default period
     * @param to last day of the period, or null for the default period
     * @param source market evidence provider for sales, listings, inventory and demand, or null for each service's
     *               default choice
     * @param rentSource rent evidence provider for both rent sections, or null for the best observation
     * @return the summary; sections are NO_DATA when nothing has been imported for the market and period
     * @throws IllegalArgumentException if {@code marketId} is missing or malformed, the code does not fit the level,
     *                                  only one of {@code from} and {@code to} is given, or {@code from} is after
     *                                  {@code to}
     */
    MarketSummaryDTO getSummary(String marketId, LocalDate from, LocalDate to, String source, String rentSource);
}

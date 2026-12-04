package com.geointelli.ai.property.service.service;

import java.time.LocalDate;
import com.geointelli.ai.property.service.dto.MarketInventoryDemandDTO;
import com.geointelli.ai.property.service.entity.MarketGeographyLevel;

/**
 * Inventory and demand sections of a market summary (SCRUM-135). Reads the market evidence observations imported
 * by SCRUM-131 for one geography and one period and, for a county, the economic indicators imported by SCRUM-133.
 *
 * <p>Indicators (monthly evidence; "newest month" is the newest month of the period with an actual observation of
 * the chosen provider):
 * <table>
 *   <caption>Inventory</caption>
 *   <tr><th>Code</th><th>Definition</th><th>Unit</th><th>Period</th></tr>
 *   <tr><td>ACTIVE_LISTINGS</td><td>homes offered for sale</td><td>COUNT</td><td>NEWEST_MONTH</td></tr>
 *   <tr><td>ACTIVE_LISTINGS_AVERAGE</td><td>average of the monthly active listings</td><td>COUNT</td>
 *       <td>PERIOD_MONTHLY_AVERAGE</td></tr>
 *   <tr><td>NEW_LISTINGS</td><td>homes newly put on the market</td><td>COUNT</td><td>PERIOD_TOTAL</td></tr>
 *   <tr><td>MEDIAN_DAYS_ON_MARKET</td><td>the provider's median days on market</td><td>DAYS</td>
 *       <td>NEWEST_MONTH</td></tr>
 *   <tr><td>PRICE_REDUCED_SHARE</td><td>listings with a price reduction / active listings x 100</td><td>PERCENT</td>
 *       <td>NEWEST_MONTH</td></tr>
 *   <tr><td>MONTHS_OF_SUPPLY</td><td>active listings of the newest month / average monthly recorded sales of the
 *       period</td><td>MONTHS</td><td>NEWEST_MONTH</td></tr>
 * </table>
 * <table>
 *   <caption>Demand</caption>
 *   <tr><th>Code</th><th>Definition</th><th>Unit</th><th>Period</th></tr>
 *   <tr><td>RECORDED_SALES</td><td>recorded (closed) sales</td><td>COUNT</td><td>NEWEST_MONTH</td></tr>
 *   <tr><td>RECORDED_SALES_TOTAL</td><td>recorded sales over the period</td><td>COUNT</td><td>PERIOD_TOTAL</td></tr>
 *   <tr><td>RECORDED_SALES_CHANGE</td><td>change of the newest month's recorded sales against the same month one
 *       year earlier</td><td>PERCENT</td><td>YEAR_OVER_YEAR</td></tr>
 *   <tr><td>ABSORPTION_RATE</td><td>recorded sales / active listings of the same month x 100</td><td>PERCENT</td>
 *       <td>NEWEST_MONTH</td></tr>
 *   <tr><td>POPULATION_CHANGE</td><td>county population change against the year before (Census estimates)</td>
 *       <td>PERCENT</td><td>YEAR_OVER_YEAR</td></tr>
 *   <tr><td>NET_MIGRATION</td><td>people who moved into the county minus people who left (Census estimates)</td>
 *       <td>PERSONS</td><td>NEWEST_YEAR</td></tr>
 *   <tr><td>EMPLOYMENT_CHANGE</td><td>county employment change against the same month one year earlier (BLS
 *       estimates)</td><td>PERCENT</td><td>YEAR_OVER_YEAR</td></tr>
 * </table>
 *
 * <p>Rules applied by every implementation:
 * <ul>
 *   <li>Only market observations the provider marks as ACTUAL are used; ESTIMATE observations are counted and left
 *       out. Only observations covering exactly one calendar month are months: weekly, quarterly or yearly
 *       observations are counted in {@code nonMonthlyExcluded} and left out, never read as a month. All indicators
 *       of the market evidence come from one provider: the {@code source} argument when given, otherwise the one
 *       with the most calendar months in the period; the others are listed in {@code otherSources}.</li>
 *   <li>Without {@code from} and {@code to}, the period is the {@value #DEFAULT_PERIOD_MONTHS} months ending with the
 *       newest calendar month that has an actual observation for the geography (of the {@code source} provider,
 *       when given).</li>
 *   <li>An indicator is NO_DATA when the figures it needs were not imported, never zero: missing listings are not
 *       read as an empty market nor as high demand. It is INSUFFICIENT_DATA when a period figure has fewer than
 *       {@value #MIN_MONTHS} months, or when a ratio or a change would divide by fewer than {@value #MIN_SAMPLE}
 *       listings or sales. Its value is then null and the reason says what is missing.</li>
 *   <li>Ratios use figures of the same provider and the same month (months of supply uses the period's average
 *       sales). Recorded sales and asking prices are never compared: a sale-to-list ratio is not given.</li>
 *   <li>Population, migration and employment are published per county: for a STATE or ZIP market they are NO_DATA
 *       with a reason, as they are when the economic indicator table (migration V51) is missing. They are the newest
 *       values ending on or before the end of the period.</li>
 *   <li>Demand measures without a supporting source (pending sales, buyer activity, sale-to-list ratio, rental
 *       demand, financing activity) are never estimated; they are listed in {@code omittedMeasures} with the
 *       reason.</li>
 * </ul>
 */
public interface MarketInventoryDemandService {

    /** Minimum number of monthly observations behind a period total or average. */
    int MIN_MONTHS = 3;

    /** Minimum number of listings or sales a ratio or a change divides by. */
    int MIN_SAMPLE = 10;

    /** Length of the default period, in months. */
    int DEFAULT_PERIOD_MONTHS = 12;

    /**
     * Inventory and demand indicators of one market.
     *
     * @param level geography level: STATE, COUNTY or ZIP (required)
     * @param code geography code in the level's format: two-letter state, five-digit county FIPS or five-digit ZIP
     *             (required)
     * @param from first day of the period, or null for the default period
     * @param to last day of the period, or null for the default period
     * @param source market evidence provider to use, or null to choose the provider with the most months
     * @return the indicators; they are NO_DATA when nothing has been imported for the market and period
     * @throws IllegalArgumentException if the level or code is missing, the code does not fit the level, only one of
     *                                  {@code from} and {@code to} is given, or {@code from} is after {@code to}
     */
    MarketInventoryDemandDTO getInventoryDemand(MarketGeographyLevel level, String code, LocalDate from,
            LocalDate to, String source);
}

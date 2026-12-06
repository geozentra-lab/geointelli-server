package com.geointelli.ai.property.service.service;

import com.geointelli.ai.property.service.dto.MarketAreaSummaryDTO;
import com.geointelli.ai.property.service.entity.MarketGeographyLevel;

/**
 * Area summary behind the map's analytics panel (SCRUM-217): rent and gross yield, liquidity, and the trend and
 * volatility of the asking price of one state, county or ZIP code. Reads the market evidence of SCRUM-131, the rent
 * evidence of SCRUM-132 and the liquidity indicators of SCRUM-135; computes nothing that no imported figure
 * supports.
 *
 * <p>Indicators ("newest month" is the newest calendar month with the figure, from the provider used):
 * <table>
 *   <caption>Rental</caption>
 *   <tr><th>Code</th><th>Definition</th><th>Unit</th><th>Period</th></tr>
 *   <tr><td>MEDIAN_RENT</td><td>median rent, monthly amount, all home sizes</td><td>USD_PER_MONTH</td>
 *       <td>NEWEST_MONTH</td></tr>
 *   <tr><td>RENT_CHANGE</td><td>median rent of the newest month against the same month one year earlier, same
 *       provider and rent type</td><td>PERCENT</td><td>YEAR_OVER_YEAR</td></tr>
 *   <tr><td>GROSS_YIELD</td><td>median rent x 12 / median asking price x 100, each from its newest month</td>
 *       <td>PERCENT</td><td>NEWEST_MONTH</td></tr>
 * </table>
 * <table>
 *   <caption>Liquidity: the SCRUM-135 indicators, unchanged</caption>
 *   <tr><td>MEDIAN_DAYS_ON_MARKET, MONTHS_OF_SUPPLY, ABSORPTION_RATE, PRICE_REDUCED_SHARE</td></tr>
 * </table>
 * <table>
 *   <caption>Price trend and volatility (median asking price)</caption>
 *   <tr><th>Code</th><th>Definition</th><th>Unit</th><th>Period</th></tr>
 *   <tr><td>MEDIAN_ASKING_PRICE</td><td>median asking price</td><td>USD</td><td>NEWEST_MONTH</td></tr>
 *   <tr><td>ASKING_PRICE_CHANGE_1Y</td><td>against the same month one year earlier</td><td>PERCENT</td>
 *       <td>YEAR_OVER_YEAR</td></tr>
 *   <tr><td>ASKING_PRICE_CHANGE_3Y</td><td>against the same month three years earlier</td><td>PERCENT</td>
 *       <td>THREE_YEARS</td></tr>
 *   <tr><td>PRICE_VOLATILITY_12M</td><td>sample standard deviation of the month-over-month % changes of the last
 *       12 months</td><td>PERCENT</td><td>TRAILING_12_MONTHS</td></tr>
 *   <tr><td>PRICE_VOLATILITY_36M</td><td>the same over the last 36 months</td><td>PERCENT</td>
 *       <td>TRAILING_36_MONTHS</td></tr>
 * </table>
 *
 * <p>Rules applied by every implementation:
 * <ul>
 *   <li>Market evidence: only ACTUAL observations that cover exactly one calendar month are used, all from one
 *       provider: {@code source} when given, otherwise the one with the most calendar months in the 37 months ending
 *       with the newest month (the SCRUM-135 rule). The same provider is passed to the liquidity indicators.</li>
 *   <li>A median asking price behind fewer than {@link MarketInventoryDemandService#MIN_SAMPLE} active listings
 *       (when the provider reports the count) is not used: the price indicators of that month are
 *       INSUFFICIENT_DATA, and the month is a gap for the volatility.</li>
 *   <li>Rent evidence: only ACTUAL, MONTHLY, all-sizes ({@code bedrooms} null) median rents covering exactly one
 *       calendar month are used, all from one provider and one rent type: the pair with the most months in the 13
 *       months ending with the newest month (ties: ASKING before ACHIEVED, then the source name), among the pairs of
 *       {@code rentSource} only when it is given. A rent behind fewer than {@link MarketInventoryDemandService#MIN_SAMPLE} listings,
 *       leases or survey units (when reported) is INSUFFICIENT_DATA.</li>
 *   <li>The gross yield needs a rent and a price at most {@value #MAX_YIELD_MONTHS_APART} months apart; both are
 *       listed in its {@code inputs}.</li>
 *   <li>A volatility counts a change only between two consecutive calendar months that both have a usable median
 *       asking price; it needs at least {@value #MIN_CHANGES_12M} such changes over 12 months and
 *       {@value #MIN_CHANGES_36M} over 36 months.</li>
 *   <li>Missing figures are NO_DATA, never zero. Investment grade, appreciation probability, occupancy rate and
 *       cash-on-cash return are listed in {@code omittedMeasures} with the reason.</li>
 * </ul>
 */
public interface MarketAreaSummaryService {

    /** Minimum month-over-month changes behind the 12-month volatility. */
    int MIN_CHANGES_12M = 6;

    /** Minimum month-over-month changes behind the 36-month volatility. */
    int MIN_CHANGES_36M = 18;

    /** Most months between the rent and the price a gross yield combines. */
    int MAX_YIELD_MONTHS_APART = 12;

    /**
     * Area summary of one state, county or ZIP code.
     *
     * @param level geography level: STATE, COUNTY or ZIP (required)
     * @param code geography code in the level's format: two-letter state, five-digit county FIPS or five-digit ZIP
     *             (required)
     * @param source market evidence provider to use, or null to choose the provider with the most months
     * @param rentSource rent evidence provider to use, or null to choose the one with the most months
     * @return the indicators; they are NO_DATA when nothing has been imported for the area
     * @throws IllegalArgumentException if the level or code is missing or the code does not fit the level
     */
    MarketAreaSummaryDTO getAreaSummary(MarketGeographyLevel level, String code, String source, String rentSource);
}

package com.geointelli.ai.property.service.service;

import com.geointelli.ai.property.service.dto.MapHeatmapDTO;

/**
 * The ZIP heatmap of a county (SCRUM-215): every ZIP area of the county (Census ZCTA, migration V62) with the six
 * values of the map's heatmap views, read from the market evidence of SCRUM-131 and the rent evidence of SCRUM-132.
 *
 * <table>
 *   <caption>Values of each ZIP</caption>
 *   <tr><th>Code</th><th>Definition</th><th>Unit</th></tr>
 *   <tr><td>price</td><td>median asking price of the ZIP's newest month</td><td>USD</td></tr>
 *   <tr><td>pricePerSqft</td><td>median asking price per square foot of that month</td><td>USD_PER_SQFT</td></tr>
 *   <tr><td>activeListings</td><td>homes for sale in that month</td><td>COUNT</td></tr>
 *   <tr><td>priceChange12m</td><td>median asking price of that month against the same month one year earlier
 *       </td><td>PERCENT</td></tr>
 *   <tr><td>rent</td><td>newest median rent per month, all sizes</td><td>USD_PER_MONTH</td></tr>
 *   <tr><td>grossYield</td><td>rent x 12 / price x 100, an estimated gross yield</td><td>PERCENT</td></tr>
 * </table>
 *
 * <p>Rules applied by every implementation:
 * <ul>
 *   <li>One listing provider for the whole answer: the {@code source} argument when given, otherwise the provider
 *       covering the most ZIPs of the county (then the first by code); the others are listed and not used. One rent
 *       provider and rent type (ASKING or ACHIEVED) for the whole answer, chosen the same way. The ZIPs can then be
 *       compared with each other.</li>
 *   <li>Listing values come from the ZIP's newest ACTUAL observation of homes for sale that covers exactly one
 *       calendar month; estimates and weekly, quarterly or yearly figures are never read. Rents come from ACTUAL
 *       observations with monthly amounts for all sizes together, the period ending last.</li>
 *   <li>A value the provider did not give is NO_DATA with the reason, never 0. A price, a price per square foot or
 *       a price change based on fewer than {@value MarketInventoryDemandService#MIN_SAMPLE} active listings (in
 *       either month of a change), or on a month without an active listing count, is INSUFFICIENT_DATA, as in
 *       SCRUM-135.</li>
 *   <li>The legend gives, per value, the smallest and largest AVAILABLE value of the answer.</li>
 * </ul>
 */
public interface MapHeatmapService {

    /**
     * Simplification of the ZIP outlines, in degrees: about 50 m, less than a screen pixel when a whole county is in
     * view (the same as the boundary layers for a county-wide box).
     */
    double OUTLINE_TOLERANCE_DEGREES = 0.0005;

    /**
     * The ZIP heatmap of one county.
     *
     * @param county five-digit county FIPS code, e.g. {@code 12086}; required
     * @param source listing provider to use, any case; the one covering the most ZIPs when null or blank
     * @return the county's ZIP areas with their values; no features and a message when no ZIP area is loaded
     * @throws IllegalArgumentException if the county is missing, not five digits or unknown
     */
    MapHeatmapDTO getHeatmap(String county, String source);
}

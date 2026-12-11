package com.geointelli.ai.property.service.service;

import com.geointelli.ai.property.service.dto.MapHeatmapDTO;

/**
 * The ZIP heatmap of a county (SCRUM-215): every ZIP area of the county (Census ZCTA, migration V62) with the values
 * of the map's heatmap views, read from the market evidence of SCRUM-131, the rent evidence of SCRUM-132 and the sale
 * figures of our recorded sales (SCRUM-220, SCRUM-221).
 *
 * <table>
 *   <caption>Values of each ZIP</caption>
 *   <tr><th>Code</th><th>Definition</th><th>Unit</th></tr>
 *   <tr><td>price</td><td>median asking price of the ZIP's newest month</td><td>USD</td></tr>
 *   <tr><td>pricePerSqft</td><td>median asking price per square foot of that month</td><td>USD_PER_SQFT</td></tr>
 *   <tr><td>activeListings</td><td>homes for sale in that month</td><td>COUNT</td></tr>
 *   <tr><td>priceChange12m</td><td>median asking price of that month against the same month one year earlier
 *       </td><td>PERCENT</td></tr>
 *   <tr><td>rent</td><td>median rent per month of the ZIP's newest calendar month with a rent, all sizes</td>
 *       <td>USD_PER_MONTH</td></tr>
 *   <tr><td>grossYield</td><td>rent x 12 / price x 100, an estimated gross yield</td><td>PERCENT</td></tr>
 *   <tr><td>salePrice</td><td>median sale price over the county's 3-month sale window</td><td>USD</td></tr>
 *   <tr><td>salePricePerSqft</td><td>median sale price per square foot over that window</td><td>USD_PER_SQFT</td></tr>
 *   <tr><td>homesSold</td><td>qualified sales in that window</td><td>COUNT</td></tr>
 *   <tr><td>salePriceChange12m</td><td>median sale price of that window against the same window one year
 *       earlier</td><td>PERCENT</td></tr>
 * </table>
 *
 * <p>Rules applied by every implementation; the sample, rent and yield rules are those of the area summary
 * (SCRUM-217), which shows the same ZIP next to the map:
 * <ul>
 *   <li>One listing provider for the whole answer: the {@code source} argument when given, otherwise the provider
 *       covering the most ZIPs of the county (then the first by code); the others are listed and not used. One rent
 *       provider and rent type (ASKING or ACHIEVED) for the whole answer: the pair covering the most ZIPs, then
 *       ASKING before ACHIEVED, then the first by code. The ZIPs can then be compared with each other.</li>
 *   <li>Listing values come from the ZIP's newest ACTUAL observation of homes for sale that covers exactly one
 *       calendar month; estimates and weekly, quarterly or yearly figures are never read. Rents come from the ZIP's
 *       newest ACTUAL observation with a monthly amount for all sizes together that covers exactly one calendar
 *       month; estimates, annual amounts and rows of other periods (e.g. ACS 5-year figures) are never read.</li>
 *   <li>A value the provider did not give is NO_DATA with the reason, never 0.</li>
 *   <li>A price, a price per square foot or a price change is INSUFFICIENT_DATA when the provider reports fewer
 *       than {@value MarketInventoryDemandService#MIN_SAMPLE} active listings for its month (for either month of a
 *       change). A month without an active listing count keeps the provider's figure, as in SCRUM-135.</li>
 *   <li>A rent is INSUFFICIENT_DATA when the provider reports fewer than
 *       {@value MarketInventoryDemandService#MIN_SAMPLE} listings, leases or survey units behind it; a rent without
 *       a sample count keeps the provider's figure.</li>
 *   <li>The gross yield is INSUFFICIENT_DATA when its rent or its price is, or when the rent month and the price
 *       month are more than {@value #MAX_YIELD_MONTHS_APART} months apart.</li>
 *   <li>SCRUM-221, sales: one sale source for the whole answer, the {@code saleSource} argument when given,
 *       otherwise the source of ACTUAL 3-calendar-month SALE observations covering the most ZIPs of the county (then
 *       the first by code). Sources are never mixed or averaged, and a ZIP the source lacks is NO_DATA, never filled
 *       from another source.</li>
 *   <li>SCRUM-221, one sale window for the whole answer: the newest 3-month window of the source that ends before
 *       the current month on a complete month. A month is complete when the county's sales that month (the source's
 *       1-month COUNTY rows) are at least half the median of its monthly sales over the
 *       {@value #SALE_COMPLETENESS_MONTHS} months before; months without a county row are left out of that median,
 *       and a month with no month before it to compare with is complete.</li>
 *   <li>SCRUM-221: a sale price, sale price per square foot or sale price change is INSUFFICIENT_DATA when its window
 *       has fewer than {@value MarketInventoryDemandService#MIN_SAMPLE} sales (for a change, either window).</li>
 *   <li>The legend gives, per value, the smallest and largest AVAILABLE value of the answer.</li>
 * </ul>
 */
public interface MapHeatmapService {

    /**
     * Simplification of the ZIP outlines, in degrees: about 50 m, less than a screen pixel when a whole county is in
     * view (the same as the boundary layers for a county-wide box).
     */
    double OUTLINE_TOLERANCE_DEGREES = 0.0005;

    /** The most months between the rent month and the price month of a gross yield (as SCRUM-217). */
    int MAX_YIELD_MONTHS_APART = 12;

    /** SCRUM-221: months before a window's last month whose county sales tell whether that month is complete. */
    int SALE_COMPLETENESS_MONTHS = 12;

    /**
     * The ZIP heatmap of one county, with the default sale source.
     *
     * @see #getHeatmap(String, String, String)
     */
    default MapHeatmapDTO getHeatmap(String county, String source) {
        return getHeatmap(county, source, null);
    }

    /**
     * The ZIP heatmap of one county.
     *
     * @param county     five-digit county FIPS code, e.g. {@code 12086}; required
     * @param source     listing provider to use, any case; the one covering the most ZIPs when null or blank
     * @param saleSource sale source to use, any case; the one covering the most ZIPs when null or blank (SCRUM-221)
     * @return the county's ZIP areas with their values; no features and a message when no ZIP area is loaded
     * @throws IllegalArgumentException if the county is missing, not five digits or unknown
     */
    MapHeatmapDTO getHeatmap(String county, String source, String saleSource);
}

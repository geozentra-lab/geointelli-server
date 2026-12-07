package com.geointelli.ai.property.service.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import com.geointelli.ai.property.service.dto.GeometryDTO;

/**
 * Read access for the ZIP heatmap of SCRUM-215: the ZIP areas of one county ({@code zcta_boundaries}, migration V62)
 * and, for those ZIPs, the newest listing figures ({@code market_evidence_observations}, V48) and the newest median
 * rent ({@code rent_evidence_observations}, V60). Every method reads all ZIPs of the county in one query; a ZIP area
 * belongs to the county when the county's FIPS code is one of its {@code county_fips5s}. Market and rent rows are
 * matched to a ZIP area by their five-digit ZIP {@code geography_code}. Every method is a read. SCRUM-221 adds the
 * sale figures: 3-month SALE windows per ZIP and the county's sales per month.
 */
public interface HeatmapReader {

    /** ZIP areas: Census ZIP Code Tabulation Areas (migration V62). */
    String ZCTA_TABLE = "zcta_boundaries";
    /** Market evidence of SCRUM-131 (migration V48): listing figures per ZIP and month. */
    String MARKET_TABLE = "market_evidence_observations";
    /** Rent evidence of SCRUM-132 (migration V60): median rent per ZIP and period. */
    String RENT_TABLE = "rent_evidence_observations";

    /**
     * A county the heatmap is asked for.
     *
     * @param fips      five-digit county FIPS code
     * @param name      county name, e.g. {@code Miami-Dade}
     * @param stateCode two-letter code of its state
     */
    record CountyRow(String fips, String name, String stateCode) {}

    /**
     * One ZIP area of the county.
     *
     * @param zcta        five-digit ZCTA code (the ZIP code)
     * @param landAreaM2  land area in square metres; null when the source gives none
     * @param geometry    outline as a GeoJSON MultiPolygon in WGS 84, simplified for display, 5 decimals
     * @param labelPoint  a GeoJSON Point inside the area (on its surface), where the value pin goes
     */
    record ZipArea(String zcta, Long landAreaM2, GeometryDTO geometry, GeometryDTO labelPoint) {}

    /**
     * A provider that has evidence for ZIPs of the county.
     *
     * @param source       provider code, e.g. {@code REALTOR_COM_RESEARCH}
     * @param evidenceType rent only: {@code ASKING} or {@code ACHIEVED}; null for listings and sales
     * @param zipCount     number of ZIPs of the county the provider covers
     */
    record SourceCoverage(String source, String evidenceType, int zipCount) {}

    /**
     * The newest calendar month of one ZIP from one provider, with the same month one year earlier when the provider
     * has it. A figure the provider did not give is null.
     *
     * @param zcta                      the ZIP
     * @param periodStart               first day of the newest month
     * @param periodEnd                 last day of the newest month
     * @param activeListings            active listings of the newest month
     * @param medianAskingPrice         median asking price of the newest month
     * @param medianAskingPricePerSqft  median asking price per square foot of the newest month
     * @param previousPeriodStart       first day of the month one year earlier; null when there is no such row
     * @param previousPeriodEnd         last day of the month one year earlier; null when there is no such row
     * @param previousActiveListings    active listings one year earlier
     * @param previousMedianAskingPrice median asking price one year earlier
     */
    record ListingMonth(String zcta, LocalDate periodStart, LocalDate periodEnd, Integer activeListings,
                        BigDecimal medianAskingPrice, BigDecimal medianAskingPricePerSqft,
                        LocalDate previousPeriodStart, LocalDate previousPeriodEnd, Integer previousActiveListings,
                        BigDecimal previousMedianAskingPrice) {}

    /**
     * The newest median rent of one ZIP from one provider and rent type.
     *
     * @param zcta        the ZIP
     * @param periodStart first day of the calendar month
     * @param periodEnd   last day of that month
     * @param medianRent  median rent per month
     * @param sampleCount listings, leases or survey units behind the median; null when the provider does not report it
     */
    record RentObservation(String zcta, LocalDate periodStart, LocalDate periodEnd, BigDecimal medianRent,
                           Integer sampleCount) {}

    /**
     * The sale figures of one ZIP over one 3-calendar-month window (SCRUM-221). A figure the source did not give is
     * null.
     *
     * @param zcta                   the ZIP
     * @param periodStart            first day of the window's first month
     * @param periodEnd              last day of the window's last month
     * @param saleCount              qualified sales in the window
     * @param medianSalePrice        median sale price
     * @param medianSalePricePerSqft median sale price per square foot
     */
    record SaleWindow(String zcta, LocalDate periodStart, LocalDate periodEnd, Integer saleCount,
                      BigDecimal medianSalePrice, BigDecimal medianSalePricePerSqft) {}

    /**
     * The sales of a whole county in one calendar month (SCRUM-221), to tell a complete month from the tail of a load.
     *
     * @param month     first day of the month
     * @param saleCount qualified sales of the county that month
     */
    record CountySaleMonth(LocalDate month, int saleCount) {}

    /**
     * Whether a table exists on the search path, so an endpoint whose migration has not been applied still answers.
     *
     * @param table {@link #ZCTA_TABLE}, {@link #MARKET_TABLE} or {@link #RENT_TABLE}
     */
    boolean hasTable(String table);

    /** The county with this FIPS code and its state; empty when no county has it. */
    Optional<CountyRow> county(String countyFips5);

    /**
     * The ZIP areas lying in the county, by ZCTA code.
     *
     * @param countyFips5      five-digit county FIPS code
     * @param toleranceDegrees simplification of the outlines in degrees ({@code ST_SimplifyPreserveTopology})
     */
    List<ZipArea> zipAreas(String countyFips5, double toleranceDegrees);

    /**
     * Providers of listing figures for the county's ZIPs: ACTUAL observations of homes offered for sale (ASKING) that
     * cover exactly one calendar month, the provider covering the most ZIPs first, then by code.
     */
    List<SourceCoverage> listingSources(String countyFips5);

    /**
     * For each ZIP of the county the provider covers, its newest ACTUAL calendar-month ASKING observation and the
     * same month one year earlier. Estimates and weekly, quarterly or yearly observations are never read.
     */
    List<ListingMonth> newestListingMonths(String countyFips5, String source);

    /**
     * Providers and rent types of median rents for the county's ZIPs: ACTUAL observations with monthly amounts for
     * all sizes together ({@code bedrooms} null) and a median rent that cover exactly one calendar month (estimates,
     * annual amounts and rows of other periods, e.g. ACS 5-year windows, are never read); the pair covering the most
     * ZIPs first, then ASKING before ACHIEVED, then by provider code.
     */
    List<SourceCoverage> rentSources(String countyFips5);

    /**
     * For each ZIP of the county, the newest calendar month's median rent of the provider and rent type, with the
     * same filters as {@link #rentSources}, and the sample count the provider reports for it.
     */
    List<RentObservation> newestRents(String countyFips5, String source, String evidenceType);

    /**
     * SCRUM-221: sources of sale figures for the county's ZIPs: ACTUAL SALE observations that cover exactly 3
     * calendar months, the source covering the most ZIPs first, then by code.
     */
    List<SourceCoverage> saleSources(String countyFips5);

    /** SCRUM-221: last days of the source's 3-month ZIP windows in the county, newest first. */
    List<LocalDate> saleWindowEnds(String countyFips5, String source);

    /**
     * SCRUM-221: the county's sales per calendar month from the source's 1-month ACTUAL SALE rows of the county
     * (COUNTY level), oldest first.
     */
    List<CountySaleMonth> countySaleMonths(String countyFips5, String source);

    /** SCRUM-221: the source's 3-month window of each ZIP of the county that ends on {@code periodEnd}. */
    List<SaleWindow> saleWindows(String countyFips5, String source, LocalDate periodEnd);
}

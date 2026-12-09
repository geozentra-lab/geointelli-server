package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.geointelli.ai.property.service.dto.GeometryDTO;
import com.geointelli.ai.property.service.dto.MapHeatmapDTO;
import com.geointelli.ai.property.service.dto.MapHeatmapDTO.LegendDTO;
import com.geointelli.ai.property.service.dto.MapHeatmapDTO.MetricValueDTO;
import com.geointelli.ai.property.service.dto.MapHeatmapDTO.ZipFeatureDTO;
import com.geointelli.ai.property.service.repository.HeatmapReader;
import com.geointelli.ai.property.service.repository.HeatmapReader.CountyRow;
import com.geointelli.ai.property.service.repository.HeatmapReader.CountySaleMonth;
import com.geointelli.ai.property.service.repository.HeatmapReader.ListingMonth;
import com.geointelli.ai.property.service.repository.HeatmapReader.RentObservation;
import com.geointelli.ai.property.service.repository.HeatmapReader.SaleWindow;
import com.geointelli.ai.property.service.repository.HeatmapReader.SourceCoverage;
import com.geointelli.ai.property.service.repository.HeatmapReader.ZipArea;
import com.geointelli.ai.property.service.repository.JdbcRecordedSaleRepository;
import com.geointelli.ai.property.service.service.MapHeatmapService;

/**
 * The ZIP heatmap rules of SCRUM-215 with the reader mocked: county checks, the choice of one listing and one rent
 * provider, each value's status and reason, and the legend; since SCRUM-221 the sale source, the county's sale window
 * and the sale values. The expected values are worked out by hand; "today" is 10 September 2026.
 */
class MapHeatmapServiceImplTest {

    private static final String MIAMI_DADE = "12086";
    private static final YearMonth OCT_2026 = YearMonth.of(2026, 10);
    private static final YearMonth OCT_2025 = YearMonth.of(2025, 10);
    private static final String A = "PROV_A";
    private static final String B = "PROV_B";
    private static final String RENTS = "RENT_PROV";
    private static final String SALES = JdbcRecordedSaleRepository.WINDOW_SOURCE;
    private static final String MONTHLY_SALES = JdbcRecordedSaleRepository.SOURCE;
    private static final YearMonth AUG_2026 = YearMonth.of(2026, 8);
    private static final YearMonth JUL_2026 = YearMonth.of(2026, 7);
    private static final YearMonth JUL_2025 = YearMonth.of(2025, 7);

    private final HeatmapReader reader = mock(HeatmapReader.class);
    private final MapHeatmapServiceImpl service = new MapHeatmapServiceImpl(reader,
            Clock.fixed(Instant.parse("2026-09-10T12:00:00Z"), RecordedSaleRules.ZONE));

    @BeforeEach
    void miamiDadeWithTwoZips() {
        when(reader.county(MIAMI_DADE)).thenReturn(Optional.of(new CountyRow(MIAMI_DADE, "Miami-Dade", "FL")));
        when(reader.hasTable(anyString())).thenReturn(true);
        when(reader.zipAreas(MIAMI_DADE, MapHeatmapService.OUTLINE_TOLERANCE_DEGREES))
                .thenReturn(List.of(zip("33130"), zip("33139")));
        when(reader.listingSources(MIAMI_DADE)).thenReturn(List.of());
        when(reader.rentSources(MIAMI_DADE)).thenReturn(List.of());
        when(reader.saleSources(MIAMI_DADE)).thenReturn(List.of());
    }

    // ---------------------------------------------------------------- rows

    private static ZipArea zip(String zcta) {
        return new ZipArea(zcta, 1_000_000L, new GeometryDTO("MultiPolygon", List.of()),
                new GeometryDTO("Point", List.of(-80.2, 25.7)));
    }

    /** Newest month October 2026, and October 2025 when {@code previousPrice} is given. */
    private static ListingMonth month(String zcta, Integer active, String price, String perSqft, Integer previousActive,
                                      String previousPrice) {
        boolean previous = previousActive != null || previousPrice != null;
        return new ListingMonth(zcta, OCT_2026.atDay(1), OCT_2026.atEndOfMonth(), active, decimal(price),
                decimal(perSqft), previous ? OCT_2025.atDay(1) : null, previous ? OCT_2025.atEndOfMonth() : null,
                previousActive, decimal(previousPrice));
    }

    /** A rent of October 2026 without a sample count. */
    private static RentObservation rent(String zcta, String amount) {
        return rent(zcta, amount, OCT_2026, null);
    }

    private static RentObservation rent(String zcta, String amount, YearMonth month, Integer sampleCount) {
        return new RentObservation(zcta, month.atDay(1), month.atEndOfMonth(), decimal(amount), sampleCount);
    }

    private static BigDecimal decimal(String value) {
        return value == null ? null : new BigDecimal(value);
    }

    private void listings(String source, ListingMonth... months) {
        when(reader.listingSources(MIAMI_DADE)).thenReturn(List.of(new SourceCoverage(source, null, months.length)));
        when(reader.newestListingMonths(MIAMI_DADE, source)).thenReturn(List.of(months));
    }

    private void rents(RentObservation... observations) {
        when(reader.rentSources(MIAMI_DADE)).thenReturn(List.of(new SourceCoverage(RENTS, "ASKING", observations.length)));
        when(reader.newestRents(MIAMI_DADE, RENTS, "ASKING")).thenReturn(List.of(observations));
    }

    /** A 3-month window of ZIP figures ending in {@code last}. */
    private static SaleWindow window(String zcta, YearMonth last, Integer count, String price, String perSqft) {
        return new SaleWindow(zcta, last.minusMonths(2).atDay(1), last.atEndOfMonth(), count, decimal(price),
                decimal(perSqft));
    }

    /** County sales of each month from {@code first} to {@code last}, all {@code count}. */
    private static Map<YearMonth, Integer> months(YearMonth first, YearMonth last, int count) {
        Map<YearMonth, Integer> months = new HashMap<>();
        for (YearMonth m = first; !m.isAfter(last); m = m.plusMonths(1)) months.put(m, count);
        return months;
    }

    /**
     * The sale source with its windows ending in the given months (newest first) and the county's monthly sales of
     * its 1-month series.
     */
    private void sales(String source, int zips, Map<YearMonth, Integer> countyMonths, YearMonth... windowEnds) {
        when(reader.saleSources(MIAMI_DADE)).thenReturn(List.of(new SourceCoverage(source, null, zips)));
        when(reader.saleWindowEnds(MIAMI_DADE, source))
                .thenReturn(java.util.Arrays.stream(windowEnds).map(YearMonth::atEndOfMonth).toList());
        List<CountySaleMonth> rows = new ArrayList<>();
        countyMonths.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(e -> rows.add(new CountySaleMonth(e.getKey().atDay(1), e.getValue())));
        when(reader.countySaleMonths(MIAMI_DADE, MapHeatmapServiceImpl.monthlySource(source))).thenReturn(rows);
    }

    private static MetricValueDTO metric(MapHeatmapDTO heatmap, String zcta, String code) {
        ZipFeatureDTO feature = heatmap.getFeatures().stream().filter(f -> f.getZcta().equals(zcta)).findFirst()
                .orElseThrow();
        return feature.getMetrics().get(code);
    }

    // ---------------------------------------------------------------- county

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "  ", "1208", "120860", "12a86"})
    @DisplayName("County missing, blank or not five digits: 400 before any query")
    void invalidCounty(String county) {
        assertThatThrownBy(() -> service.getHeatmap(county, null)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("county");
        verifyNoInteractions(reader);
    }

    @Test
    @DisplayName("Unknown county: 400 naming it, and no ZIP is read")
    void unknownCounty() {
        when(reader.county("99999")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getHeatmap(" 99999 ", null)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown county: 99999");
        verify(reader, never()).zipAreas(anyString(), anyDouble());
    }

    @Test
    @DisplayName("ZIP area table missing (V62 not applied): no features, a message, an empty legend")
    void zctaTableMissing() {
        when(reader.hasTable(HeatmapReader.ZCTA_TABLE)).thenReturn(false);

        MapHeatmapDTO heatmap = service.getHeatmap(MIAMI_DADE, null);

        assertThat(heatmap.getFeatures()).isEmpty();
        assertThat(heatmap.getMessage()).contains("migration V62 not applied");
        assertThat(heatmap.getLegend()).containsOnlyKeys(
                "price", "pricePerSqft", "activeListings", "priceChange12m", "rent", "grossYield",
                "salePrice", "salePricePerSqft", "homesSold", "salePriceChange12m");
        assertThat(heatmap.getLegend().get("price")).isEqualTo(new LegendDTO("USD", null, null, 0));
        verify(reader, never()).zipAreas(anyString(), anyDouble());
    }

    @Test
    @DisplayName("No ZIP area loaded for the county: no features and a message naming the county")
    void noZipAreas() {
        when(reader.zipAreas(MIAMI_DADE, MapHeatmapService.OUTLINE_TOLERANCE_DEGREES)).thenReturn(List.of());

        MapHeatmapDTO heatmap = service.getHeatmap(MIAMI_DADE, null);

        assertThat(heatmap.getCount()).isZero();
        assertThat(heatmap.getMessage()).isEqualTo("No ZIP areas (Census ZCTA) are loaded for Miami-Dade, FL");
        assertThat(heatmap.getCounty().getName()).isEqualTo("Miami-Dade");
        assertThat(heatmap.getMetrics()).extracting("code").containsExactly(
                "price", "pricePerSqft", "activeListings", "priceChange12m", "rent", "grossYield",
                "salePrice", "salePricePerSqft", "homesSold", "salePriceChange12m");
    }

    // ---------------------------------------------------------------- providers

    @Test
    @DisplayName("No source given: the listing provider covering the most ZIPs; on a tie the first by code")
    void widestListingProvider() {
        when(reader.listingSources(MIAMI_DADE)).thenReturn(List.of(new SourceCoverage("PROV_C", null, 1),
                new SourceCoverage(B, null, 2), new SourceCoverage(A, null, 2)));
        when(reader.newestListingMonths(MIAMI_DADE, A)).thenReturn(List.of());

        MapHeatmapDTO heatmap = service.getHeatmap(MIAMI_DADE, null);

        assertThat(heatmap.getSources().getMarket()).isEqualTo(A);
        assertThat(heatmap.getSources().getMarketZips()).isEqualTo(2);
        assertThat(heatmap.getSources().getOtherMarketSources()).containsExactly(B, "PROV_C");
        verify(reader, never()).newestListingMonths(MIAMI_DADE, B);
    }

    @Test
    @DisplayName("Source given in any case: that provider, even when another covers more ZIPs")
    void requestedListingProvider() {
        when(reader.listingSources(MIAMI_DADE)).thenReturn(List.of(new SourceCoverage(A, null, 2),
                new SourceCoverage(B, null, 1)));
        when(reader.newestListingMonths(MIAMI_DADE, B))
                .thenReturn(List.of(month("33139", 50, "900000", "600", null, null)));

        MapHeatmapDTO heatmap = service.getHeatmap(MIAMI_DADE, " prov_b ");

        assertThat(heatmap.getSources().getMarket()).isEqualTo(B);
        assertThat(heatmap.getSources().getMarketZips()).isEqualTo(1);
        assertThat(heatmap.getSources().getOtherMarketSources()).containsExactly(A);
        assertThat(metric(heatmap, "33139", "price").getSource()).isEqualTo(B);
        assertThat(metric(heatmap, "33130", "price").getStatusReason())
                .isEqualTo("No ACTUAL calendar-month listing evidence from PROV_B for ZIP 33130");
    }

    @Test
    @DisplayName("One rent provider and type for the whole answer: the most ZIPs, then ASKING, then by code")
    void widestRentProvider() {
        // ACS comes first by code but is ACHIEVED: on equal coverage ASKING wins, as in the area summary
        when(reader.rentSources(MIAMI_DADE)).thenReturn(List.of(new SourceCoverage("ZILLOW", "ASKING", 2),
                new SourceCoverage("ACS", "ACHIEVED", 2), new SourceCoverage("HUD", "ASKING", 2),
                new SourceCoverage("HUD", "ACHIEVED", 1)));
        when(reader.newestRents(MIAMI_DADE, "HUD", "ASKING")).thenReturn(List.of(rent("33130", "2100")));

        MapHeatmapDTO heatmap = service.getHeatmap(MIAMI_DADE, null);

        assertThat(heatmap.getSources().getRent()).isEqualTo("HUD");
        assertThat(heatmap.getSources().getRentType()).isEqualTo("ASKING");
        assertThat(heatmap.getSources().getRentZips()).isEqualTo(2);
        assertThat(heatmap.getSources().getOtherRentSources())
                .containsExactly("ACS (ACHIEVED)", "HUD (ACHIEVED)", "ZILLOW (ASKING)");
        MetricValueDTO rent = metric(heatmap, "33130", "rent");
        assertThat(rent.getValue()).isEqualByComparingTo("2100");
        assertThat(rent.getRentType()).isEqualTo("ASKING");
        assertThat(metric(heatmap, "33139", "rent").getStatus()).isEqualTo(MapHeatmapDTO.STATUS_NO_DATA);
    }

    @Test
    @DisplayName("Nothing imported: every value NO_DATA with the reason, never 0, and a message for the county")
    void nothingImported() {
        MapHeatmapDTO heatmap = service.getHeatmap(MIAMI_DADE, null);

        assertThat(heatmap.getCount()).isEqualTo(2);
        assertThat(heatmap.getFeatures()).allSatisfy(feature -> assertThat(feature.getMetrics().values())
                .allSatisfy(value -> {
                    assertThat(value.getStatus()).isEqualTo(MapHeatmapDTO.STATUS_NO_DATA);
                    assertThat(value.getValue()).isNull();
                    assertThat(value.getStatusReason()).isNotBlank();
                }));
        assertThat(metric(heatmap, "33130", "price").getStatusReason()).isEqualTo("No listing evidence (ACTUAL "
                + "observations of one calendar month) is imported for the ZIPs of Miami-Dade, FL");
        assertThat(metric(heatmap, "33130", "rent").getStatusReason()).isEqualTo("No actual monthly median rent of "
                + "all home sizes over one calendar month is imported for the ZIPs of Miami-Dade, FL (estimates, "
                + "annual amounts, per-bedroom figures and rows of other periods, e.g. ACS 5-year figures, are not "
                + "used)");
        // the rent is checked first, as in the area summary
        assertThat(metric(heatmap, "33130", "grossYield").getStatusReason()).startsWith("Needs the median rent: ");
        assertThat(metric(heatmap, "33130", "salePrice").getStatusReason()).isEqualTo("No sale figures over 3 "
                + "calendar months (ACTUAL SALE observations) are available for the ZIPs of Miami-Dade, FL");
        assertThat(heatmap.getSources().getSale()).isNull();
        assertThat(heatmap.getSources().getSaleWindowEnd()).isNull();
        assertThat(heatmap.getMessage())
                .isEqualTo("No ZIP-level listing, rent or sale evidence is available for the ZIPs of Miami-Dade, FL");
        assertThat(heatmap.getLegend().get("price").getAvailable()).isZero();
    }

    @Test
    @DisplayName("Evidence tables missing (V48, V60 not applied): NO_DATA naming the migration, nothing queried")
    void evidenceTablesMissing() {
        when(reader.hasTable(HeatmapReader.MARKET_TABLE)).thenReturn(false);
        when(reader.hasTable(HeatmapReader.RENT_TABLE)).thenReturn(false);

        MapHeatmapDTO heatmap = service.getHeatmap(MIAMI_DADE, null);

        assertThat(metric(heatmap, "33139", "price").getStatusReason()).contains("migration V48 not applied");
        assertThat(metric(heatmap, "33139", "rent").getStatusReason()).contains("migration V60 not applied");
        assertThat(metric(heatmap, "33139", "homesSold").getStatusReason()).contains("migration V48 not applied");
        verify(reader, never()).listingSources(anyString());
        verify(reader, never()).rentSources(anyString());
        verify(reader, never()).saleSources(anyString());
    }

    // ---------------------------------------------------------------- values

    @Test
    @DisplayName("Values of a ZIP with enough listings, a year-earlier month and a rent: all AVAILABLE")
    void availableValues() {
        listings(A, month("33139", 120, "500000", "450.50", 100, "400000"));
        rents(rent("33139", "2500"));

        MapHeatmapDTO heatmap = service.getHeatmap(MIAMI_DADE, null);

        MetricValueDTO price = metric(heatmap, "33139", "price");
        assertThat(price.getStatus()).isEqualTo(MapHeatmapDTO.STATUS_AVAILABLE);
        assertThat(price.getValue()).isEqualByComparingTo("500000");
        assertThat(price.getUnit()).isEqualTo("USD");
        assertThat(price.getSource()).isEqualTo(A);
        assertThat(price.getPeriodStart()).isEqualTo(LocalDate.of(2026, 10, 1));
        assertThat(price.getPeriodEnd()).isEqualTo(LocalDate.of(2026, 10, 31));
        assertThat(price.getSampleSize()).isEqualTo(120);
        assertThat(metric(heatmap, "33139", "pricePerSqft").getValue()).isEqualByComparingTo("450.50");
        assertThat(metric(heatmap, "33139", "activeListings").getValue()).isEqualByComparingTo("120");

        // (500000 - 400000) x 100 / 400000 = 25.0
        MetricValueDTO change = metric(heatmap, "33139", "priceChange12m");
        assertThat(change.getValue()).isEqualByComparingTo("25.0");
        assertThat(change.getPreviousValue()).isEqualByComparingTo("400000");
        assertThat(change.getPreviousPeriodStart()).isEqualTo(LocalDate.of(2025, 10, 1));
        assertThat(change.getPreviousPeriodEnd()).isEqualTo(LocalDate.of(2025, 10, 31));

        MetricValueDTO rent = metric(heatmap, "33139", "rent");
        assertThat(rent.getValue()).isEqualByComparingTo("2500");
        assertThat(rent.getUnit()).isEqualTo("USD_PER_MONTH");
        assertThat(rent.getSource()).isEqualTo(RENTS);

        // 2500 x 12 x 100 / 500000 = 6.00
        MetricValueDTO yield = metric(heatmap, "33139", "grossYield");
        assertThat(yield.getStatus()).isEqualTo(MapHeatmapDTO.STATUS_AVAILABLE);
        assertThat(yield.getValue()).isEqualByComparingTo("6.00");
        assertThat(yield.getSource()).isEqualTo(A);
        assertThat(yield.getRentSource()).isEqualTo(RENTS);
        assertThat(yield.getRentType()).isEqualTo("ASKING");
        assertThat(yield.getPeriodStart()).isEqualTo(LocalDate.of(2026, 10, 1));
        assertThat(yield.getRentPeriodStart()).isEqualTo(LocalDate.of(2026, 10, 1));
        assertThat(heatmap.getMessage()).isNull();
    }

    @Test
    @DisplayName("Fewer than 10 reported active listings: prices and change INSUFFICIENT_DATA; no count: figures kept")
    void tooFewListings() {
        listings(A, month("33130", 9, "300000", "250", 100, "280000"),
                month("33139", null, "800000", "500", null, "700000"));

        MapHeatmapDTO heatmap = service.getHeatmap(MIAMI_DADE, null);

        MetricValueDTO price = metric(heatmap, "33130", "price");
        assertThat(price.getStatus()).isEqualTo(MapHeatmapDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(price.getValue()).isNull();
        assertThat(price.getSampleSize()).isEqualTo(9);
        assertThat(price.getStatusReason()).isEqualTo("9 active listings in 2026-10, at least 10 are needed");
        assertThat(metric(heatmap, "33130", "pricePerSqft").getStatus())
                .isEqualTo(MapHeatmapDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(metric(heatmap, "33130", "priceChange12m").getStatus())
                .isEqualTo(MapHeatmapDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(metric(heatmap, "33130", "activeListings").getValue()).isEqualByComparingTo("9");
        assertThat(metric(heatmap, "33130", "grossYield").getStatus()).isEqualTo(MapHeatmapDTO.STATUS_NO_DATA);

        // no active listing count in either month: the provider's figures are taken as is (SCRUM-135, SCRUM-217)
        MetricValueDTO unknownCount = metric(heatmap, "33139", "price");
        assertThat(unknownCount.getStatus()).isEqualTo(MapHeatmapDTO.STATUS_AVAILABLE);
        assertThat(unknownCount.getValue()).isEqualByComparingTo("800000");
        assertThat(unknownCount.getSampleSize()).isNull();
        assertThat(metric(heatmap, "33139", "pricePerSqft").getValue()).isEqualByComparingTo("500");
        // (800000 - 700000) x 100 / 700000 = 14.29 -> 14.3
        assertThat(metric(heatmap, "33139", "priceChange12m").getValue()).isEqualByComparingTo("14.3");
        assertThat(metric(heatmap, "33139", "activeListings").getStatus()).isEqualTo(MapHeatmapDTO.STATUS_NO_DATA);
    }

    @Test
    @DisplayName("Price change: INSUFFICIENT_DATA without the month a year earlier, or with too few listings in it")
    void priceChangeNeedsTheYearEarlierMonth() {
        listings(A, month("33130", 50, "300000", "250", null, null),
                month("33139", 50, "800000", "500", 4, "700000"));

        MapHeatmapDTO heatmap = service.getHeatmap(MIAMI_DADE, null);

        MetricValueDTO noPrevious = metric(heatmap, "33130", "priceChange12m");
        assertThat(noPrevious.getStatus()).isEqualTo(MapHeatmapDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(noPrevious.getStatusReason()).isEqualTo("No PROV_A listing figures for 2025-10 to compare 2026-10 with");
        assertThat(noPrevious.getPreviousPeriodStart()).isEqualTo(LocalDate.of(2025, 10, 1));
        assertThat(metric(heatmap, "33130", "price").getStatus()).isEqualTo(MapHeatmapDTO.STATUS_AVAILABLE);

        MetricValueDTO fewPrevious = metric(heatmap, "33139", "priceChange12m");
        assertThat(fewPrevious.getStatus()).isEqualTo(MapHeatmapDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(fewPrevious.getStatusReason()).isEqualTo("4 active listings in 2025-10, at least 10 are needed");
        assertThat(fewPrevious.getPreviousValue()).isEqualByComparingTo("700000");
    }

    @Test
    @DisplayName("A figure the provider did not give is NO_DATA naming the provider, the ZIP and the month")
    void figureNotReported() {
        listings(A, month("33139", 50, null, null, 50, "700000"));

        MapHeatmapDTO heatmap = service.getHeatmap(MIAMI_DADE, null);

        assertThat(metric(heatmap, "33139", "price").getStatusReason())
                .isEqualTo("PROV_A does not report the median asking price of ZIP 33139 for 2026-10");
        assertThat(metric(heatmap, "33139", "pricePerSqft").getStatusReason())
                .isEqualTo("PROV_A does not report the median asking price per square foot of ZIP 33139 for 2026-10");
        assertThat(metric(heatmap, "33139", "priceChange12m").getStatus()).isEqualTo(MapHeatmapDTO.STATUS_NO_DATA);
        assertThat(metric(heatmap, "33139", "activeListings").getValue()).isEqualByComparingTo("50");
    }

    @Test
    @DisplayName("Gross yield: NO_DATA without a rent, INSUFFICIENT_DATA when the price is, each with its reason")
    void grossYieldNeedsBothParts() {
        listings(A, month("33130", 50, "400000", "300", null, null), month("33139", 5, "900000", "700", null, null));
        rents(rent("33139", "4000"));

        MapHeatmapDTO heatmap = service.getHeatmap(MIAMI_DADE, null);

        MetricValueDTO noRent = metric(heatmap, "33130", "grossYield");
        assertThat(noRent.getStatus()).isEqualTo(MapHeatmapDTO.STATUS_NO_DATA);
        assertThat(noRent.getStatusReason()).isEqualTo("Needs the median rent: No actual monthly median rent of all "
                + "home sizes over one calendar month from RENT_PROV (ASKING) for ZIP 33130");
        MetricValueDTO fewListings = metric(heatmap, "33139", "grossYield");
        assertThat(fewListings.getStatus()).isEqualTo(MapHeatmapDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(fewListings.getStatusReason())
                .isEqualTo("Needs the median asking price: 5 active listings in 2026-10, at least 10 are needed");
        assertThat(metric(heatmap, "33139", "rent").getStatus()).isEqualTo(MapHeatmapDTO.STATUS_AVAILABLE);
    }

    @Test
    @DisplayName("Rent behind fewer than 10 reported listings, leases or units: rent and yield INSUFFICIENT_DATA")
    void tooSmallRentSample() {
        listings(A, month("33130", 50, "400000", "300", null, null), month("33139", 5, "500000", "400", null, null));
        rents(rent("33130", "2000", OCT_2026, 9), rent("33139", "2500", OCT_2026, 4));

        MapHeatmapDTO heatmap = service.getHeatmap(MIAMI_DADE, null);

        MetricValueDTO rent = metric(heatmap, "33130", "rent");
        assertThat(rent.getStatus()).isEqualTo(MapHeatmapDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(rent.getValue()).isNull();
        assertThat(rent.getSampleSize()).isEqualTo(9);
        assertThat(rent.getPeriodStart()).isEqualTo(LocalDate.of(2026, 10, 1));
        assertThat(rent.getStatusReason())
                .isEqualTo("9 listings, leases or survey units behind the median rent of 2026-10, at least 10 are needed");
        MetricValueDTO yield = metric(heatmap, "33130", "grossYield");
        assertThat(yield.getStatus()).isEqualTo(MapHeatmapDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(yield.getStatusReason()).isEqualTo("Needs the median rent: 9 listings, leases or survey units "
                + "behind the median rent of 2026-10, at least 10 are needed");
        assertThat(metric(heatmap, "33130", "price").getStatus()).isEqualTo(MapHeatmapDTO.STATUS_AVAILABLE);

        // rent and price both too thin: the rent is named, as in the area summary
        assertThat(metric(heatmap, "33139", "grossYield").getStatusReason()).startsWith("Needs the median rent: 4 ");
        assertThat(heatmap.getLegend().get("rent").getAvailable()).isZero();
    }

    @Test
    @DisplayName("Rent without a sample count: the provider's figure is taken as is")
    void rentWithoutSampleCount() {
        listings(A, month("33130", 50, "400000", "300", null, null));
        rents(rent("33130", "2000", OCT_2026, null), rent("33139", "2500", OCT_2026, 10));

        MapHeatmapDTO heatmap = service.getHeatmap(MIAMI_DADE, null);

        MetricValueDTO noCount = metric(heatmap, "33130", "rent");
        assertThat(noCount.getStatus()).isEqualTo(MapHeatmapDTO.STATUS_AVAILABLE);
        assertThat(noCount.getSampleSize()).isNull();
        // 2000 x 12 x 100 / 400000 = 6.00
        assertThat(metric(heatmap, "33130", "grossYield").getValue()).isEqualByComparingTo("6.00");
        MetricValueDTO ten = metric(heatmap, "33139", "rent");
        assertThat(ten.getStatus()).isEqualTo(MapHeatmapDTO.STATUS_AVAILABLE);
        assertThat(ten.getSampleSize()).isEqualTo(10);
    }

    @Test
    @DisplayName("Gross yield: INSUFFICIENT_DATA when the rent month and the price month are more than 12 months apart")
    void grossYieldMonthsApart() {
        listings(A, month("33130", 50, "400000", "300", null, null), month("33139", 50, "500000", "400", null, null));
        rents(rent("33130", "2000", YearMonth.of(2025, 9), 40), rent("33139", "2500", OCT_2025, 40));

        MapHeatmapDTO heatmap = service.getHeatmap(MIAMI_DADE, null);

        MetricValueDTO tooFar = metric(heatmap, "33130", "grossYield");
        assertThat(tooFar.getStatus()).isEqualTo(MapHeatmapDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(tooFar.getStatusReason()).isEqualTo("The newest rent (2025-09) and the newest asking price "
                + "(2026-10) are 13 months apart, at most 12 are allowed");
        assertThat(tooFar.getRentPeriodStart()).isEqualTo(LocalDate.of(2025, 9, 1));
        assertThat(metric(heatmap, "33130", "rent").getStatus()).isEqualTo(MapHeatmapDTO.STATUS_AVAILABLE);

        // exactly 12 months apart is allowed: 2500 x 12 x 100 / 500000 = 6.00
        MetricValueDTO yearApart = metric(heatmap, "33139", "grossYield");
        assertThat(yearApart.getStatus()).isEqualTo(MapHeatmapDTO.STATUS_AVAILABLE);
        assertThat(yearApart.getValue()).isEqualByComparingTo("6.00");
    }

    @Test
    @DisplayName("Legend: smallest and largest AVAILABLE value per metric; INSUFFICIENT values are left out")
    void legend() {
        listings(A, month("33130", 50, "400000", "300", 50, "500000"), month("33139", 5, "2000000", "900", null, null));
        rents(rent("33130", "2000"), rent("33139", "6000"));

        MapHeatmapDTO heatmap = service.getHeatmap(MIAMI_DADE, null);

        assertThat(heatmap.getLegend().get("price")).isEqualTo(new LegendDTO("USD", new BigDecimal("400000"),
                new BigDecimal("400000"), 1));
        assertThat(heatmap.getLegend().get("activeListings")).isEqualTo(new LegendDTO("COUNT", BigDecimal.valueOf(5),
                BigDecimal.valueOf(50), 2));
        // (400000 - 500000) x 100 / 500000 = -20.0
        assertThat(heatmap.getLegend().get("priceChange12m").getMin()).isEqualByComparingTo("-20.0");
        assertThat(heatmap.getLegend().get("rent")).isEqualTo(new LegendDTO("USD_PER_MONTH", new BigDecimal("2000"),
                new BigDecimal("6000"), 2));
        // 2000 x 12 x 100 / 400000 = 6.00; 33139's price is INSUFFICIENT_DATA
        assertThat(heatmap.getLegend().get("grossYield").getAvailable()).isEqualTo(1);
        assertThat(heatmap.getLegend().get("grossYield").getMax()).isEqualByComparingTo("6.00");
    }

    // ---------------------------------------------------------------- sales (SCRUM-221)

    @Test
    @DisplayName("Sale values of the county's window: AVAILABLE from 10 sales, with the window, source and sample")
    void availableSaleValues() {
        // August 2026 has 1 county sale against 70 a month before: incomplete, so the window ends in July
        Map<YearMonth, Integer> county = months(YearMonth.of(2025, 7), JUL_2026, 70);
        county.put(AUG_2026, 1);
        sales(SALES, 2, county, AUG_2026, JUL_2026, YearMonth.of(2026, 6));
        when(reader.saleWindows(MIAMI_DADE, SALES, JUL_2026.atEndOfMonth())).thenReturn(List.of(
                window("33139", JUL_2026, 40, "500000", "350.25"), window("33130", JUL_2026, 10, "300000", null)));
        when(reader.saleWindows(MIAMI_DADE, SALES, JUL_2025.atEndOfMonth()))
                .thenReturn(List.of(window("33139", JUL_2025, 30, "400000", "300")));

        MapHeatmapDTO heatmap = service.getHeatmap(MIAMI_DADE, null);

        assertThat(heatmap.getSources().getSale()).isEqualTo(SALES);
        assertThat(heatmap.getSources().getSaleZips()).isEqualTo(2);
        assertThat(heatmap.getSources().getOtherSaleSources()).isEmpty();
        assertThat(heatmap.getSources().getSaleWindowStart()).isEqualTo(LocalDate.of(2026, 5, 1));
        assertThat(heatmap.getSources().getSaleWindowEnd()).isEqualTo(LocalDate.of(2026, 7, 31));
        // the completeness is read from the 1-month rows of the same sales
        verify(reader).countySaleMonths(MIAMI_DADE, MONTHLY_SALES);
        verify(reader, never()).saleWindows(MIAMI_DADE, SALES, AUG_2026.atEndOfMonth());

        MetricValueDTO price = metric(heatmap, "33139", "salePrice");
        assertThat(price.getStatus()).isEqualTo(MapHeatmapDTO.STATUS_AVAILABLE);
        assertThat(price.getValue()).isEqualByComparingTo("500000");
        assertThat(price.getUnit()).isEqualTo("USD");
        assertThat(price.getSource()).isEqualTo(SALES);
        assertThat(price.getPeriodStart()).isEqualTo(LocalDate.of(2026, 5, 1));
        assertThat(price.getPeriodEnd()).isEqualTo(LocalDate.of(2026, 7, 31));
        assertThat(price.getSampleSize()).isEqualTo(40);
        assertThat(metric(heatmap, "33139", "salePricePerSqft").getValue()).isEqualByComparingTo("350.25");
        assertThat(metric(heatmap, "33139", "salePricePerSqft").getUnit()).isEqualTo("USD_PER_SQFT");
        assertThat(metric(heatmap, "33139", "homesSold").getValue()).isEqualByComparingTo("40");

        // (500000 - 400000) x 100 / 400000 = 25.0
        MetricValueDTO change = metric(heatmap, "33139", "salePriceChange12m");
        assertThat(change.getStatus()).isEqualTo(MapHeatmapDTO.STATUS_AVAILABLE);
        assertThat(change.getValue()).isEqualByComparingTo("25.0");
        assertThat(change.getPreviousValue()).isEqualByComparingTo("400000");
        assertThat(change.getPreviousPeriodStart()).isEqualTo(LocalDate.of(2025, 5, 1));
        assertThat(change.getPreviousPeriodEnd()).isEqualTo(LocalDate.of(2025, 7, 31));

        // exactly 10 sales is enough; a price per sqft the source did not give is NO_DATA
        assertThat(metric(heatmap, "33130", "salePrice").getStatus()).isEqualTo(MapHeatmapDTO.STATUS_AVAILABLE);
        assertThat(metric(heatmap, "33130", "salePricePerSqft").getStatusReason()).isEqualTo(SALES + " does not "
                + "report the median sale price per square foot of ZIP 33130 for 2026-05..2026-07");
        assertThat(metric(heatmap, "33130", "salePriceChange12m").getStatusReason()).isEqualTo("No sale recorded by "
                + SALES + " for ZIP 33130 in 2025-05..2025-07 to compare with");
        assertThat(heatmap.getLegend().get("salePrice")).isEqualTo(new LegendDTO("USD", new BigDecimal("300000"),
                new BigDecimal("500000"), 2));
        assertThat(heatmap.getMessage()).isNull();
    }

    @Test
    @DisplayName("Fewer than 10 sales: prices and change INSUFFICIENT_DATA, homes sold still given; none: NO_DATA")
    void tooFewSales() {
        sales(SALES, 1, months(YearMonth.of(2025, 8), JUL_2026, 70), JUL_2026);
        when(reader.saleWindows(MIAMI_DADE, SALES, JUL_2026.atEndOfMonth()))
                .thenReturn(List.of(window("33139", JUL_2026, 9, "450000", "300")));
        when(reader.saleWindows(MIAMI_DADE, SALES, JUL_2025.atEndOfMonth()))
                .thenReturn(List.of(window("33139", JUL_2025, 40, "400000", "280")));

        MapHeatmapDTO heatmap = service.getHeatmap(MIAMI_DADE, null);

        MetricValueDTO price = metric(heatmap, "33139", "salePrice");
        assertThat(price.getStatus()).isEqualTo(MapHeatmapDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(price.getValue()).isNull();
        assertThat(price.getSampleSize()).isEqualTo(9);
        assertThat(price.getStatusReason()).isEqualTo("9 sales in 2026-05..2026-07, at least 10 are needed");
        assertThat(metric(heatmap, "33139", "salePricePerSqft").getStatus())
                .isEqualTo(MapHeatmapDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(metric(heatmap, "33139", "salePriceChange12m").getStatus())
                .isEqualTo(MapHeatmapDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(metric(heatmap, "33139", "homesSold").getStatus()).isEqualTo(MapHeatmapDTO.STATUS_AVAILABLE);
        assertThat(metric(heatmap, "33139", "homesSold").getValue()).isEqualByComparingTo("9");

        // no sale in the window: NO_DATA naming the source, the ZIP and the window, never 0
        MetricValueDTO none = metric(heatmap, "33130", "homesSold");
        assertThat(none.getStatus()).isEqualTo(MapHeatmapDTO.STATUS_NO_DATA);
        assertThat(none.getValue()).isNull();
        assertThat(none.getStatusReason()).isEqualTo("No sale recorded by " + SALES + " for ZIP 33130 in "
                + "2026-05..2026-07");
        assertThat(heatmap.getLegend().get("salePrice").getAvailable()).isZero();
    }

    @Test
    @DisplayName("Sale change: INSUFFICIENT_DATA when the window one year earlier has fewer than 10 sales")
    void saleChangeNeedsEnoughSalesAYearEarlier() {
        sales(SALES, 1, Map.of(), JUL_2026);
        when(reader.saleWindows(MIAMI_DADE, SALES, JUL_2026.atEndOfMonth()))
                .thenReturn(List.of(window("33139", JUL_2026, 25, "450000", "300")));
        when(reader.saleWindows(MIAMI_DADE, SALES, JUL_2025.atEndOfMonth()))
                .thenReturn(List.of(window("33139", JUL_2025, 4, "400000", "280")));

        MapHeatmapDTO heatmap = service.getHeatmap(MIAMI_DADE, null);

        MetricValueDTO change = metric(heatmap, "33139", "salePriceChange12m");
        assertThat(change.getStatus()).isEqualTo(MapHeatmapDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(change.getStatusReason()).isEqualTo("4 sales in 2025-05..2025-07, at least 10 are needed");
        assertThat(change.getPreviousValue()).isEqualByComparingTo("400000");
        assertThat(metric(heatmap, "33139", "salePrice").getStatus()).isEqualTo(MapHeatmapDTO.STATUS_AVAILABLE);
    }

    @Test
    @DisplayName("The window never ends in the current month, even when that month looks complete")
    void windowEndsBeforeTheCurrentMonth() {
        sales(SALES, 1, months(YearMonth.of(2025, 8), YearMonth.of(2026, 9), 70), YearMonth.of(2026, 9), AUG_2026);
        when(reader.saleWindows(MIAMI_DADE, SALES, AUG_2026.atEndOfMonth()))
                .thenReturn(List.of(window("33139", AUG_2026, 30, "500000", "300")));

        MapHeatmapDTO heatmap = service.getHeatmap(MIAMI_DADE, null);

        assertThat(heatmap.getSources().getSaleWindowStart()).isEqualTo(LocalDate.of(2026, 6, 1));
        assertThat(heatmap.getSources().getSaleWindowEnd()).isEqualTo(LocalDate.of(2026, 8, 31));
        assertThat(metric(heatmap, "33139", "salePrice").getValue()).isEqualByComparingTo("500000");
        verify(reader, never()).saleWindows(MIAMI_DADE, SALES, LocalDate.of(2026, 9, 30));
    }

    @Test
    @DisplayName("No window ends on a complete month before the current one: sale values NO_DATA, nothing read")
    void noCompleteWindow() {
        Map<YearMonth, Integer> county = months(YearMonth.of(2025, 8), JUL_2026, 70);
        county.put(AUG_2026, 2);
        sales(SALES, 2, county, YearMonth.of(2026, 9), AUG_2026);

        MapHeatmapDTO heatmap = service.getHeatmap(MIAMI_DADE, null);

        assertThat(heatmap.getSources().getSale()).isEqualTo(SALES);
        assertThat(heatmap.getSources().getSaleWindowStart()).isNull();
        assertThat(heatmap.getSources().getSaleWindowEnd()).isNull();
        MetricValueDTO price = metric(heatmap, "33139", "salePrice");
        assertThat(price.getStatus()).isEqualTo(MapHeatmapDTO.STATUS_NO_DATA);
        assertThat(price.getStatusReason()).isEqualTo("No 3-month sale window from " + SALES + " ends on a complete "
                + "month before 2026-09 for the ZIPs of Miami-Dade, FL");
        verify(reader, never()).saleWindows(anyString(), anyString(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("saleSource given in any case: that source only; a ZIP it lacks is never filled from another")
    void requestedSaleSourceNeverMixed() {
        when(reader.saleSources(MIAMI_DADE)).thenReturn(List.of(new SourceCoverage("WIDE_3M", null, 2),
                new SourceCoverage("NARROW_3M", null, 1)));
        when(reader.saleWindowEnds(MIAMI_DADE, "NARROW_3M")).thenReturn(List.of(JUL_2026.atEndOfMonth()));
        when(reader.countySaleMonths(MIAMI_DADE, "NARROW_3M")).thenReturn(List.of());
        when(reader.saleWindows(MIAMI_DADE, "NARROW_3M", JUL_2026.atEndOfMonth()))
                .thenReturn(List.of(window("33139", JUL_2026, 20, "610000", "410")));

        MapHeatmapDTO heatmap = service.getHeatmap(MIAMI_DADE, null, " narrow_3m ");

        assertThat(heatmap.getSources().getSale()).isEqualTo("NARROW_3M");
        assertThat(heatmap.getSources().getSaleZips()).isEqualTo(1);
        assertThat(heatmap.getSources().getOtherSaleSources()).containsExactly("WIDE_3M");
        assertThat(metric(heatmap, "33139", "salePrice").getSource()).isEqualTo("NARROW_3M");
        assertThat(metric(heatmap, "33139", "salePrice").getValue()).isEqualByComparingTo("610000");
        MetricValueDTO missing = metric(heatmap, "33130", "salePrice");
        assertThat(missing.getStatus()).isEqualTo(MapHeatmapDTO.STATUS_NO_DATA);
        assertThat(missing.getSource()).isEqualTo("NARROW_3M");
        assertThat(missing.getStatusReason()).isEqualTo("No sale recorded by NARROW_3M for ZIP 33130 in "
                + "2026-05..2026-07");
        verify(reader, never()).saleWindowEnds(MIAMI_DADE, "WIDE_3M");
        verify(reader, never()).saleWindows(MIAMI_DADE, "WIDE_3M", JUL_2026.atEndOfMonth());
    }

    @Test
    @DisplayName("No saleSource: the sale source covering the most ZIPs, on a tie the first by code")
    void widestSaleSource() {
        when(reader.saleSources(MIAMI_DADE)).thenReturn(List.of(new SourceCoverage("B_3M", null, 2),
                new SourceCoverage("A_3M", null, 2), new SourceCoverage("C_3M", null, 1)));

        MapHeatmapDTO heatmap = service.getHeatmap(MIAMI_DADE, null);

        assertThat(heatmap.getSources().getSale()).isEqualTo("A_3M");
        assertThat(heatmap.getSources().getOtherSaleSources()).containsExactly("B_3M", "C_3M");
        verify(reader, never()).saleWindowEnds(MIAMI_DADE, "B_3M");
    }

    @Test
    @DisplayName("Requested sale source without data: NO_DATA and a message naming what was asked")
    void requestedSaleSourceWithoutData() {
        MapHeatmapDTO heatmap = service.getHeatmap(MIAMI_DADE, null, "nothing_3m");

        assertThat(heatmap.getSources().getSale()).isEqualTo("NOTHING_3M");
        assertThat(metric(heatmap, "33139", "salePrice").getStatus()).isEqualTo(MapHeatmapDTO.STATUS_NO_DATA);
        assertThat(heatmap.getMessage()).isEqualTo("No ZIP-level listing, rent or sale evidence is available for the "
                + "ZIPs of Miami-Dade, FL (sales asked from NOTHING_3M)");
    }

    @Test
    @DisplayName("Complete month: at least half the median of the 12 months before, months without a row left out")
    void completeMonth() {
        YearMonth month = AUG_2026;
        // nothing before to compare with: complete
        assertThat(MapHeatmapServiceImpl.complete(month, Map.of())).isTrue();
        assertThat(MapHeatmapServiceImpl.complete(month, Map.of(month, 1))).isTrue();

        // twelve months of 70: half is 35
        Map<YearMonth, Integer> county = months(month.minusMonths(12), month.minusMonths(1), 70);
        county.put(month, 35);
        assertThat(MapHeatmapServiceImpl.complete(month, county)).isTrue();
        county.put(month, 34);
        assertThat(MapHeatmapServiceImpl.complete(month, county)).isFalse();
        // no row for the month itself: 0 sales
        county.remove(month);
        assertThat(MapHeatmapServiceImpl.complete(month, county)).isFalse();

        // only two months before with rows, 10 and 20: median 15, so 8 is complete and 7 is not
        Map<YearMonth, Integer> sparse = new HashMap<>(Map.of(month.minusMonths(1), 10, month.minusMonths(5), 20));
        sparse.put(month, 8);
        assertThat(MapHeatmapServiceImpl.complete(month, sparse)).isTrue();
        sparse.put(month, 7);
        assertThat(MapHeatmapServiceImpl.complete(month, sparse)).isFalse();
        // a month 13 months before is not looked at
        sparse.put(month.minusMonths(13), 1000);
        assertThat(MapHeatmapServiceImpl.complete(month, sparse)).isFalse();
    }

    @Test
    @DisplayName("The 3-month rows of our sales are checked with our 1-month rows; other sources with themselves")
    void monthlySource() {
        assertThat(MapHeatmapServiceImpl.monthlySource(JdbcRecordedSaleRepository.WINDOW_SOURCE))
                .isEqualTo(JdbcRecordedSaleRepository.SOURCE);
        assertThat(MapHeatmapServiceImpl.monthlySource("OTHER_3M")).isEqualTo("OTHER_3M");
    }
}

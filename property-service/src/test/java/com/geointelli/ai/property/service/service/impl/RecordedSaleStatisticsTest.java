package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.geointelli.ai.property.service.entity.MarketGeographyLevel;
import com.geointelli.ai.property.service.repository.RecordedSale;
import com.geointelli.ai.property.service.repository.RecordedSaleMonth;

/**
 * The 3-month windows of SCRUM-221: built from the raw prices of the window's sales, never from monthly medians, and
 * the 2 look-back months read before a chunk only fill the windows, so no sale is counted twice.
 */
class RecordedSaleStatisticsTest {

    private static final LocalDate RUN_DATE = LocalDate.of(2026, 12, 6);
    private static final SaleQualificationMapping MAPPING = SaleQualificationMapping.load();

    /** The chunk March-May 2024, read from January 2024 for its windows. */
    private static RecordedSaleStatistics chunk() {
        return new RecordedSaleStatistics(MAPPING, RUN_DATE, RecordedSaleRules.DEFAULT_PRICE_FLOOR,
                LocalDate.of(2024, 1, 1), LocalDate.of(2024, 3, 1));
    }

    /** A sale of Miami-Dade, ZIP 33139, 1,000 sq ft heated. */
    private static RecordedSale sale(String date, String code, String price) {
        return new RecordedSale(1L, LocalDate.parse(date), new BigDecimal(price), code, null, 10L, "12086", "0101",
                new BigDecimal("1000"), "33139", false, false);
    }

    private static void accept(RecordedSaleStatistics statistics, RecordedSale... sales) {
        for (RecordedSale sale : sales) statistics.accept(sale);
    }

    private static RecordedSaleMonth row(List<RecordedSaleMonth> rows, MarketGeographyLevel level, YearMonth month) {
        return rows.stream().filter(r -> r.level() == level && r.month().equals(month.atDay(1))).findFirst()
                .orElseThrow();
    }

    @Test
    @DisplayName("A window's figures come from its sales together: the median of all prices, not of monthly medians")
    void windowFromRawPrices() {
        RecordedSaleStatistics statistics = chunk();
        accept(statistics, sale("2024-01-10", "Q", "100000"), sale("2024-02-10", "Q", "200000"),
                sale("2024-02-11", "Q", "900000"), sale("2024-03-05", "Q", "300000"));

        List<RecordedSaleMonth> windows = statistics.windows(YearMonth.of(2024, 3), YearMonth.of(2024, 3));

        assertThat(windows).hasSize(2);
        RecordedSaleMonth county = row(windows, MarketGeographyLevel.COUNTY, YearMonth.of(2024, 3));
        assertThat(county.code()).isEqualTo("12086");
        assertThat(county.countyId()).isEqualTo(10L);
        assertThat(county.saleCount()).isEqualTo(4);
        // 100000, 200000, 300000, 900000: (200000 + 300000) / 2; the monthly medians 100000, 550000, 300000 give 300000
        assertThat(county.medianPrice()).isEqualByComparingTo("250000.00");
        // (100000 + 200000 + 900000 + 300000) / 4
        assertThat(county.averagePrice()).isEqualByComparingTo("375000.00");
        assertThat(county.medianPricePerSqft()).isEqualByComparingTo("250.00");
        RecordedSaleMonth zip = row(windows, MarketGeographyLevel.ZIP, YearMonth.of(2024, 3));
        assertThat(zip.code()).isEqualTo("33139");
        assertThat(zip.saleCount()).isEqualTo(4);
    }

    @Test
    @DisplayName("One row per level for each window ending in the asked months, from the month and the 2 before")
    void windowsOfTheChunk() {
        RecordedSaleStatistics statistics = chunk();
        accept(statistics, sale("2024-01-10", "Q", "100000"), sale("2024-02-10", "Q", "200000"),
                sale("2024-02-11", "Q", "900000"), sale("2024-03-05", "Q", "300000"));

        List<RecordedSaleMonth> windows = statistics.windows(YearMonth.of(2024, 3), YearMonth.of(2024, 5));

        // ending March (January-March), April (February-April) and May (March-May); none ending in the look-back
        assertThat(windows).extracting(RecordedSaleMonth::month).containsOnly(LocalDate.of(2024, 3, 1),
                LocalDate.of(2024, 4, 1), LocalDate.of(2024, 5, 1));
        assertThat(windows).hasSize(6);
        RecordedSaleMonth april = row(windows, MarketGeographyLevel.ZIP, YearMonth.of(2024, 4));
        assertThat(april.saleCount()).isEqualTo(3);
        assertThat(april.medianPrice()).isEqualByComparingTo("300000.00");
        RecordedSaleMonth may = row(windows, MarketGeographyLevel.ZIP, YearMonth.of(2024, 5));
        assertThat(may.saleCount()).isEqualTo(1);
        assertThat(may.medianPrice()).isEqualByComparingTo("300000.00");
    }

    @Test
    @DisplayName("Look-back sales give no monthly row and are not counted; excluded ones are ignored")
    void lookBackNotCounted() {
        RecordedSaleStatistics statistics = chunk();
        accept(statistics, sale("2024-01-10", "Q", "100000"), sale("2024-01-20", "U", "100"),
                sale("2024-03-05", "Q", "300000"), sale("2024-03-06", "U", "100"));

        assertThat(statistics.read()).isEqualTo(2);
        assertThat(statistics.qualified()).isEqualTo(1);
        assertThat(statistics.excluded()).isEqualTo(1);
        assertThat(statistics.exclusions().values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(1);
        List<RecordedSaleMonth> months = statistics.months();
        assertThat(months).hasSize(2);
        assertThat(months).allSatisfy(m -> {
            assertThat(m.month()).isEqualTo(LocalDate.of(2024, 3, 1));
            assertThat(m.saleCount()).isEqualTo(1);
        });
        // the look-back sale is in the March window, the excluded ones are not
        assertThat(row(statistics.windows(YearMonth.of(2024, 3), YearMonth.of(2024, 3)), MarketGeographyLevel.ZIP,
                YearMonth.of(2024, 3)).saleCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("Without a look-back (3-argument constructor) every sale read is counted and gives monthly rows")
    void withoutLookBack() {
        RecordedSaleStatistics statistics = new RecordedSaleStatistics(MAPPING, RUN_DATE,
                RecordedSaleRules.DEFAULT_PRICE_FLOOR);
        accept(statistics, sale("2024-01-10", "Q", "100000"), sale("2024-03-05", "Q", "300000"));

        assertThat(statistics.read()).isEqualTo(2);
        assertThat(statistics.months()).extracting(RecordedSaleMonth::month)
                .containsOnly(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 3, 1));
    }

    @Test
    @DisplayName("No qualified sale: no window row")
    void noWindowWithoutSales() {
        RecordedSaleStatistics statistics = chunk();
        accept(statistics, sale("2024-03-06", "U", "100"));

        assertThat(statistics.windows(YearMonth.of(2024, 3), YearMonth.of(2024, 5))).isEmpty();
    }
}

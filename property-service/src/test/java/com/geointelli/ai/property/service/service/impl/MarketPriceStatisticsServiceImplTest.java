package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import com.geointelli.ai.property.service.dto.MarketPriceStatisticsDTO;
import com.geointelli.ai.property.service.dto.MarketPriceStatisticsDTO.ListingStatisticsDTO;
import com.geointelli.ai.property.service.dto.MarketPriceStatisticsDTO.RentStatisticsDTO;
import com.geointelli.ai.property.service.dto.MarketPriceStatisticsDTO.SalesStatisticsDTO;
import com.geointelli.ai.property.service.entity.MarketEvidenceObservation;
import com.geointelli.ai.property.service.entity.MarketEvidenceType;
import com.geointelli.ai.property.service.entity.MarketGeographyLevel;
import com.geointelli.ai.property.service.entity.MarketObservationKind;
import com.geointelli.ai.property.service.entity.RentEvidenceObservation;
import com.geointelli.ai.property.service.entity.RentEvidenceType;
import com.geointelli.ai.property.service.entity.RentGeographyLevel;
import com.geointelli.ai.property.service.entity.RentObservationKind;
import com.geointelli.ai.property.service.entity.RentPeriod;
import com.geointelli.ai.property.service.repository.MarketEvidenceObservationRepository;
import com.geointelli.ai.property.service.repository.RentEvidenceObservationRepository;

/**
 * Price and rent statistics (SCRUM-134) with both repositories mocked. The mocks answer like the real queries
 * (whole period inside the window for the period read, newest first for the market read), and every expected value
 * is worked out by hand from the rows of the test.
 */
class MarketPriceStatisticsServiceImplTest {

    private static final MarketGeographyLevel ZIP = MarketGeographyLevel.ZIP;
    private static final MarketGeographyLevel COUNTY = MarketGeographyLevel.COUNTY;
    private static final String MIAMI_DADE = "12086";
    private static final String MARATHON = "33050";
    private static final String A = "PROV_A";
    private static final String B = "PROV_B";
    private static final String RECORDED = "COUNTY_APPRAISER_SALES";
    private static final String WINDOWS = "COUNTY_APPRAISER_SALES_3M";

    private final MarketEvidenceObservationRepository observations = mock(MarketEvidenceObservationRepository.class);
    private final RentEvidenceObservationRepository rentObservations = mock(RentEvidenceObservationRepository.class);
    private final MarketPriceStatisticsServiceImpl service =
            new MarketPriceStatisticsServiceImpl(observations, rentObservations);

    private final List<MarketEvidenceObservation> marketRows = new ArrayList<>();
    private final List<RentEvidenceObservation> rentRows = new ArrayList<>();

    @BeforeEach
    void repositoriesAnswerLikeTheRealQueries() {
        when(observations.findInPeriod(any(), any(), any(), any())).thenAnswer(inv -> {
            MarketGeographyLevel level = inv.getArgument(0);
            String code = inv.getArgument(1);
            LocalDate from = inv.getArgument(2);
            LocalDate to = inv.getArgument(3);
            return marketRows.stream()
                    .filter(o -> o.getGeographyLevel() == level && o.getGeographyCode().equals(code))
                    .filter(o -> !o.getPeriodStart().isBefore(from) && !o.getPeriodEnd().isAfter(to))
                    .sorted(Comparator.comparing(MarketEvidenceObservation::getPeriodStart)
                            .thenComparing(MarketEvidenceObservation::getPeriodEnd)
                            .thenComparing(MarketEvidenceObservation::getEvidenceType)
                            .thenComparing(MarketEvidenceObservation::getSource))
                    .toList();
        });
        when(observations.findMarket(any(), any(), isNull(), any(), isNull(), isNull(), any(Pageable.class)))
                .thenAnswer(inv -> {
                    MarketGeographyLevel level = inv.getArgument(0);
                    String code = inv.getArgument(1);
                    String source = inv.getArgument(3);
                    Pageable page = inv.getArgument(6);
                    List<MarketEvidenceObservation> all = marketRows.stream()
                            .filter(o -> o.getGeographyLevel() == level && o.getGeographyCode().equals(code))
                            .filter(o -> source == null || source.equals(o.getSource()))
                            .sorted(Comparator.comparing(MarketEvidenceObservation::getPeriodStart).reversed()
                                    .thenComparing(MarketEvidenceObservation::getEvidenceType)
                                    .thenComparing(MarketEvidenceObservation::getSource))
                            .toList();
                    int start = (int) Math.min(page.getOffset(), all.size());
                    int end = Math.min(start + page.getPageSize(), all.size());
                    return new PageImpl<>(all.subList(start, end), page, all.size());
                });
        when(rentObservations.findGeography(any(), any(), isNull(), isNull(), isNull(), any(), any(),
                any(Pageable.class))).thenAnswer(inv -> {
                    RentGeographyLevel level = inv.getArgument(0);
                    String code = inv.getArgument(1);
                    LocalDate from = inv.getArgument(5);
                    LocalDate to = inv.getArgument(6);
                    List<RentEvidenceObservation> found = rentRows.stream()
                            .filter(o -> o.getGeographyLevel() == level && o.getGeographyCode().equals(code))
                            .filter(o -> from == null || !o.getPeriodEnd().isBefore(from))
                            .filter(o -> to == null || !o.getPeriodStart().isAfter(to))
                            .toList();
                    return (Page<RentEvidenceObservation>) new PageImpl<>(found);
                });
        when(rentObservations.findObservation(any(), any(), any(), any(), any(), any(), any(), isNull()))
                .thenAnswer(inv -> rentRows.stream()
                        .filter(o -> o.getSource().equals(inv.getArgument(0)))
                        .filter(o -> o.getEvidenceType() == inv.getArgument(1))
                        .filter(o -> o.getGeographyLevel() == inv.getArgument(2))
                        .filter(o -> o.getGeographyCode().equals(inv.getArgument(3)))
                        .filter(o -> o.getPeriodStart().equals(inv.getArgument(4)))
                        .filter(o -> o.getPeriodEnd().equals(inv.getArgument(5)))
                        .filter(o -> o.getRentPeriod() == inv.getArgument(6))
                        .filter(o -> o.getBedrooms() == null)
                        .findFirst());
    }

    // ---------------------------------------------------------------- rows

    private MarketEvidenceObservation row(String source, MarketEvidenceType type, MarketGeographyLevel level,
            String code, LocalDate start, LocalDate end, MarketObservationKind kind) {
        MarketEvidenceObservation o = new MarketEvidenceObservation();
        o.setSource(source);
        o.setEvidenceType(type);
        o.setObservationKind(kind);
        o.setGeographyLevel(level);
        o.setGeographyCode(code);
        o.setGeographyName("Test market");
        o.setPeriodStart(start);
        o.setPeriodEnd(end);
        marketRows.add(o);
        return o;
    }

    private MarketEvidenceObservation sale(String source, MarketGeographyLevel level, String code, YearMonth month,
            Integer count, long median) {
        MarketEvidenceObservation o = row(source, MarketEvidenceType.SALE, level, code, month.atDay(1),
                month.atEndOfMonth(), MarketObservationKind.ACTUAL);
        o.setSaleCount(count);
        o.setMedianSalePrice(BigDecimal.valueOf(median));
        o.setMedianSalePricePerSqft(BigDecimal.valueOf(median / 1000));
        return o;
    }

    private MarketEvidenceObservation listing(String source, MarketGeographyLevel level, String code, YearMonth month,
            Integer active, long median) {
        MarketEvidenceObservation o = row(source, MarketEvidenceType.ASKING, level, code, month.atDay(1),
                month.atEndOfMonth(), MarketObservationKind.ACTUAL);
        o.setActiveListingCount(active);
        o.setNewListingCount(5);
        o.setMedianAskingPrice(BigDecimal.valueOf(median));
        o.setMedianDaysOnMarket(new BigDecimal("40"));
        return o;
    }

    /** One sale row per month from {@code first} to {@code last}, all with the same count and median. */
    private void sales(String source, String code, YearMonth first, YearMonth last, int count, long median) {
        for (YearMonth m = first; !m.isAfter(last); m = m.plusMonths(1)) {
            sale(source, COUNTY, code, m, count, median);
        }
    }

    private RentEvidenceObservation rent(String source, RentEvidenceType type, String start, String end,
            RentObservationKind kind, RentPeriod period, Short bedrooms, String median, Integer sample) {
        RentEvidenceObservation o = new RentEvidenceObservation();
        o.setSource(source);
        o.setEvidenceType(type);
        o.setGeographyLevel(RentGeographyLevel.ZIP);
        o.setGeographyCode("33141");
        o.setPeriodStart(LocalDate.parse(start));
        o.setPeriodEnd(LocalDate.parse(end));
        o.setObservationKind(kind);
        o.setRentPeriod(period);
        o.setBedrooms(bedrooms);
        o.setMedianRent(new BigDecimal(median));
        o.setSampleCount(sample);
        o.setCurrency("USD");
        rentRows.add(o);
        return o;
    }

    private MarketPriceStatisticsDTO county(String code, String source) {
        return service.getPriceStatistics(COUNTY, code, null, null, source, null);
    }

    // ---------------------------------------------------------------- input

    @Test
    @DisplayName("Invalid input is refused before any read")
    void invalidInput() {
        assertThatThrownBy(() -> service.getPriceStatistics(null, "33139", null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("level");
        assertThatThrownBy(() -> service.getPriceStatistics(ZIP, "33139", LocalDate.of(2026, 1, 1), null, null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("both");
        assertThatThrownBy(() -> service.getPriceStatistics(ZIP, "33139", LocalDate.of(2026, 2, 1),
                LocalDate.of(2026, 1, 1), null, null)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("before");
        assertThatThrownBy(() -> service.getPriceStatistics(ZIP, "3313", null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---------------------------------------------------------------- provider and default period

    @Test
    @DisplayName("Default: the provider with the most months, our recorded sales only listed, period on the provider")
    void recordedSalesAreNotChosenByDefault() {
        // provider A: Jan-Jun 2025; provider B: Mar-Jun 2025; our recorded sales: Jan 2025 - Nov 2026, more and newer
        sales(A, MIAMI_DADE, YearMonth.of(2025, 1), YearMonth.of(2025, 6), 2000, 600000);
        sales(B, MIAMI_DADE, YearMonth.of(2025, 3), YearMonth.of(2025, 6), 1800, 590000);
        for (YearMonth m = YearMonth.of(2025, 1); !m.isAfter(YearMonth.of(2025, 6)); m = m.plusMonths(1)) {
            listing(A, COUNTY, MIAMI_DADE, m, 9000, 650000);
        }
        sales(RECORDED, MIAMI_DADE, YearMonth.of(2025, 1), YearMonth.of(2026, 11), 2500, 610000);

        MarketPriceStatisticsDTO r = county(MIAMI_DADE, null);

        assertThat(r.isDefaultPeriod()).isTrue();
        assertThat(r.getPeriodFrom()).isEqualTo(LocalDate.of(2024, 7, 1));
        assertThat(r.getPeriodTo()).isEqualTo(LocalDate.of(2025, 6, 30));
        assertThat(r.getSales().getSource()).isEqualTo(A);
        assertThat(r.getSales().getMonths()).isEqualTo(6);
        assertThat(r.getSales().getSaleCount()).isEqualTo(12000);
        assertThat(r.getSales().getOtherSources()).containsExactly(RECORDED, B);
        assertThat(r.getListings().getSource()).isEqualTo(A);
        assertThat(r.getListings().getStatus()).isEqualTo(MarketPriceStatisticsDTO.STATUS_AVAILABLE);
    }

    @Test
    @DisplayName("Only our recorded sales: NO_DATA by default, naming them; AVAILABLE when asked for with source")
    void onlyRecordedSales() {
        sales(RECORDED, MIAMI_DADE, YearMonth.of(2026, 1), YearMonth.of(2026, 10), 2500, 610000);

        MarketPriceStatisticsDTO byDefault = county(MIAMI_DADE, null);
        assertThat(byDefault.getPeriodFrom()).isNull();
        assertThat(byDefault.getSales().getStatus()).isEqualTo(MarketPriceStatisticsDTO.STATUS_NO_DATA);
        assertThat(byDefault.getSales().getOtherSources()).containsExactly(RECORDED);
        assertThat(byDefault.getSales().getStatusReason()).contains(RECORDED).contains("source");
        assertThat(byDefault.getListings().getStatus()).isEqualTo(MarketPriceStatisticsDTO.STATUS_NO_DATA);

        MarketPriceStatisticsDTO asked = county(MIAMI_DADE, " county_appraiser_sales ");
        assertThat(asked.getPeriodFrom()).isEqualTo(LocalDate.of(2025, 11, 1));
        assertThat(asked.getPeriodTo()).isEqualTo(LocalDate.of(2026, 10, 31));
        assertThat(asked.getSales().getSource()).isEqualTo(RECORDED);
        assertThat(asked.getSales().getStatus()).isEqualTo(MarketPriceStatisticsDTO.STATUS_AVAILABLE);
        assertThat(asked.getSales().getMonths()).isEqualTo(10);
        assertThat(asked.getSales().getSaleCount()).isEqualTo(25000);
    }

    @Test
    @DisplayName("A requested provider places the default period on its own newest month")
    void requestedProviderAnchorsTheDefaultPeriod() {
        sales(A, MIAMI_DADE, YearMonth.of(2026, 1), YearMonth.of(2026, 6), 100, 500000);
        sales(B, MIAMI_DADE, YearMonth.of(2025, 1), YearMonth.of(2025, 4), 100, 400000);

        MarketPriceStatisticsDTO r = county(MIAMI_DADE, "prov_b");

        assertThat(r.getPeriodFrom()).isEqualTo(LocalDate.of(2024, 5, 1));
        assertThat(r.getPeriodTo()).isEqualTo(LocalDate.of(2025, 4, 30));
        assertThat(r.getSales().getSource()).isEqualTo(B);
        assertThat(r.getSales().getMonths()).isEqualTo(4);
    }

    @Test
    @DisplayName("Most months wins; on a tie the provider first in alphabetical order")
    void providerChoice() {
        sales(B, MIAMI_DADE, YearMonth.of(2026, 1), YearMonth.of(2026, 6), 100, 500000);
        sales(A, MIAMI_DADE, YearMonth.of(2026, 1), YearMonth.of(2026, 6), 100, 510000);
        assertThat(county(MIAMI_DADE, null).getSales().getSource()).isEqualTo(A);

        sale(B, COUNTY, MIAMI_DADE, YearMonth.of(2025, 12), 100, 490000);
        MarketPriceStatisticsDTO r = county(MIAMI_DADE, null);
        assertThat(r.getSales().getSource()).isEqualTo(B);
        assertThat(r.getSales().getMonths()).isEqualTo(7);
        assertThat(r.getSales().getOtherSources()).containsExactly(A);
    }

    // ---------------------------------------------------------------- months

    @Test
    @DisplayName("3-month windows are never months: no double counting, not offered as a provider")
    void threeMonthWindowsAreNotMonths() {
        sales(RECORDED, "12087", YearMonth.of(2026, 1), YearMonth.of(2026, 10), 100, 500000);
        for (YearMonth m = YearMonth.of(2026, 3); !m.isAfter(YearMonth.of(2026, 10)); m = m.plusMonths(1)) {
            MarketEvidenceObservation w = row(WINDOWS, MarketEvidenceType.SALE, COUNTY, "12087",
                    m.minusMonths(2).atDay(1), m.atEndOfMonth(), MarketObservationKind.ACTUAL);
            w.setSaleCount(300);
            w.setMedianSalePrice(BigDecimal.valueOf(500000));
        }
        LocalDate from = LocalDate.of(2026, 1, 1);
        LocalDate to = LocalDate.of(2026, 10, 31);

        MarketPriceStatisticsDTO monthly = service.getPriceStatistics(COUNTY, "12087", from, to, RECORDED, null);
        assertThat(monthly.getSales().getSaleCount()).isEqualTo(1000);
        assertThat(monthly.getSales().getMonths()).isEqualTo(10);
        assertThat(monthly.getSales().getOtherSources()).isEmpty();

        MarketPriceStatisticsDTO windows = service.getPriceStatistics(COUNTY, "12087", from, to, WINDOWS, null);
        assertThat(windows.getSales().getStatus()).isEqualTo(MarketPriceStatisticsDTO.STATUS_NO_DATA);
        assertThat(windows.getSales().getSaleCount()).isNull();
        assertThat(windows.getSales().getNonMonthlyExcluded()).isEqualTo(8);
        assertThat(windows.getSales().getStatusReason()).contains("8 observations of other periods");

        // with a provider present, the default ignores both of our sources and lists only the monthly one
        sales(A, "12087", YearMonth.of(2026, 1), YearMonth.of(2026, 6), 50, 480000);
        MarketPriceStatisticsDTO byDefault = service.getPriceStatistics(COUNTY, "12087", from, to, null, null);
        assertThat(byDefault.getSales().getSource()).isEqualTo(A);
        assertThat(byDefault.getSales().getOtherSources()).containsExactly(RECORDED);
    }

    @Test
    @DisplayName("Estimates and weekly figures of the chosen provider are counted and left out")
    void estimatesAndWeeksLeftOut() {
        sales(A, MIAMI_DADE, YearMonth.of(2026, 1), YearMonth.of(2026, 3), 100, 500000);
        MarketEvidenceObservation estimate = row(A, MarketEvidenceType.SALE, COUNTY, MIAMI_DADE,
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 3, 31), MarketObservationKind.ESTIMATE);
        estimate.setSaleCount(999);
        MarketEvidenceObservation week = row(A, MarketEvidenceType.SALE, COUNTY, MIAMI_DADE,
                LocalDate.of(2026, 2, 2), LocalDate.of(2026, 2, 8), MarketObservationKind.ACTUAL);
        week.setSaleCount(25);

        SalesStatisticsDTO s = county(MIAMI_DADE, null).getSales();

        assertThat(s.getMonths()).isEqualTo(3);
        assertThat(s.getSaleCount()).isEqualTo(300);
        assertThat(s.getEstimatesExcluded()).isEqualTo(1);
        assertThat(s.getNonMonthlyExcluded()).isEqualTo(1);
    }

    // ---------------------------------------------------------------- sales figures and samples

    @Test
    @DisplayName("A thin newest month never sets the latest price (ZIP 33050 as on RDS in December 2026)")
    void thinNewestMonthIsLeftOutOfThePrices() {
        // our recorded sales of ZIP 33050 as computed on RDS: November (8 sales) is still being recorded
        sale(RECORDED, ZIP, MARATHON, YearMonth.of(2026, 7), 24, 730000);
        sale(RECORDED, ZIP, MARATHON, YearMonth.of(2026, 8), 25, 950000);
        sale(RECORDED, ZIP, MARATHON, YearMonth.of(2026, 9), 25, 852000);
        sale(RECORDED, ZIP, MARATHON, YearMonth.of(2026, 10), 23, 1100000);
        sale(RECORDED, ZIP, MARATHON, YearMonth.of(2026, 11), 8, 1295000);

        SalesStatisticsDTO s = service.getPriceStatistics(ZIP, MARATHON, null, null, RECORDED, null).getSales();

        assertThat(s.getStatus()).isEqualTo(MarketPriceStatisticsDTO.STATUS_AVAILABLE);
        assertThat(s.getSaleCount()).isEqualTo(105);
        assertThat(s.getMonths()).isEqualTo(5);
        assertThat(s.getLatestPeriodEnd()).isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(s.getMonthsUnderMinimumSample()).isEqualTo(1);
        // before: November's 1,295,000 from 8 sales, +77.4 %
        assertThat(s.getLatestMonthStart()).isEqualTo(LocalDate.of(2026, 10, 1));
        assertThat(s.getLatestMonthSaleCount()).isEqualTo(23);
        assertThat(s.getLatestMedianSalePrice()).isEqualByComparingTo("1100000");
        assertThat(s.getLowestMonthlyMedianSalePrice()).isEqualByComparingTo("730000");
        assertThat(s.getHighestMonthlyMedianSalePrice()).isEqualByComparingTo("1100000");
        // (1100000 - 730000) / 730000 * 100 = 50.68... -> 50.7
        assertThat(s.getMedianSalePriceChangePercent()).isEqualByComparingTo("50.7");
    }

    @Test
    @DisplayName("INSUFFICIENT_DATA: too few months, too few sales, or no month with 10 sales of its own")
    void insufficientSales() {
        sales(A, "12001", YearMonth.of(2026, 1), YearMonth.of(2026, 2), 100, 500000);
        SalesStatisticsDTO twoMonths = county("12001", null).getSales();
        assertThat(twoMonths.getStatus()).isEqualTo(MarketPriceStatisticsDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(twoMonths.getStatusReason()).isEqualTo("2 months of data, at least 3 are needed");
        assertThat(twoMonths.getSaleCount()).isEqualTo(200);
        assertThat(twoMonths.getLatestMedianSalePrice()).isNull();

        sales(A, "12003", YearMonth.of(2026, 1), YearMonth.of(2026, 3), 3, 500000);
        SalesStatisticsDTO fewSales = county("12003", null).getSales();
        assertThat(fewSales.getStatusReason()).isEqualTo("9 recorded sales, at least 10 are needed");

        sales(A, "12005", YearMonth.of(2026, 1), YearMonth.of(2026, 4), 5, 500000);
        SalesStatisticsDTO thinMonths = county("12005", null).getSales();
        assertThat(thinMonths.getStatus()).isEqualTo(MarketPriceStatisticsDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(thinMonths.getSaleCount()).isEqualTo(20);
        assertThat(thinMonths.getStatusReason()).isEqualTo("No month has at least 10 recorded sales of its own");
        assertThat(thinMonths.getMonthsUnderMinimumSample()).isEqualTo(4);
        assertThat(thinMonths.getLatestMedianSalePrice()).isNull();

        sales(A, "12007", YearMonth.of(2026, 1), YearMonth.of(2026, 3), 0, 0);
        marketRows.stream().filter(o -> o.getGeographyCode().equals("12007")).forEach(o -> o.setSaleCount(null));
        assertThat(county("12007", null).getSales().getStatusReason())
                .isEqualTo("The provider reports no recorded sales");
    }

    @Test
    @DisplayName("NO_DATA when the requested provider has nothing in the period; the others are named")
    void requestedProviderWithoutData() {
        sales(A, MIAMI_DADE, YearMonth.of(2026, 1), YearMonth.of(2026, 6), 100, 500000);

        MarketPriceStatisticsDTO r = service.getPriceStatistics(COUNTY, MIAMI_DADE, LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 6, 30), "PROV_Z", null);

        assertThat(r.getSales().getStatus()).isEqualTo(MarketPriceStatisticsDTO.STATUS_NO_DATA);
        assertThat(r.getSales().getSource()).isEqualTo("PROV_Z");
        assertThat(r.getSales().getOtherSources()).containsExactly(A);
        assertThat(r.getSales().getStatusReason()).endsWith("from PROV_Z");
    }

    // ---------------------------------------------------------------- listings

    @Test
    @DisplayName("Listings: sample of the newest month; thin months left out of the lowest, highest and change")
    void listings() {
        listing(A, COUNTY, MIAMI_DADE, YearMonth.of(2026, 1), 8, 900000);
        listing(A, COUNTY, MIAMI_DADE, YearMonth.of(2026, 2), 120, 700000);
        listing(A, COUNTY, MIAMI_DADE, YearMonth.of(2026, 3), 110, 721000);

        ListingStatisticsDTO l = county(MIAMI_DADE, null).getListings();

        assertThat(l.getStatus()).isEqualTo(MarketPriceStatisticsDTO.STATUS_AVAILABLE);
        assertThat(l.getActiveListingCount()).isEqualTo(110);
        assertThat(l.getNewListingCount()).isEqualTo(15);
        assertThat(l.getMonthsUnderMinimumSample()).isEqualTo(1);
        assertThat(l.getLatestMedianAskingPrice()).isEqualByComparingTo("721000");
        assertThat(l.getHighestMonthlyMedianAskingPrice()).isEqualByComparingTo("721000");
        assertThat(l.getLowestMonthlyMedianAskingPrice()).isEqualByComparingTo("700000");
        assertThat(l.getMedianAskingPriceChangePercent()).isEqualByComparingTo("3.0");

        listing(A, COUNTY, MIAMI_DADE, YearMonth.of(2026, 4), 6, 730000);
        ListingStatisticsDTO thinNewest = county(MIAMI_DADE, null).getListings();
        assertThat(thinNewest.getStatus()).isEqualTo(MarketPriceStatisticsDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(thinNewest.getStatusReason())
                .isEqualTo("6 active listings in the newest month, at least 10 are needed");
    }

    // ---------------------------------------------------------------- rents

    @Test
    @DisplayName("Rents: ACTUAL before a newer ESTIMATE, change against the same month one year earlier")
    void askingRent() {
        rent("RENT_A", RentEvidenceType.ASKING, "2026-10-01", "2026-10-31", RentObservationKind.ACTUAL,
                RentPeriod.MONTHLY, null, "2800", 95);
        rent("RENT_A", RentEvidenceType.ASKING, "2025-10-01", "2025-10-31", RentObservationKind.ACTUAL,
                RentPeriod.MONTHLY, null, "2600", 88);
        rent("RENT_B", RentEvidenceType.ASKING, "2026-11-01", "2026-11-30", RentObservationKind.ESTIMATE,
                RentPeriod.MONTHLY, null, "2900", null);

        RentStatisticsDTO asking = service.getPriceStatistics(ZIP, "33141", null, null, null, null).getRents()
                .getAsking();

        assertThat(asking.getStatus()).isEqualTo(MarketPriceStatisticsDTO.STATUS_AVAILABLE);
        assertThat(asking.getSource()).isEqualTo("RENT_A");
        assertThat(asking.getOtherSources()).containsExactly("RENT_B");
        assertThat(asking.getMedianRent()).isEqualByComparingTo("2800");
        assertThat(asking.getPreviousMedianRent()).isEqualByComparingTo("2600");
        // (2800 - 2600) / 2600 * 100 = 7.69... -> 7.7
        assertThat(asking.getMedianRentChangePercent()).isEqualByComparingTo("7.7");
    }

    @Test
    @DisplayName("Rents: annual amounts divided by 12; small samples and per-bedroom-only rents are not figures")
    void rentRules() {
        rent("RENT_A", RentEvidenceType.ACHIEVED, "2025-01-01", "2025-12-31", RentObservationKind.ACTUAL,
                RentPeriod.ANNUAL, null, "30000", 150);
        rent("RENT_A", RentEvidenceType.ASKING, "2026-10-01", "2026-10-31", RentObservationKind.ACTUAL,
                RentPeriod.MONTHLY, null, "3300", 6);

        MarketPriceStatisticsDTO r = service.getPriceStatistics(ZIP, "33141", null, null, null, null);
        assertThat(r.getRents().getAchieved().getMedianRent()).isEqualByComparingTo("2500.00");
        assertThat(r.getRents().getAchieved().getConvertedFrom()).isEqualTo("ANNUAL");
        assertThat(r.getRents().getAsking().getStatus())
                .isEqualTo(MarketPriceStatisticsDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(r.getRents().getAsking().getMedianRent()).isNull();

        rentRows.clear();
        rent("RENT_A", RentEvidenceType.ASKING, "2026-10-01", "2026-10-31", RentObservationKind.ACTUAL,
                RentPeriod.MONTHLY, (short) 2, "2400", 25);
        RentStatisticsDTO perBedroom = service.getPriceStatistics(ZIP, "33141", null, null, null, null).getRents()
                .getAsking();
        assertThat(perBedroom.getStatus()).isEqualTo(MarketPriceStatisticsDTO.STATUS_NO_DATA);
        assertThat(perBedroom.getStatusReason()).contains("per-bedroom");

        RentStatisticsDTO otherProvider = service.getPriceStatistics(ZIP, "33141", null, null, null, "RENT_Q")
                .getRents().getAchieved();
        assertThat(otherProvider.getStatus()).isEqualTo(MarketPriceStatisticsDTO.STATUS_NO_DATA);
        assertThat(otherProvider.getStatusReason()).startsWith("No achieved rent observation has been imported");
        assertThat(otherProvider.getSource()).isNull();
    }

    @Test
    @DisplayName("A market without market evidence still gets its rents")
    void rentsWithoutMarketEvidence() {
        rent("RENT_A", RentEvidenceType.ASKING, "2026-10-01", "2026-10-31", RentObservationKind.ACTUAL,
                RentPeriod.MONTHLY, null, "2800", 95);

        MarketPriceStatisticsDTO r = service.getPriceStatistics(ZIP, "33141", null, null, null, null);

        assertThat(r.getSales().getStatus()).isEqualTo(MarketPriceStatisticsDTO.STATUS_NO_DATA);
        assertThat(r.getListings().getStatus()).isEqualTo(MarketPriceStatisticsDTO.STATUS_NO_DATA);
        assertThat(r.getRents().getAsking().getStatus()).isEqualTo(MarketPriceStatisticsDTO.STATUS_AVAILABLE);
    }
}

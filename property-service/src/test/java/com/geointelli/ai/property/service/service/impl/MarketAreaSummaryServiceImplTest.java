package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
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

import com.geointelli.ai.property.service.dto.MarketAreaSummaryDTO;
import com.geointelli.ai.property.service.dto.MarketAreaSummaryDTO.AreaIndicatorDTO;
import com.geointelli.ai.property.service.dto.MarketAreaSummaryDTO.InputDTO;
import com.geointelli.ai.property.service.dto.MarketInventoryDemandDTO;
import com.geointelli.ai.property.service.dto.MarketInventoryDemandDTO.IndicatorDTO;
import com.geointelli.ai.property.service.dto.MarketInventoryDemandDTO.OmittedMeasureDTO;
import com.geointelli.ai.property.service.entity.MarketEvidenceObservation;
import com.geointelli.ai.property.service.entity.MarketEvidenceType;
import com.geointelli.ai.property.service.entity.MarketGeographyLevel;
import com.geointelli.ai.property.service.entity.MarketObservationKind;
import com.geointelli.ai.property.service.entity.RentEvidenceObservation;
import com.geointelli.ai.property.service.entity.RentEvidenceType;
import com.geointelli.ai.property.service.entity.RentGeographyLevel;
import com.geointelli.ai.property.service.entity.RentObservationKind;
import com.geointelli.ai.property.service.entity.RentPeriod;
import com.geointelli.ai.property.service.repository.JdbcRecordedSaleRepository;
import com.geointelli.ai.property.service.repository.MarketEvidenceObservationRepository;
import com.geointelli.ai.property.service.repository.RentEvidenceObservationRepository;
import com.geointelli.ai.property.service.service.MarketInventoryDemandService;

/**
 * Area summary (SCRUM-217) over in-memory market and rent evidence: the mocked repositories answer like their
 * queries (filters, period rules, order and paging), and the SCRUM-135 liquidity service is mocked. The expected
 * values are worked out by hand from the rows of each test.
 */
class MarketAreaSummaryServiceImplTest {

    private static final MarketGeographyLevel ZIP = MarketGeographyLevel.ZIP;
    private static final String MIAMI_BEACH = "33139";
    private static final String A = "PROV_A";
    private static final String B = "PROV_B";
    private static final String RECORDED = JdbcRecordedSaleRepository.SOURCE;
    private static final String Z = "RENT_Z";
    private static final String H = "RENT_H";
    private static final String Y = "RENT_Y";
    private static final YearMonth OCT_2026 = YearMonth.of(2026, 10);

    private final MarketEvidenceObservationRepository observations = mock(MarketEvidenceObservationRepository.class);
    private final RentEvidenceObservationRepository rents = mock(RentEvidenceObservationRepository.class);
    private final MarketInventoryDemandService inventoryDemand = mock(MarketInventoryDemandService.class);
    private final MarketAreaSummaryServiceImpl service =
            new MarketAreaSummaryServiceImpl(observations, rents, inventoryDemand);

    private final List<MarketEvidenceObservation> marketRows = new ArrayList<>();
    private final List<RentEvidenceObservation> rentRows = new ArrayList<>();
    private final MarketInventoryDemandDTO liquidity = new MarketInventoryDemandDTO();

    // ---------------------------------------------------------------- in-memory repositories

    @BeforeEach
    void inMemoryRepositories() {
        // findMarket: one market, optional type and source, newest period first, paged
        when(observations.findMarket(any(), anyString(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            MarketGeographyLevel level = call.getArgument(0);
            String code = call.getArgument(1);
            MarketEvidenceType type = call.getArgument(2);
            String source = call.getArgument(3);
            List<MarketEvidenceObservation> rows = marketRows.stream()
                    .filter(o -> o.getGeographyLevel() == level && o.getGeographyCode().equals(code))
                    .filter(o -> type == null || o.getEvidenceType() == type)
                    .filter(o -> source == null || o.getSource().equals(source))
                    .sorted(Comparator.comparing(MarketEvidenceObservation::getPeriodStart).reversed()
                            .thenComparing(MarketEvidenceObservation::getEvidenceType)
                            .thenComparing(MarketEvidenceObservation::getSource))
                    .toList();
            return page(rows, call.getArgument(6));
        });
        // findInPeriod: whole period inside the window, oldest first
        when(observations.findInPeriod(any(), anyString(), any(), any())).thenAnswer(call -> {
            MarketGeographyLevel level = call.getArgument(0);
            String code = call.getArgument(1);
            LocalDate from = call.getArgument(2);
            LocalDate to = call.getArgument(3);
            return marketRows.stream()
                    .filter(o -> o.getGeographyLevel() == level && o.getGeographyCode().equals(code))
                    .filter(o -> !o.getPeriodStart().isBefore(from) && !o.getPeriodEnd().isAfter(to))
                    .sorted(Comparator.comparing(MarketEvidenceObservation::getPeriodStart)
                            .thenComparing(MarketEvidenceObservation::getPeriodEnd)
                            .thenComparing(MarketEvidenceObservation::getEvidenceType)
                            .thenComparing(MarketEvidenceObservation::getSource))
                    .toList();
        });
        // findGeography: one geography, optional type, source and rent period, overlapping the window, newest first
        when(rents.findGeography(any(), anyString(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            RentGeographyLevel level = call.getArgument(0);
            String code = call.getArgument(1);
            RentEvidenceType type = call.getArgument(2);
            String source = call.getArgument(3);
            RentPeriod rentPeriod = call.getArgument(4);
            LocalDate from = call.getArgument(5);
            LocalDate to = call.getArgument(6);
            List<RentEvidenceObservation> rows = rentRows.stream()
                    .filter(o -> o.getGeographyLevel() == level && o.getGeographyCode().equals(code))
                    .filter(o -> type == null || o.getEvidenceType() == type)
                    .filter(o -> source == null || o.getSource().equals(source))
                    .filter(o -> rentPeriod == null || o.getRentPeriod() == rentPeriod)
                    .filter(o -> from == null || !o.getPeriodEnd().isBefore(from))
                    .filter(o -> to == null || !o.getPeriodStart().isAfter(to))
                    .sorted(Comparator.comparing(RentEvidenceObservation::getPeriodStart).reversed()
                            .thenComparing(RentEvidenceObservation::getEvidenceType)
                            .thenComparing(RentEvidenceObservation::getSource))
                    .toList();
            return page(rows, call.getArgument(7));
        });
        when(inventoryDemand.getInventoryDemand(any(), anyString(), any(), any(), any())).thenReturn(liquidity);
    }

    private static <T> Page<T> page(List<T> rows, Pageable pageable) {
        int from = (int) Math.min(pageable.getOffset(), rows.size());
        int to = Math.min(from + pageable.getPageSize(), rows.size());
        return new PageImpl<>(rows.subList(from, to), pageable, rows.size());
    }

    // ---------------------------------------------------------------- rows

    private static MarketEvidenceObservation market(String source, MarketEvidenceType type, MarketObservationKind kind,
                                                    LocalDate start, LocalDate end) {
        MarketEvidenceObservation o = new MarketEvidenceObservation();
        o.setSource(source);
        o.setEvidenceType(type);
        o.setObservationKind(kind);
        o.setGeographyLevel(ZIP);
        o.setGeographyCode(MIAMI_BEACH);
        o.setGeographyName("Miami Beach");
        o.setPeriodStart(start);
        o.setPeriodEnd(end);
        return o;
    }

    /** Listings of one calendar month: median asking price and active listings (null when not reported). */
    private MarketEvidenceObservation listing(String source, YearMonth month, String price, Integer active) {
        MarketEvidenceObservation o = market(source, MarketEvidenceType.ASKING, MarketObservationKind.ACTUAL,
                month.atDay(1), month.atEndOfMonth());
        o.setMedianAskingPrice(price == null ? null : new BigDecimal(price));
        o.setActiveListingCount(active);
        marketRows.add(o);
        return o;
    }

    private RentEvidenceObservation rent(String source, RentEvidenceType type, YearMonth month, String median,
                                         Integer sample) {
        RentEvidenceObservation o = new RentEvidenceObservation();
        o.setSource(source);
        o.setEvidenceType(type);
        o.setObservationKind(RentObservationKind.ACTUAL);
        o.setGeographyLevel(RentGeographyLevel.ZIP);
        o.setGeographyCode(MIAMI_BEACH);
        o.setGeographyName("Miami Beach, FL");
        o.setPeriodStart(month.atDay(1));
        o.setPeriodEnd(month.atEndOfMonth());
        o.setRentPeriod(RentPeriod.MONTHLY);
        o.setMedianRent(new BigDecimal(median));
        o.setSampleCount(sample);
        rentRows.add(o);
        return o;
    }

    private MarketAreaSummaryDTO summary() {
        return service.getAreaSummary(ZIP, MIAMI_BEACH, null, null);
    }

    private static AreaIndicatorDTO rental(MarketAreaSummaryDTO result, String code) {
        return result.getRental().stream().filter(i -> i.getCode().equals(code)).findFirst().orElseThrow();
    }

    private static AreaIndicatorDTO price(MarketAreaSummaryDTO result, String code) {
        return result.getPriceTrend().stream().filter(i -> i.getCode().equals(code)).findFirst().orElseThrow();
    }

    private static IndicatorDTO liquidityIndicator(String code) {
        IndicatorDTO i = new IndicatorDTO();
        i.setCode(code);
        i.setStatus(MarketInventoryDemandDTO.STATUS_AVAILABLE);
        return i;
    }

    /**
     * Provider A, months April to October 2026: 100,000 then alternately +10% and -10% (110,000; 99,000; 108,900;
     * 98,010; 107,811; 97,029.90). Six month-over-month changes of +10 and -10: mean 0, squares 6 x 100 = 600,
     * sample variance 600 / 5 = 120, standard deviation sqrt(120) = 10.954... = 10.95.
     */
    private void alternatingTenPercent() {
        String[] prices = {"100000", "110000", "99000", "108900", "98010", "107811", "97029.90"};
        for (int k = 0; k < prices.length; k++) listing(A, YearMonth.of(2026, 4 + k), prices[k], 50);
    }

    // ---------------------------------------------------------------- input

    @Test
    @DisplayName("When the level is missing or the code does not fit the level, then 400 and nothing is read")
    void whenInvalidInput_thenRefused() {
        assertThatThrownBy(() -> service.getAreaSummary(null, MIAMI_BEACH, null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("level is required");
        assertThatThrownBy(() -> service.getAreaSummary(ZIP, "3313", null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.getAreaSummary(MarketGeographyLevel.STATE, "F1", null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.getAreaSummary(MarketGeographyLevel.COUNTY, " ", null, null))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(observations, rents, inventoryDemand);
    }

    @Test
    @DisplayName("When a state code is lower case, then it is read upper case, the rent evidence at state level")
    void whenStateCode_thenNormalisedForBothEvidences() {
        MarketAreaSummaryDTO result = service.getAreaSummary(MarketGeographyLevel.STATE, "fl", " ", null);

        assertThat(result.getGeographyCode()).isEqualTo("FL");
        verify(observations, atLeastOnce()).findMarket(eq(MarketGeographyLevel.STATE), eq("FL"), isNull(), isNull(),
                isNull(), isNull(), any());
        verify(rents, atLeastOnce()).findGeography(eq(RentGeographyLevel.STATE), eq("FL"), isNull(), isNull(),
                eq(RentPeriod.MONTHLY), isNull(), isNull(), any());
        verify(inventoryDemand).getInventoryDemand(MarketGeographyLevel.STATE, "FL", null, null, null);
    }

    // ---------------------------------------------------------------- nothing imported

    @Test
    @DisplayName("When nothing is imported, then every indicator is NO_DATA with a reason, never zero")
    void whenNothingImported_thenNoData() {
        MarketAreaSummaryDTO result = summary();

        assertThat(result.getSource()).isNull();
        assertThat(result.getRentSource()).isNull();
        assertThat(result.getRentEvidenceType()).isNull();
        assertThat(result.getRental()).extracting(IndicatorDTO::getCode)
                .containsExactly("MEDIAN_RENT", "RENT_CHANGE", "GROSS_YIELD");
        assertThat(result.getPriceTrend()).extracting(IndicatorDTO::getCode)
                .containsExactly("MEDIAN_ASKING_PRICE", "ASKING_PRICE_CHANGE_1Y", "ASKING_PRICE_CHANGE_3Y",
                        "PRICE_VOLATILITY_12M", "PRICE_VOLATILITY_36M");
        for (AreaIndicatorDTO i : result.getRental()) {
            assertThat(i.getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_NO_DATA);
            assertThat(i.getValue()).isNull();
            assertThat(i.getStatusReason()).contains("No rent evidence has been imported for this area");
        }
        for (AreaIndicatorDTO i : result.getPriceTrend()) {
            assertThat(i.getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_NO_DATA);
            assertThat(i.getValue()).isNull();
            assertThat(i.getStatusReason())
                    .startsWith("No actual calendar-month market evidence has been imported for this market");
        }
        verify(inventoryDemand).getInventoryDemand(ZIP, MIAMI_BEACH, null, null, null);
    }

    @Test
    @DisplayName("Investment grade, appreciation probability, 0-100 scores, occupancy and cash-on-cash are omitted")
    void omittedMeasures() {
        MarketAreaSummaryDTO result = summary();

        assertThat(result.getOmittedMeasures()).extracting(OmittedMeasureDTO::getCode)
                .containsExactly("INVESTMENT_GRADE", "APPRECIATION_PROBABILITY", "VOLATILITY_SCORE", "LIQUIDITY_SCORE",
                        "OCCUPANCY_RATE", "CASH_ON_CASH_RETURN");
        assertThat(result.getOmittedMeasures()).allSatisfy(m -> assertThat(m.getReason()).isNotBlank());
    }

    // ---------------------------------------------------------------- liquidity

    @Test
    @DisplayName("Liquidity: the four SCRUM-135 indicators, unchanged and in order, asked from the chosen provider")
    void liquidityFromInventoryDemand() {
        listing(A, OCT_2026, "500000", 50);
        IndicatorDTO daysOnMarket = liquidityIndicator("MEDIAN_DAYS_ON_MARKET");
        IndicatorDTO supply = liquidityIndicator("MONTHS_OF_SUPPLY");
        IndicatorDTO reduced = liquidityIndicator("PRICE_REDUCED_SHARE");
        IndicatorDTO absorption = liquidityIndicator("ABSORPTION_RATE");
        liquidity.getInventory().addAll(List.of(liquidityIndicator("ACTIVE_LISTINGS"), daysOnMarket, reduced, supply));
        liquidity.getDemand().addAll(List.of(liquidityIndicator("RECORDED_SALES"), absorption));

        MarketAreaSummaryDTO result = summary();

        assertThat(result.getLiquidity()).hasSize(4);
        assertThat(result.getLiquidity().get(0)).isSameAs(daysOnMarket);
        assertThat(result.getLiquidity().get(1)).isSameAs(supply);
        assertThat(result.getLiquidity().get(2)).isSameAs(absorption);
        assertThat(result.getLiquidity().get(3)).isSameAs(reduced);
        verify(inventoryDemand).getInventoryDemand(ZIP, MIAMI_BEACH, null, null, A);
    }

    // ---------------------------------------------------------------- provider

    @Test
    @DisplayName("When two providers report, then the one with the most calendar months is used; a given one wins")
    void providerChoice() {
        for (int m = 8; m <= 10; m++) listing(A, YearMonth.of(2026, m), "500000", 50);
        listing(B, YearMonth.of(2026, 9), "900000", 50);
        listing(B, OCT_2026, "990000", 50);

        MarketAreaSummaryDTO chosen = summary();
        assertThat(chosen.getSource()).isEqualTo(A);
        assertThat(chosen.getOtherSources()).containsExactly(B);
        assertThat(price(chosen, "MEDIAN_ASKING_PRICE").getValue()).isEqualByComparingTo("500000");
        assertThat(price(chosen, "MEDIAN_ASKING_PRICE").getSource()).isEqualTo(A);

        MarketAreaSummaryDTO given = service.getAreaSummary(ZIP, MIAMI_BEACH, " prov_b ", null);
        assertThat(given.getSource()).isEqualTo(B);
        assertThat(given.getOtherSources()).containsExactly(A);
        assertThat(price(given, "MEDIAN_ASKING_PRICE").getValue()).isEqualByComparingTo("990000");
        verify(inventoryDemand).getInventoryDemand(ZIP, MIAMI_BEACH, null, null, B);
    }

    @Test
    @DisplayName("Our recorded sales (SCRUM-220) neither set the newest month nor are chosen unless asked for, even "
            + "with more and newer months")
    void recordedSalesOnlyWhenAsked() {
        // provider A: August to October 2023; recorded sales: every month of 2023 to 2026
        for (int m = 8; m <= 10; m++) listing(A, YearMonth.of(2023, m), "500000", 50);
        for (YearMonth month = YearMonth.of(2023, 1); !month.isAfter(YearMonth.of(2026, 12)); month = month.plusMonths(1)) {
            MarketEvidenceObservation sale = market(RECORDED, MarketEvidenceType.SALE, MarketObservationKind.ACTUAL,
                    month.atDay(1), month.atEndOfMonth());
            sale.setSaleCount(40);
            marketRows.add(sale);
        }

        // anchored on December 2026 the 36-month window would miss A, and by months the recorded sales would win
        MarketAreaSummaryDTO chosen = summary();
        assertThat(chosen.getSource()).isEqualTo(A);
        assertThat(chosen.getOtherSources()).containsExactly(RECORDED);
        assertThat(price(chosen, "MEDIAN_ASKING_PRICE").getValue()).isEqualByComparingTo("500000");
        assertThat(price(chosen, "MEDIAN_ASKING_PRICE").getPeriodStart()).isEqualTo(LocalDate.of(2023, 10, 1));
        verify(inventoryDemand).getInventoryDemand(ZIP, MIAMI_BEACH, null, null, A);

        MarketAreaSummaryDTO asked = service.getAreaSummary(ZIP, MIAMI_BEACH, "county_appraiser_sales", null);
        assertThat(asked.getSource()).isEqualTo(RECORDED);
        assertThat(price(asked, "MEDIAN_ASKING_PRICE").getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_NO_DATA);
        verify(inventoryDemand).getInventoryDemand(ZIP, MIAMI_BEACH, null, null, RECORDED);
    }

    @Test
    @DisplayName("Estimates and observations that are not one calendar month are counted and never used as prices")
    void estimatesAndNonMonthlyLeftOut() {
        YearMonth september = YearMonth.of(2026, 9);
        listing(A, september, "500000", 50);
        MarketEvidenceObservation estimate = market(A, MarketEvidenceType.ASKING, MarketObservationKind.ESTIMATE,
                september.atDay(1), september.atEndOfMonth());
        estimate.setMedianAskingPrice(new BigDecimal("700000"));
        marketRows.add(estimate);
        MarketEvidenceObservation week = market(A, MarketEvidenceType.ASKING, MarketObservationKind.ACTUAL,
                LocalDate.of(2026, 9, 7), LocalDate.of(2026, 9, 13));
        week.setMedianAskingPrice(new BigDecimal("800000"));
        marketRows.add(week);
        // an estimate of a newer month does not make that month the newest one
        MarketEvidenceObservation newerEstimate = market(A, MarketEvidenceType.ASKING,
                MarketObservationKind.ESTIMATE, OCT_2026.atDay(1), OCT_2026.atEndOfMonth());
        newerEstimate.setMedianAskingPrice(new BigDecimal("710000"));
        marketRows.add(newerEstimate);

        MarketAreaSummaryDTO result = summary();

        assertThat(result.getEstimatesExcluded()).isEqualTo(1);
        assertThat(result.getNonMonthlyExcluded()).isEqualTo(1);
        AreaIndicatorDTO median = price(result, "MEDIAN_ASKING_PRICE");
        assertThat(median.getValue()).isEqualByComparingTo("500000");
        assertThat(median.getPeriodStart()).isEqualTo(LocalDate.of(2026, 9, 1));
        assertThat(median.getPeriodEnd()).isEqualTo(LocalDate.of(2026, 9, 30));
    }

    @Test
    @DisplayName("When the provider only reports sales, then the price indicators are NO_DATA naming the missing listings")
    void whenOnlySales_thenPriceNoData() {
        MarketEvidenceObservation sale = market(A, MarketEvidenceType.SALE, MarketObservationKind.ACTUAL,
                OCT_2026.atDay(1), OCT_2026.atEndOfMonth());
        sale.setSaleCount(40);
        marketRows.add(sale);
        listing(B, YearMonth.of(2026, 9), null, 50);

        MarketAreaSummaryDTO result = service.getAreaSummary(ZIP, MIAMI_BEACH, A, null);
        assertThat(price(result, "MEDIAN_ASKING_PRICE").getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_NO_DATA);
        assertThat(price(result, "MEDIAN_ASKING_PRICE").getStatusReason())
                .isEqualTo("No actual listing (ASKING) observation from PROV_A for this market");

        MarketAreaSummaryDTO noPrice = service.getAreaSummary(ZIP, MIAMI_BEACH, B, null);
        assertThat(price(noPrice, "ASKING_PRICE_CHANGE_1Y").getStatusReason())
                .isEqualTo("The provider PROV_B does not report median asking prices for this market");
    }

    // ---------------------------------------------------------------- price trend

    @Test
    @DisplayName("Price: newest median asking price, +10.0% over one year and +37.5% over three years")
    void priceChanges() {
        listing(A, YearMonth.of(2023, 10), "400000", 50);
        listing(A, YearMonth.of(2025, 10), "500000", 50);
        listing(A, OCT_2026, "550000", 60);

        MarketAreaSummaryDTO result = summary();

        AreaIndicatorDTO median = price(result, "MEDIAN_ASKING_PRICE");
        assertThat(median.getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_AVAILABLE);
        assertThat(median.getValue()).isEqualByComparingTo("550000");
        assertThat(median.getUnit()).isEqualTo("USD");
        assertThat(median.getPeriodStart()).isEqualTo(LocalDate.of(2026, 10, 1));
        assertThat(median.getPeriodEnd()).isEqualTo(LocalDate.of(2026, 10, 31));

        // (550,000 - 500,000) / 500,000 = 10.0 %
        AreaIndicatorDTO oneYear = price(result, "ASKING_PRICE_CHANGE_1Y");
        assertThat(oneYear.getValue()).isEqualByComparingTo("10.0");
        assertThat(oneYear.getPreviousValue()).isEqualByComparingTo("500000");
        assertThat(oneYear.getPreviousPeriodStart()).isEqualTo(LocalDate.of(2025, 10, 1));
        assertThat(oneYear.getPreviousPeriodEnd()).isEqualTo(LocalDate.of(2025, 10, 31));
        assertThat(oneYear.getPeriod()).isEqualTo("YEAR_OVER_YEAR");
        assertThat(oneYear.getObservations()).isEqualTo(2);

        // (550,000 - 400,000) / 400,000 = 37.5 %
        AreaIndicatorDTO threeYears = price(result, "ASKING_PRICE_CHANGE_3Y");
        assertThat(threeYears.getValue()).isEqualByComparingTo("37.5");
        assertThat(threeYears.getPreviousValue()).isEqualByComparingTo("400000");
        assertThat(threeYears.getPreviousPeriodStart()).isEqualTo(LocalDate.of(2023, 10, 1));
        assertThat(threeYears.getPeriod()).isEqualTo("THREE_YEARS");

        // two months 12 months apart: no consecutive months, no change
        AreaIndicatorDTO volatility = price(result, "PRICE_VOLATILITY_12M");
        assertThat(volatility.getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(volatility.getStatusReason())
                .isEqualTo("0 month-over-month changes in the 12 months up to 2026-10, at least 6 are needed");
    }

    @Test
    @DisplayName("When the month one or three years earlier is missing, then the change is INSUFFICIENT_DATA")
    void whenEarlierMonthMissing_thenInsufficient() {
        listing(A, YearMonth.of(2025, 10), null, 50);
        listing(A, OCT_2026, "550000", 60);

        MarketAreaSummaryDTO result = summary();

        AreaIndicatorDTO oneYear = price(result, "ASKING_PRICE_CHANGE_1Y");
        assertThat(oneYear.getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(oneYear.getStatusReason())
                .isEqualTo("No median asking price for 2025-10 from PROV_A to compare 2026-10 with");
        assertThat(oneYear.getValue()).isNull();
        AreaIndicatorDTO threeYears = price(result, "ASKING_PRICE_CHANGE_3Y");
        assertThat(threeYears.getStatusReason())
                .isEqualTo("No median asking price for 2023-10 from PROV_A to compare 2026-10 with");
        assertThat(threeYears.getPreviousPeriodEnd()).isEqualTo(LocalDate.of(2023, 10, 31));
    }

    @Test
    @DisplayName("When the newest or the compared month has fewer than 10 active listings, then INSUFFICIENT_DATA")
    void whenThinMonth_thenInsufficient() {
        listing(A, YearMonth.of(2025, 10), "500000", 9);
        listing(A, OCT_2026, "550000", null);

        MarketAreaSummaryDTO result = summary();
        // the count is not reported for October 2026: the price is used
        assertThat(price(result, "MEDIAN_ASKING_PRICE").getValue()).isEqualByComparingTo("550000");
        AreaIndicatorDTO oneYear = price(result, "ASKING_PRICE_CHANGE_1Y");
        assertThat(oneYear.getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(oneYear.getStatusReason()).isEqualTo("9 active listings in 2025-10, at least 10 are needed");

        marketRows.clear();
        listing(A, YearMonth.of(2025, 10), "500000", 50);
        listing(A, OCT_2026, "550000", 5);
        MarketAreaSummaryDTO thinNewest = summary();
        AreaIndicatorDTO median = price(thinNewest, "MEDIAN_ASKING_PRICE");
        assertThat(median.getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(median.getStatusReason()).isEqualTo("5 active listings in 2026-10, at least 10 are needed");
        assertThat(median.getPeriodStart()).isEqualTo(LocalDate.of(2026, 10, 1));
        assertThat(price(thinNewest, "ASKING_PRICE_CHANGE_1Y").getStatusReason())
                .isEqualTo("5 active listings in 2026-10, at least 10 are needed");
    }

    @Test
    @DisplayName("When the chosen provider's newest price is older than the market's newest month, the 3-year month is read too")
    void whenProviderOlderThanMarket_thenEarlierMonthsRead() {
        // B's single month (December 2026) is the market's newest; A has more months and is chosen
        listing(B, YearMonth.of(2026, 12), "990000", 50);
        listing(A, YearMonth.of(2023, 10), "400000", 50);
        listing(A, YearMonth.of(2025, 10), "500000", 50);
        listing(A, OCT_2026, "550000", 60);

        MarketAreaSummaryDTO result = summary();

        assertThat(result.getSource()).isEqualTo(A);
        // October 2023 lies before the 37 months ending December 2026 (from December 2023)
        assertThat(price(result, "ASKING_PRICE_CHANGE_3Y").getValue()).isEqualByComparingTo("37.5");
        verify(observations).findInPeriod(ZIP, MIAMI_BEACH, LocalDate.of(2023, 10, 1), LocalDate.of(2023, 11, 30));
    }

    @Test
    @DisplayName("Volatility 12 months: six alternating +10%/-10% changes give a sample standard deviation of 10.95")
    void volatilityHandComputed() {
        alternatingTenPercent();

        MarketAreaSummaryDTO result = summary();

        AreaIndicatorDTO twelve = price(result, "PRICE_VOLATILITY_12M");
        assertThat(twelve.getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_AVAILABLE);
        assertThat(twelve.getValue()).isEqualByComparingTo("10.95");
        assertThat(twelve.getObservations()).isEqualTo(6);
        assertThat(twelve.getUnit()).isEqualTo("PERCENT");
        assertThat(twelve.getPeriod()).isEqualTo("TRAILING_12_MONTHS");
        assertThat(twelve.getPeriodStart()).isEqualTo(LocalDate.of(2025, 10, 1));
        assertThat(twelve.getPeriodEnd()).isEqualTo(LocalDate.of(2026, 10, 31));

        AreaIndicatorDTO thirtySix = price(result, "PRICE_VOLATILITY_36M");
        assertThat(thirtySix.getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(thirtySix.getStatusReason())
                .isEqualTo("6 month-over-month changes in the 36 months up to 2026-10, at least 18 are needed");
        assertThat(thirtySix.getObservations()).isEqualTo(6);
    }

    @Test
    @DisplayName("Volatility: changes of +1% to +6% give 1.87 (mean 3.5, squares 17.5, variance 3.5)")
    void volatilityWithNonZeroMean() {
        String[] prices = {"100000", "101000", "103020", "106110.6", "110355.024", "115872.7752", "122825.141712"};
        for (int k = 0; k < prices.length; k++) listing(A, YearMonth.of(2026, 4 + k), prices[k], 50);

        assertThat(price(summary(), "PRICE_VOLATILITY_12M").getValue()).isEqualByComparingTo("1.87");
    }

    @Test
    @DisplayName("Volatility 36 months: 36 alternating changes are enough and give 10.95; the 12-month one uses the last 12")
    void volatility36Months() {
        BigDecimal p = new BigDecimal("100000");
        YearMonth start = OCT_2026.minusMonths(36);
        for (int k = 0; k <= 36; k++) {
            listing(A, start.plusMonths(k), p.toPlainString(), 50);
            p = p.multiply(k % 2 == 0 ? new BigDecimal("1.1") : new BigDecimal("0.9"));
        }

        MarketAreaSummaryDTO result = summary();

        // 36 changes: 18 of +10 and 18 of -10, mean 0, squares 3,600, variance 3,600 / 35, deviation 10.142
        AreaIndicatorDTO thirtySix = price(result, "PRICE_VOLATILITY_36M");
        assertThat(thirtySix.getValue()).isEqualByComparingTo("10.14");
        assertThat(thirtySix.getObservations()).isEqualTo(36);
        assertThat(thirtySix.getPeriodStart()).isEqualTo(LocalDate.of(2023, 10, 1));
        // 12 changes: 6 of +10 and 6 of -10, variance 1,200 / 11, deviation 10.445
        AreaIndicatorDTO twelve = price(result, "PRICE_VOLATILITY_12M");
        assertThat(twelve.getValue()).isEqualByComparingTo("10.44");
        assertThat(twelve.getObservations()).isEqualTo(12);
    }

    @Test
    @DisplayName("Volatility: a missing month or one with fewer than 10 listings breaks the consecutive months")
    void volatilityGaps() {
        alternatingTenPercent();
        marketRows.removeIf(o -> YearMonth.from(o.getPeriodStart()).equals(YearMonth.of(2026, 7)));

        // changes May, June, September, October: July and August lack the month before or the month itself
        AreaIndicatorDTO missing = price(summary(), "PRICE_VOLATILITY_12M");
        assertThat(missing.getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(missing.getObservations()).isEqualTo(4);
        assertThat(missing.getStatusReason())
                .isEqualTo("4 month-over-month changes in the 12 months up to 2026-10, at least 6 are needed");

        marketRows.clear();
        alternatingTenPercent();
        marketRows.stream().filter(o -> YearMonth.from(o.getPeriodStart()).equals(YearMonth.of(2026, 7)))
                .forEach(o -> o.setActiveListingCount(3));
        assertThat(price(summary(), "PRICE_VOLATILITY_12M").getObservations()).isEqualTo(4);
    }

    @Test
    @DisplayName("Sample standard deviation of 2, 4, 4, 4, 5, 5, 7, 9 is sqrt(32 / 7) = 2.138")
    void sampleStandardDeviation() {
        List<BigDecimal> values = List.of(2, 4, 4, 4, 5, 5, 7, 9).stream()
                .map(v -> BigDecimal.valueOf(v.longValue())).toList();
        assertThat(MarketAreaSummaryServiceImpl.sampleStandardDeviation(values).setScale(3, java.math.RoundingMode.HALF_UP))
                .isEqualByComparingTo("2.138");
    }

    // ---------------------------------------------------------------- rental

    @Test
    @DisplayName("Rent: newest actual monthly all-sizes median, +10.0% over one year; other rent figures are ignored")
    void rentAndChange() {
        rent(Z, RentEvidenceType.ASKING, YearMonth.of(2025, 10), "2000", 50);
        rent(Z, RentEvidenceType.ASKING, OCT_2026, "2200", 40);
        rent(Z, RentEvidenceType.ASKING, YearMonth.of(2026, 11), "3000", 40).setBedrooms((short) 2);
        rent(Z, RentEvidenceType.ASKING, YearMonth.of(2026, 11), "5000", 40)
                .setObservationKind(RentObservationKind.ESTIMATE);
        RentEvidenceObservation quarter = rent(Z, RentEvidenceType.ASKING, YearMonth.of(2026, 11), "4000", 40);
        quarter.setPeriodEnd(LocalDate.of(2027, 1, 31));

        MarketAreaSummaryDTO result = summary();

        assertThat(result.getRentSource()).isEqualTo(Z);
        assertThat(result.getRentEvidenceType()).isEqualTo(RentEvidenceType.ASKING);
        assertThat(result.getGeographyName()).isEqualTo("Miami Beach, FL");
        AreaIndicatorDTO median = rental(result, "MEDIAN_RENT");
        assertThat(median.getValue()).isEqualByComparingTo("2200");
        assertThat(median.getUnit()).isEqualTo("USD_PER_MONTH");
        assertThat(median.getPeriodStart()).isEqualTo(LocalDate.of(2026, 10, 1));
        assertThat(median.getSource()).isEqualTo(Z);

        // (2,200 - 2,000) / 2,000 = 10.0 %
        AreaIndicatorDTO change = rental(result, "RENT_CHANGE");
        assertThat(change.getValue()).isEqualByComparingTo("10.0");
        assertThat(change.getPreviousValue()).isEqualByComparingTo("2000");
        assertThat(change.getPreviousPeriodStart()).isEqualTo(LocalDate.of(2025, 10, 1));
        assertThat(change.getObservations()).isEqualTo(2);
    }

    @Test
    @DisplayName("Rent provider: the pair with the most months; on a tie ASKING before ACHIEVED; a given source wins")
    void rentProviderChoice() {
        rent(H, RentEvidenceType.ACHIEVED, YearMonth.of(2026, 9), "1800", null);
        rent(H, RentEvidenceType.ACHIEVED, OCT_2026, "1900", null);
        rent(Z, RentEvidenceType.ASKING, YearMonth.of(2026, 9), "2100", null);
        rent(Z, RentEvidenceType.ASKING, OCT_2026, "2200", null);

        MarketAreaSummaryDTO tie = summary();
        assertThat(tie.getRentSource()).isEqualTo(Z);
        assertThat(tie.getRentEvidenceType()).isEqualTo(RentEvidenceType.ASKING);
        assertThat(tie.getOtherRentSources()).containsExactly("RENT_H ACHIEVED");

        rent(Y, RentEvidenceType.ACHIEVED, YearMonth.of(2026, 8), "1500", null);
        rent(Y, RentEvidenceType.ACHIEVED, YearMonth.of(2026, 9), "1550", null);
        rent(Y, RentEvidenceType.ACHIEVED, OCT_2026, "1600", null);
        MarketAreaSummaryDTO most = summary();
        assertThat(most.getRentSource()).isEqualTo(Y);
        assertThat(rental(most, "MEDIAN_RENT").getValue()).isEqualByComparingTo("1600");
        assertThat(most.getOtherRentSources()).containsExactly("RENT_H ACHIEVED", "RENT_Z ASKING");

        MarketAreaSummaryDTO given = service.getAreaSummary(ZIP, MIAMI_BEACH, null, "rent_h");
        assertThat(given.getRentSource()).isEqualTo(H);
        assertThat(rental(given, "MEDIAN_RENT").getValue()).isEqualByComparingTo("1900");
        assertThat(given.getOtherRentSources()).isEmpty();
    }

    @Test
    @DisplayName("When the chosen rent pair's newest month is older, then its year-earlier month is read for the change")
    void whenRentPairOlder_thenYearEarlierRead() {
        // Y's single December 2026 rent is the newest; Z has nine months in the window and is chosen
        rent(Y, RentEvidenceType.ACHIEVED, YearMonth.of(2026, 12), "1500", null);
        for (int m = 0; m <= 8; m++) rent(Z, RentEvidenceType.ASKING, YearMonth.of(2025, 12).plusMonths(m), "2200", null);
        rent(Z, RentEvidenceType.ASKING, YearMonth.of(2025, 8), "2000", null);

        MarketAreaSummaryDTO result = summary();

        assertThat(result.getRentSource()).isEqualTo(Z);
        AreaIndicatorDTO change = rental(result, "RENT_CHANGE");
        assertThat(change.getPeriodStart()).isEqualTo(LocalDate.of(2026, 8, 1));
        assertThat(change.getValue()).isEqualByComparingTo("10.0");
    }

    @Test
    @DisplayName("When rents are thin or the year-earlier month is missing, then INSUFFICIENT_DATA with the reason")
    void rentInsufficient() {
        rent(Z, RentEvidenceType.ASKING, OCT_2026, "2200", 40);
        AreaIndicatorDTO change = rental(summary(), "RENT_CHANGE");
        assertThat(change.getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(change.getStatusReason())
                .isEqualTo("No median rent for 2025-10 from RENT_Z (ASKING) to compare 2026-10 with");

        rentRows.clear();
        rent(Z, RentEvidenceType.ASKING, OCT_2026, "2200", 7);
        AreaIndicatorDTO median = rental(summary(), "MEDIAN_RENT");
        assertThat(median.getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(median.getValue()).isNull();
        assertThat(median.getStatusReason())
                .isEqualTo("7 listings, leases or survey units behind the median rent of 2026-10, at least 10 are needed");
    }

    @Test
    @DisplayName("When the area only has estimate, annual or per-bedroom rents, then NO_DATA says which figures are not used")
    void whenOnlyUnusableRents_thenNoDataReason() {
        RentEvidenceObservation acs = rent("US_CENSUS_ACS", RentEvidenceType.ACHIEVED, YearMonth.of(2024, 1), "1700",
                null);
        acs.setObservationKind(RentObservationKind.ESTIMATE);
        acs.setPeriodStart(LocalDate.of(2020, 1, 1));
        acs.setPeriodEnd(LocalDate.of(2024, 12, 31));

        AreaIndicatorDTO median = rental(summary(), "MEDIAN_RENT");

        assertThat(median.getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_NO_DATA);
        assertThat(median.getStatusReason()).contains("estimates such as ACS 5-year figures");
    }

    @Test
    @DisplayName("Gross yield: 2,500 x 12 / 500,000 = 6.00 %, with the rent and the price as inputs")
    void grossYield() {
        rent(Z, RentEvidenceType.ASKING, YearMonth.of(2026, 9), "2500", 40);
        listing(A, OCT_2026, "500000", 50);

        AreaIndicatorDTO yield = rental(summary(), "GROSS_YIELD");

        assertThat(yield.getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_AVAILABLE);
        assertThat(yield.getValue()).isEqualByComparingTo("6.00");
        assertThat(yield.getSource()).isEqualTo("RENT_Z, PROV_A");
        assertThat(yield.getPeriodStart()).isEqualTo(LocalDate.of(2026, 9, 1));
        assertThat(yield.getPeriodEnd()).isEqualTo(LocalDate.of(2026, 10, 31));
        assertThat(yield.getInputs()).extracting(InputDTO::getCode)
                .containsExactly("MEDIAN_RENT", "MEDIAN_ASKING_PRICE");
        assertThat(yield.getInputs().get(0).getValue()).isEqualByComparingTo("2500");
        assertThat(yield.getInputs().get(0).getPeriodStart()).isEqualTo(LocalDate.of(2026, 9, 1));
        assertThat(yield.getInputs().get(0).getSource()).isEqualTo(Z);
        assertThat(yield.getInputs().get(1).getValue()).isEqualByComparingTo("500000");
        assertThat(yield.getInputs().get(1).getPeriodEnd()).isEqualTo(LocalDate.of(2026, 10, 31));
        assertThat(yield.getInputs().get(1).getSource()).isEqualTo(A);
    }

    @Test
    @DisplayName("Gross yield: NO_DATA without rent or price; INSUFFICIENT_DATA when they are over 12 months apart")
    void grossYieldNotAvailable() {
        listing(A, OCT_2026, "500000", 50);
        AreaIndicatorDTO noRent = rental(summary(), "GROSS_YIELD");
        assertThat(noRent.getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_NO_DATA);
        assertThat(noRent.getStatusReason()).startsWith("No rent: No rent evidence has been imported for this area");

        marketRows.clear();
        rent(Z, RentEvidenceType.ASKING, YearMonth.of(2024, 3), "2500", 40);
        AreaIndicatorDTO noPrice = rental(summary(), "GROSS_YIELD");
        assertThat(noPrice.getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_NO_DATA);
        assertThat(noPrice.getStatusReason()).startsWith("No median asking price: No actual calendar-month market");

        listing(A, OCT_2026, "500000", 50);
        AreaIndicatorDTO apart = rental(summary(), "GROSS_YIELD");
        assertThat(apart.getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(apart.getStatusReason()).isEqualTo("The newest rent (2024-03) and the newest asking price "
                + "(2026-10) are 31 months apart, at most 12 are allowed");
        assertThat(apart.getInputs()).hasSize(2);
    }

    @Test
    @DisplayName("Gross yield: a rent or a price behind too few homes makes it INSUFFICIENT_DATA")
    void grossYieldThin() {
        rent(Z, RentEvidenceType.ASKING, OCT_2026, "2500", 40);
        listing(A, OCT_2026, "500000", 4);

        AreaIndicatorDTO yield = rental(summary(), "GROSS_YIELD");

        assertThat(yield.getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(yield.getStatusReason()).isEqualTo("4 active listings in 2026-10, at least 10 are needed");
    }
}

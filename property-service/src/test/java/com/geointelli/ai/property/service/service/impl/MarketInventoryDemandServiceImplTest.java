package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import com.geointelli.ai.property.service.dto.EconomicIndicatorObservationDTO;
import com.geointelli.ai.property.service.dto.MarketInventoryDemandDTO;
import com.geointelli.ai.property.service.dto.MarketInventoryDemandDTO.IndicatorDTO;
import com.geointelli.ai.property.service.entity.MarketEvidenceObservation;
import com.geointelli.ai.property.service.entity.MarketEvidenceType;
import com.geointelli.ai.property.service.entity.MarketGeographyLevel;
import com.geointelli.ai.property.service.entity.MarketObservationKind;
import com.geointelli.ai.property.service.repository.EconomicIndicatorJdbcRepository;
import com.geointelli.ai.property.service.repository.JdbcRecordedSaleRepository;
import com.geointelli.ai.property.service.repository.MarketEvidenceObservationRepository;
import com.geointelli.ai.property.service.service.ReferenceDataScopeService;

/**
 * Inventory and demand indicators (SCRUM-135) with the market evidence, the economic indicators and the table check
 * mocked. The expected values are worked out by hand from the rows of each test.
 */
class MarketInventoryDemandServiceImplTest {

    private static final MarketGeographyLevel COUNTY = MarketGeographyLevel.COUNTY;
    private static final String MIAMI_DADE = "12086";
    private static final LocalDate JAN_1 = LocalDate.of(2026, 1, 1);
    private static final LocalDate JUN_30 = LocalDate.of(2026, 6, 30);
    private static final String A = "PROV_A";
    private static final String B = "PROV_B";
    private static final String WEEKLY = "PROV_WEEKLY";
    private static final String RECORDED = JdbcRecordedSaleRepository.SOURCE;

    private final MarketEvidenceObservationRepository observations = mock(MarketEvidenceObservationRepository.class);
    private final EconomicIndicatorJdbcRepository economicIndicators = mock(EconomicIndicatorJdbcRepository.class);
    private final ReferenceDataScopeService scopes = mock(ReferenceDataScopeService.class);
    private final MarketInventoryDemandServiceImpl service =
            new MarketInventoryDemandServiceImpl(observations, economicIndicators, scopes);

    @BeforeEach
    void economicIndicatorTableExists() {
        when(scopes.hasTable(MarketInventoryDemandServiceImpl.ECONOMIC_INDICATOR_TABLE)).thenReturn(true);
        when(economicIndicators.findObservations(anyString(), anyString(), anyBoolean(), any(), any()))
                .thenReturn(List.of());
    }

    // ---------------------------------------------------------------- rows

    private static MarketEvidenceObservation row(String source, MarketEvidenceType type, MarketObservationKind kind,
                                                 LocalDate start, LocalDate end) {
        MarketEvidenceObservation o = new MarketEvidenceObservation();
        o.setSource(source);
        o.setEvidenceType(type);
        o.setObservationKind(kind);
        o.setGeographyLevel(COUNTY);
        o.setGeographyCode(MIAMI_DADE);
        o.setGeographyName("Miami-Dade");
        o.setPeriodStart(start);
        o.setPeriodEnd(end);
        return o;
    }

    private static MarketEvidenceObservation sales(String source, YearMonth month, int count) {
        MarketEvidenceObservation o = row(source, MarketEvidenceType.SALE, MarketObservationKind.ACTUAL,
                month.atDay(1), month.atEndOfMonth());
        o.setSaleCount(count);
        return o;
    }

    private static MarketEvidenceObservation listings(String source, YearMonth month, Integer active, Integer fresh,
                                                      String daysOnMarket, Integer reduced) {
        MarketEvidenceObservation o = row(source, MarketEvidenceType.ASKING, MarketObservationKind.ACTUAL,
                month.atDay(1), month.atEndOfMonth());
        o.setActiveListingCount(active);
        o.setNewListingCount(fresh);
        o.setMedianDaysOnMarket(daysOnMarket == null ? null : new BigDecimal(daysOnMarket));
        o.setPriceReducedCount(reduced);
        return o;
    }

    /** A seven-day observation: sales or active listings of one week. */
    private static MarketEvidenceObservation week(String source, MarketEvidenceType type, LocalDate start, int count) {
        MarketEvidenceObservation o = row(source, type, MarketObservationKind.ACTUAL, start, start.plusDays(6));
        if (type == MarketEvidenceType.SALE) o.setSaleCount(count);
        else o.setActiveListingCount(count);
        return o;
    }

    /** In the repository's order: oldest period first, then shortest, type and source. */
    private static List<MarketEvidenceObservation> sorted(List<MarketEvidenceObservation> rows) {
        List<MarketEvidenceObservation> list = new ArrayList<>(rows);
        list.sort(Comparator.comparing(MarketEvidenceObservation::getPeriodStart)
                .thenComparing(MarketEvidenceObservation::getPeriodEnd)
                .thenComparing(MarketEvidenceObservation::getEvidenceType)
                .thenComparing(MarketEvidenceObservation::getSource));
        return list;
    }

    /**
     * January to June 2026 of provider A: sales 100, 100, 110, 120, 130, 100 (660, 110 a month); active listings 500
     * to 600 by 20 (average 550); 100 new listings a month; in June 45 days on market and 150 price reductions.
     */
    private static List<MarketEvidenceObservation> sixMonthsOfA() {
        int[] sales = {100, 100, 110, 120, 130, 100};
        List<MarketEvidenceObservation> rows = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            YearMonth month = YearMonth.of(2026, i + 1);
            rows.add(sales(A, month, sales[i]));
            rows.add(i == 5 ? listings(A, month, 600, 100, "45", 150) : listings(A, month, 500 + 20 * i, 100, null, null));
        }
        return rows;
    }

    /** June 2025 of provider A: 80 recorded sales, the month the June 2026 sales are compared with. */
    private void givenJune2025(MarketEvidenceObservation... extra) {
        List<MarketEvidenceObservation> rows = new ArrayList<>(List.of(extra));
        rows.add(sales(A, YearMonth.of(2025, 6), 80));
        when(observations.findInPeriod(COUNTY, MIAMI_DADE, LocalDate.of(2025, 6, 1), LocalDate.of(2025, 6, 30)))
                .thenReturn(sorted(rows));
    }

    private void givenPeriod(MarketGeographyLevel level, String code, LocalDate from, LocalDate to,
                             List<MarketEvidenceObservation> rows) {
        when(observations.findInPeriod(level, code, from, to)).thenReturn(sorted(rows));
    }

    private static IndicatorDTO indicator(MarketInventoryDemandDTO result, String code) {
        return Stream.concat(result.getInventory().stream(), result.getDemand().stream())
                .filter(i -> i.getCode().equals(code)).findFirst().orElseThrow();
    }

    private static EconomicIndicatorObservationDTO economic(String period, LocalDate start, LocalDate end, String value) {
        return new EconomicIndicatorObservationDTO(MIAMI_DADE, "Miami-Dade County, FL", period, start, end,
                new BigDecimal(value), "ESTIMATE", "series", "2026", "https://example.org", null, 0, null, null, null);
    }

    // ---------------------------------------------------------------- tests

    @Test
    @DisplayName("When the level is missing, only one date is given or to is before from, then 400 and nothing read")
    void whenInvalidInput_thenRefused() {
        assertThatThrownBy(() -> service.getInventoryDemand(null, MIAMI_DADE, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.getInventoryDemand(COUNTY, MIAMI_DADE, JAN_1, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.getInventoryDemand(COUNTY, MIAMI_DADE, JUN_30, JAN_1, null))
                .hasMessage("to must not be before from");
        assertThatThrownBy(() -> service.getInventoryDemand(MarketGeographyLevel.ZIP, "3313", null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(observations, economicIndicators);
    }

    @Test
    @DisplayName("When one provider has six calendar months, then every market indicator is computed from them")
    void whenMonthlyData_thenIndicators() {
        givenPeriod(COUNTY, MIAMI_DADE, JAN_1, JUN_30, sixMonthsOfA());
        givenJune2025();

        MarketInventoryDemandDTO result = service.getInventoryDemand(COUNTY, MIAMI_DADE, JAN_1, JUN_30, null);

        assertThat(result.isDefaultPeriod()).isFalse();
        assertThat(result.getSource()).isEqualTo(A);
        assertThat(result.getGeographyName()).isEqualTo("Miami-Dade");
        assertThat(result.getNonMonthlyExcluded()).isZero();

        IndicatorDTO active = indicator(result, "ACTIVE_LISTINGS");
        assertThat(active.getValue()).isEqualByComparingTo("600");
        assertThat(active.getPeriodStart()).isEqualTo(LocalDate.of(2026, 6, 1));
        assertThat(active.getPeriodEnd()).isEqualTo(JUN_30);
        assertThat(indicator(result, "ACTIVE_LISTINGS_AVERAGE").getValue()).isEqualByComparingTo("550.0");
        assertThat(indicator(result, "ACTIVE_LISTINGS_AVERAGE").getObservations()).isEqualTo(6);
        assertThat(indicator(result, "NEW_LISTINGS").getValue()).isEqualByComparingTo("600");
        assertThat(indicator(result, "MEDIAN_DAYS_ON_MARKET").getValue()).isEqualByComparingTo("45");
        assertThat(indicator(result, "PRICE_REDUCED_SHARE").getValue()).isEqualByComparingTo("25.0");
        // 600 active listings / 110 sales a month
        IndicatorDTO supply = indicator(result, "MONTHS_OF_SUPPLY");
        assertThat(supply.getValue()).isEqualByComparingTo("5.5");
        assertThat(supply.getObservations()).isEqualTo(6);

        assertThat(indicator(result, "RECORDED_SALES").getValue()).isEqualByComparingTo("100");
        assertThat(indicator(result, "RECORDED_SALES_TOTAL").getValue()).isEqualByComparingTo("660");
        IndicatorDTO change = indicator(result, "RECORDED_SALES_CHANGE");
        assertThat(change.getValue()).isEqualByComparingTo("25.0");
        assertThat(change.getPreviousValue()).isEqualByComparingTo("80");
        assertThat(change.getPreviousPeriodStart()).isEqualTo(LocalDate.of(2025, 6, 1));
        // 100 sales / 600 active listings in June
        assertThat(indicator(result, "ABSORPTION_RATE").getValue()).isEqualByComparingTo("16.7");
        Stream.concat(result.getInventory().stream(), result.getDemand().stream().limit(4))
                .forEach(i -> assertThat(i.getStatus()).as(i.getCode())
                        .isEqualTo(MarketInventoryDemandDTO.STATUS_AVAILABLE));
        assertThat(result.getOmittedMeasures()).extracting(MarketInventoryDemandDTO.OmittedMeasureDTO::getCode)
                .contains("PENDING_SALES", "SALE_TO_LIST_RATIO");
    }

    @Test
    @DisplayName("When weekly rows sit next to the monthly ones, then they are left out and counted, and the figures "
            + "are those of the months")
    void whenWeeklyNextToMonthly_thenWeeksLeftOut() {
        List<MarketEvidenceObservation> rows = new ArrayList<>(sixMonthsOfA());
        // the same provider's weeks of June, which start on the same day as the June month
        for (LocalDate start = LocalDate.of(2026, 6, 1); start.isBefore(LocalDate.of(2026, 6, 29)); start = start.plusDays(7)) {
            rows.add(week(A, MarketEvidenceType.SALE, start, 25));
            rows.add(week(A, MarketEvidenceType.ASKING, start, 600));
        }
        // another provider with weekly figures only
        rows.add(week(WEEKLY, MarketEvidenceType.SALE, LocalDate.of(2026, 3, 2), 30));
        givenPeriod(COUNTY, MIAMI_DADE, JAN_1, JUN_30, rows);
        // June 2025 also has a week starting on the 1st: it is not a month to compare with
        givenJune2025(week(A, MarketEvidenceType.SALE, LocalDate.of(2025, 6, 1), 20));

        MarketInventoryDemandDTO result = service.getInventoryDemand(COUNTY, MIAMI_DADE, JAN_1, JUN_30, null);

        assertThat(result.getSource()).isEqualTo(A);
        assertThat(result.getOtherSources()).containsExactly(WEEKLY);
        assertThat(result.getNonMonthlyExcluded()).isEqualTo(8);
        assertThat(indicator(result, "MONTHS_OF_SUPPLY").getValue()).isEqualByComparingTo("5.5");
        assertThat(indicator(result, "ABSORPTION_RATE").getValue()).isEqualByComparingTo("16.7");
        assertThat(indicator(result, "RECORDED_SALES").getValue()).isEqualByComparingTo("100");
        assertThat(indicator(result, "RECORDED_SALES").getPeriodEnd()).isEqualTo(JUN_30);
        assertThat(indicator(result, "RECORDED_SALES_TOTAL").getValue()).isEqualByComparingTo("660");
        assertThat(indicator(result, "RECORDED_SALES_CHANGE").getValue()).isEqualByComparingTo("25.0");
        assertThat(indicator(result, "RECORDED_SALES_CHANGE").getPreviousValue()).isEqualByComparingTo("80");
    }

    @Test
    @DisplayName("When a provider publishes weekly rows only, then no market indicator is computed and the reason "
            + "says why")
    void whenWeeklyOnly_thenNoData() {
        // the review's example: 250 sales and 6,000 listings a week, which read as months gave 24 months of supply
        List<MarketEvidenceObservation> rows = new ArrayList<>();
        for (LocalDate start = JAN_1; start.isBefore(LocalDate.of(2026, 6, 25)); start = start.plusDays(7)) {
            rows.add(week(WEEKLY, MarketEvidenceType.SALE, start, 250));
            rows.add(week(WEEKLY, MarketEvidenceType.ASKING, start, 6000));
        }
        givenPeriod(COUNTY, MIAMI_DADE, JAN_1, JUN_30, rows);

        MarketInventoryDemandDTO result = service.getInventoryDemand(COUNTY, MIAMI_DADE, JAN_1, JUN_30, WEEKLY);

        assertThat(result.getSource()).isEqualTo(WEEKLY);
        assertThat(result.getNonMonthlyExcluded()).isEqualTo(rows.size());
        for (String code : List.of("ACTIVE_LISTINGS", "MONTHS_OF_SUPPLY", "RECORDED_SALES", "RECORDED_SALES_TOTAL",
                "RECORDED_SALES_CHANGE", "ABSORPTION_RATE")) {
            IndicatorDTO i = indicator(result, code);
            assertThat(i.getStatus()).as(code).isEqualTo(MarketInventoryDemandDTO.STATUS_NO_DATA);
            assertThat(i.getValue()).as(code).isNull();
        }
        assertThat(indicator(result, "MONTHS_OF_SUPPLY").getStatusReason())
                .contains("calendar-month").contains(rows.size() + " observations of other periods");
    }

    @Test
    @DisplayName("When no period is given, then it ends with the newest calendar month (a newer week or estimate is "
            + "ignored, also on a later page), and with source, with that provider's newest month")
    void whenDefaultPeriod_thenNewestCalendarMonth() {
        MarketEvidenceObservation julyWeek = week(A, MarketEvidenceType.SALE, LocalDate.of(2026, 7, 1), 30);
        MarketEvidenceObservation julyEstimate = row(A, MarketEvidenceType.SALE, MarketObservationKind.ESTIMATE,
                LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        PageRequest first = PageRequest.of(0, 100);
        when(observations.findMarket(COUNTY, MIAMI_DADE, null, null, null, null, first))
                .thenReturn(new PageImpl<>(List.of(julyWeek, julyEstimate), first, 101));
        when(observations.findMarket(COUNTY, MIAMI_DADE, null, null, null, null, first.next()))
                .thenReturn(new PageImpl<>(List.of(sales(A, YearMonth.of(2026, 6), 100)), first.next(), 101));
        when(observations.findMarket(COUNTY, MIAMI_DADE, null, B, null, null, first))
                .thenReturn(new PageImpl<>(List.of(sales(B, YearMonth.of(2026, 4), 40)), first, 1));

        MarketInventoryDemandDTO any = service.getInventoryDemand(COUNTY, MIAMI_DADE, null, null, null);
        MarketInventoryDemandDTO fromB = service.getInventoryDemand(COUNTY, MIAMI_DADE, null, null, " prov_b ");

        assertThat(any.isDefaultPeriod()).isTrue();
        assertThat(any.getPeriodFrom()).isEqualTo(LocalDate.of(2025, 7, 1));
        assertThat(any.getPeriodTo()).isEqualTo(JUN_30);
        verify(observations).findInPeriod(COUNTY, MIAMI_DADE, LocalDate.of(2025, 7, 1), JUN_30);
        assertThat(fromB.getPeriodFrom()).isEqualTo(LocalDate.of(2025, 5, 1));
        assertThat(fromB.getPeriodTo()).isEqualTo(LocalDate.of(2026, 4, 30));
        verify(observations, never()).findLatestPeriodEnd(any(), any(), any());
    }

    @Test
    @DisplayName("Our recorded sales (SCRUM-220) neither set the default period nor are chosen unless asked for, even "
            + "with more and newer months")
    void recordedSalesOnlyWhenAsked() {
        // newest first: recorded sales of December back to July 2026, then provider A's June
        List<MarketEvidenceObservation> newestFirst = new ArrayList<>();
        for (int m = 12; m >= 7; m--) newestFirst.add(sales(RECORDED, YearMonth.of(2026, m), 900));
        newestFirst.add(sales(A, YearMonth.of(2026, 6), 100));
        PageRequest first = PageRequest.of(0, 100);
        when(observations.findMarket(COUNTY, MIAMI_DADE, null, null, null, null, first))
                .thenReturn(new PageImpl<>(newestFirst, first, newestFirst.size()));
        // the twelve months to June 2026: A has six, the recorded sales all twelve
        List<MarketEvidenceObservation> rows = new ArrayList<>(sixMonthsOfA());
        for (YearMonth month = YearMonth.of(2025, 7); !month.isAfter(YearMonth.of(2026, 6)); month = month.plusMonths(1)) {
            rows.add(sales(RECORDED, month, 900));
        }
        givenPeriod(COUNTY, MIAMI_DADE, LocalDate.of(2025, 7, 1), JUN_30, rows);
        givenPeriod(COUNTY, MIAMI_DADE, JAN_1, JUN_30, rows.stream()
                .filter(o -> !o.getPeriodStart().isBefore(JAN_1)).toList());

        MarketInventoryDemandDTO chosen = service.getInventoryDemand(COUNTY, MIAMI_DADE, null, null, null);

        assertThat(chosen.getPeriodFrom()).isEqualTo(LocalDate.of(2025, 7, 1));
        assertThat(chosen.getPeriodTo()).isEqualTo(JUN_30);
        assertThat(chosen.getSource()).isEqualTo(A);
        assertThat(chosen.getOtherSources()).containsExactly(RECORDED);
        assertThat(indicator(chosen, "RECORDED_SALES").getValue()).isEqualByComparingTo("100");
        assertThat(indicator(chosen, "ACTIVE_LISTINGS").getValue()).isEqualByComparingTo("600");

        MarketInventoryDemandDTO asked = service.getInventoryDemand(COUNTY, MIAMI_DADE, JAN_1, JUN_30,
                "county_appraiser_sales");

        assertThat(asked.getSource()).isEqualTo(RECORDED);
        assertThat(asked.getOtherSources()).containsExactly(A);
        assertThat(indicator(asked, "RECORDED_SALES").getValue()).isEqualByComparingTo("900");
        assertThat(indicator(asked, "ACTIVE_LISTINGS").getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_NO_DATA);
    }

    @Test
    @DisplayName("When nothing monthly has been imported, then no period and every market indicator NO_DATA")
    void whenNothingImported_thenNoPeriod() {
        when(observations.findMarket(eq(COUNTY), eq(MIAMI_DADE), isNull(), isNull(), isNull(), isNull(), any()))
                .thenReturn(new PageImpl<>(List.of()));

        MarketInventoryDemandDTO result = service.getInventoryDemand(COUNTY, MIAMI_DADE, null, null, null);

        assertThat(result.getPeriodFrom()).isNull();
        assertThat(result.getSource()).isNull();
        assertThat(indicator(result, "ACTIVE_LISTINGS").getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_NO_DATA);
        assertThat(indicator(result, "ACTIVE_LISTINGS").getStatusReason())
                .startsWith("No actual calendar-month market evidence has been imported for this market");
        verify(observations, never()).findInPeriod(any(), any(), any(), any());
    }

    @Test
    @DisplayName("When several providers report, then the one with the most months is used, the others listed and "
            + "its estimates counted; source picks another one")
    void whenSeveralProviders_thenMostMonths() {
        List<MarketEvidenceObservation> rows = new ArrayList<>(sixMonthsOfA());
        for (int m = 4; m <= 6; m++) rows.add(sales(B, YearMonth.of(2026, m), 300));
        rows.add(row(A, MarketEvidenceType.SALE, MarketObservationKind.ESTIMATE, LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 6, 30)));
        givenPeriod(COUNTY, MIAMI_DADE, JAN_1, JUN_30, rows);
        givenJune2025();

        MarketInventoryDemandDTO chosen = service.getInventoryDemand(COUNTY, MIAMI_DADE, JAN_1, JUN_30, null);
        MarketInventoryDemandDTO fromB = service.getInventoryDemand(COUNTY, MIAMI_DADE, JAN_1, JUN_30, "prov_b");

        assertThat(chosen.getSource()).isEqualTo(A);
        assertThat(chosen.getOtherSources()).containsExactly(B);
        assertThat(chosen.getEstimatesExcluded()).isEqualTo(1);
        assertThat(chosen.getNonMonthlyExcluded()).isZero();
        assertThat(fromB.getSource()).isEqualTo(B);
        assertThat(fromB.getOtherSources()).containsExactly(A);
        assertThat(indicator(fromB, "RECORDED_SALES_TOTAL").getValue()).isEqualByComparingTo("900");
        // B has no listings: inventory NO_DATA, never 0
        assertThat(indicator(fromB, "ACTIVE_LISTINGS").getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_NO_DATA);
        assertThat(indicator(fromB, "ACTIVE_LISTINGS").getValue()).isNull();
        assertThat(indicator(fromB, "ABSORPTION_RATE").getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_NO_DATA);
    }

    @Test
    @DisplayName("When there are fewer than 3 months or 10 listings, then INSUFFICIENT_DATA with the reason and no "
            + "value; single-month counts are still given")
    void whenSmallSample_thenInsufficient() {
        LocalDate from = LocalDate.of(2026, 5, 1);
        givenPeriod(MarketGeographyLevel.ZIP, "33401", from, JUN_30, List.of(
                sales(A, YearMonth.of(2026, 5), 3), sales(A, YearMonth.of(2026, 6), 4),
                listings(A, YearMonth.of(2026, 5), 5, 2, "30", 1), listings(A, YearMonth.of(2026, 6), 6, 2, "31", 2)));

        MarketInventoryDemandDTO result = service.getInventoryDemand(MarketGeographyLevel.ZIP, "33401", from, JUN_30, null);

        assertThat(indicator(result, "ACTIVE_LISTINGS").getValue()).isEqualByComparingTo("6");
        assertThat(indicator(result, "RECORDED_SALES").getValue()).isEqualByComparingTo("4");
        for (String code : List.of("ACTIVE_LISTINGS_AVERAGE", "NEW_LISTINGS", "RECORDED_SALES_TOTAL", "MONTHS_OF_SUPPLY",
                "PRICE_REDUCED_SHARE", "ABSORPTION_RATE")) {
            IndicatorDTO i = indicator(result, code);
            assertThat(i.getStatus()).as(code).isEqualTo(MarketInventoryDemandDTO.STATUS_INSUFFICIENT_DATA);
            assertThat(i.getValue()).as(code).isNull();
            assertThat(i.getStatusReason()).as(code).isNotBlank();
        }
        assertThat(indicator(result, "ABSORPTION_RATE").getStatusReason()).contains("6 active listings");
    }

    @Test
    @DisplayName("When a market has listings but no sales, then sales, months of supply and absorption are NO_DATA")
    void whenNoSales_thenDemandNoData() {
        List<MarketEvidenceObservation> rows = sixMonthsOfA().stream()
                .filter(o -> o.getEvidenceType() == MarketEvidenceType.ASKING).toList();
        givenPeriod(COUNTY, MIAMI_DADE, JAN_1, JUN_30, rows);

        MarketInventoryDemandDTO result = service.getInventoryDemand(COUNTY, MIAMI_DADE, JAN_1, JUN_30, null);

        assertThat(indicator(result, "ACTIVE_LISTINGS").getValue()).isEqualByComparingTo("600");
        for (String code : List.of("RECORDED_SALES", "RECORDED_SALES_TOTAL", "RECORDED_SALES_CHANGE",
                "MONTHS_OF_SUPPLY", "ABSORPTION_RATE")) {
            assertThat(indicator(result, code).getStatus()).as(code).isEqualTo(MarketInventoryDemandDTO.STATUS_NO_DATA);
            assertThat(indicator(result, code).getValue()).as(code).isNull();
        }
    }

    @Test
    @DisplayName("When the market is a county, then population, migration and employment come from the economic "
            + "indicators up to the end of the period")
    void whenCounty_thenEconomicContext() {
        givenPeriod(COUNTY, MIAMI_DADE, JAN_1, JUN_30, sixMonthsOfA());
        givenJune2025();
        when(economicIndicators.findObservations("POPULATION", MIAMI_DADE, false, null, JUN_30)).thenReturn(List.of(
                economic("2024", LocalDate.of(2024, 7, 1), LocalDate.of(2024, 12, 31), "2700000"),
                economic("2025", LocalDate.of(2025, 7, 1), LocalDate.of(2025, 12, 31), "2727000")));
        when(economicIndicators.findObservations("NET_MIGRATION", MIAMI_DADE, false, null, JUN_30)).thenReturn(List.of(
                economic("2025", LocalDate.of(2024, 7, 1), LocalDate.of(2025, 6, 30), "15000")));
        when(economicIndicators.findObservations("EMPLOYMENT", MIAMI_DADE, true, null, JUN_30)).thenReturn(List.of(
                economic("2025-06", LocalDate.of(2025, 6, 1), LocalDate.of(2025, 6, 30), "1300000"),
                economic("2026-06", LocalDate.of(2026, 6, 1), JUN_30, "1326000")));

        MarketInventoryDemandDTO result = service.getInventoryDemand(COUNTY, MIAMI_DADE, JAN_1, JUN_30, null);

        IndicatorDTO population = indicator(result, "POPULATION_CHANGE");
        assertThat(population.getValue()).isEqualByComparingTo("1.0");
        assertThat(population.getPreviousValue()).isEqualByComparingTo("2700000");
        assertThat(population.getSource()).isEqualTo("CENSUS_PEP");
        assertThat(indicator(result, "NET_MIGRATION").getValue()).isEqualByComparingTo("15000");
        assertThat(indicator(result, "EMPLOYMENT_CHANGE").getValue()).isEqualByComparingTo("2.0");
        assertThat(indicator(result, "EMPLOYMENT_CHANGE").getSource()).isEqualTo("BLS_LAUS");
    }

    @Test
    @DisplayName("When the market is a ZIP, or V51 is not applied, then the county context is NO_DATA with the "
            + "reason and the economic indicators are not read")
    void whenNotCountyOrNoTable_thenContextNoData() {
        givenPeriod(MarketGeographyLevel.ZIP, "33139", JAN_1, JUN_30, List.of());
        givenPeriod(COUNTY, MIAMI_DADE, JAN_1, JUN_30, sixMonthsOfA());
        givenJune2025();

        MarketInventoryDemandDTO zip = service.getInventoryDemand(MarketGeographyLevel.ZIP, "33139", JAN_1, JUN_30, null);
        when(scopes.hasTable(MarketInventoryDemandServiceImpl.ECONOMIC_INDICATOR_TABLE)).thenReturn(false);
        MarketInventoryDemandDTO county = service.getInventoryDemand(COUNTY, MIAMI_DADE, JAN_1, JUN_30, null);

        for (String code : List.of("POPULATION_CHANGE", "NET_MIGRATION", "EMPLOYMENT_CHANGE")) {
            assertThat(indicator(zip, code).getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_NO_DATA);
            assertThat(indicator(zip, code).getStatusReason()).startsWith("Published per county only");
            assertThat(indicator(county, code).getStatus()).isEqualTo(MarketInventoryDemandDTO.STATUS_NO_DATA);
            assertThat(indicator(county, code).getStatusReason()).contains("migration V51 not applied");
        }
        // the market indicators still answer without V51
        assertThat(indicator(county, "MONTHS_OF_SUPPLY").getValue()).isEqualByComparingTo("5.5");
        verify(economicIndicators, never()).findObservations(anyString(), anyString(), anyBoolean(), any(), any());
    }
}

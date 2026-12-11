package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.geointelli.ai.property.service.dto.MarketInventoryDemandDTO;
import com.geointelli.ai.property.service.dto.MarketInventoryDemandDTO.IndicatorDTO;
import com.geointelli.ai.property.service.dto.MarketPriceStatisticsDTO;
import com.geointelli.ai.property.service.dto.MarketPriceStatisticsDTO.ListingStatisticsDTO;
import com.geointelli.ai.property.service.dto.MarketPriceStatisticsDTO.RentStatisticsDTO;
import com.geointelli.ai.property.service.dto.MarketPriceStatisticsDTO.SalesStatisticsDTO;
import com.geointelli.ai.property.service.dto.MarketSummaryDTO;
import com.geointelli.ai.property.service.dto.MarketSummaryDTO.SectionDTO;
import com.geointelli.ai.property.service.entity.MarketGeographyLevel;
import com.geointelli.ai.property.service.service.MarketInventoryDemandService;
import com.geointelli.ai.property.service.service.MarketPriceStatisticsService;

/**
 * SCRUM-136: the summary reads the market id, passes the same inputs to both statistic services and copies their
 * statuses, reasons, sources and dates into one line per section, without computing any statistic.
 */
class MarketSummaryServiceImplTest {
    private static final String AVAILABLE = "AVAILABLE";
    private static final String INSUFFICIENT = "INSUFFICIENT_DATA";
    private static final String NO_DATA = "NO_DATA";
    private static final LocalDate FROM = LocalDate.of(2025, 12, 1);
    private static final LocalDate TO = LocalDate.of(2026, 11, 30);

    private final MarketPriceStatisticsService prices = mock(MarketPriceStatisticsService.class);
    private final MarketInventoryDemandService inventory = mock(MarketInventoryDemandService.class);
    private final MarketSummaryServiceImpl service = new MarketSummaryServiceImpl(prices, inventory);

    private static MarketPriceStatisticsDTO prices(String sales, String listings, String asking, String achieved) {
        MarketPriceStatisticsDTO dto = new MarketPriceStatisticsDTO();
        dto.setGeographyLevel(MarketGeographyLevel.COUNTY);
        dto.setGeographyCode("12086");
        dto.setGeographyName("Miami-Dade");
        dto.setPeriodFrom(FROM);
        dto.setPeriodTo(TO);
        SalesStatisticsDTO salesBlock = new SalesStatisticsDTO();
        salesBlock.setStatus(sales);
        salesBlock.setStatusReason(AVAILABLE.equals(sales) ? null : "2 months of data, at least 3 are needed");
        salesBlock.setSource("REALTOR_COM_RESEARCH");
        salesBlock.setSourceReleaseDate(LocalDate.of(2026, 12, 5));
        salesBlock.setLatestPeriodEnd(TO);
        salesBlock.setMonths(AVAILABLE.equals(sales) ? 12 : 2);
        dto.setSales(salesBlock);
        ListingStatisticsDTO listingBlock = new ListingStatisticsDTO();
        listingBlock.setStatus(listings);
        listingBlock.setSource("REALTOR_COM_RESEARCH");
        listingBlock.setLatestPeriodEnd(TO);
        listingBlock.setMonths(AVAILABLE.equals(listings) ? 12 : 0);
        dto.setListings(listingBlock);
        dto.getRents().setAsking(rent(asking, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31)));
        dto.getRents().setAchieved(rent(achieved, LocalDate.of(2019, 1, 1), LocalDate.of(2023, 12, 31)));
        return dto;
    }

    private static RentStatisticsDTO rent(String status, LocalDate start, LocalDate end) {
        RentStatisticsDTO rent = new RentStatisticsDTO();
        rent.setStatus(status);
        if (!NO_DATA.equals(status)) {
            rent.setSource("US_CENSUS_ACS");
            rent.setSourceReleaseDate(LocalDate.of(2024, 12, 12));
            rent.setPeriodStart(start);
            rent.setPeriodEnd(end);
        } else {
            rent.setStatusReason("No rent observation for this market");
        }
        return rent;
    }

    private static IndicatorDTO indicator(String code, String status, LocalDate end) {
        IndicatorDTO indicator = new IndicatorDTO();
        indicator.setCode(code);
        indicator.setStatus(status);
        indicator.setPeriodEnd(end);
        return indicator;
    }

    private static MarketInventoryDemandDTO indicators(List<IndicatorDTO> inventory, List<IndicatorDTO> demand) {
        MarketInventoryDemandDTO dto = new MarketInventoryDemandDTO();
        dto.setGeographyLevel(MarketGeographyLevel.COUNTY);
        dto.setGeographyCode("12086");
        dto.setPeriodFrom(FROM);
        dto.setPeriodTo(TO);
        dto.setSource("REALTOR_COM_RESEARCH");
        dto.setInventory(inventory);
        dto.setDemand(demand);
        return dto;
    }

    private static SectionDTO section(MarketSummaryDTO summary, String name) {
        return summary.getSections().stream().filter(s -> name.equals(s.getSection())).findFirst().orElseThrow();
    }

    private void given(MarketPriceStatisticsDTO price, MarketInventoryDemandDTO indicators) {
        when(prices.getPriceStatistics(any(), anyString(), any(), any(), any(), any())).thenReturn(price);
        when(inventory.getInventoryDemand(any(), anyString(), any(), any(), any())).thenReturn(indicators);
    }

    @Nested
    @DisplayName("Market and inputs")
    class Inputs {

        @Test
        @DisplayName("The level and code go to both services with the same period and source; rentSource to prices")
        void marketIdIsSplitIntoLevelAndCode() {
            given(prices(AVAILABLE, AVAILABLE, AVAILABLE, AVAILABLE), indicators(List.of(), List.of()));

            MarketSummaryDTO summary = service.getSummary(" county-12086 ", FROM, TO, "ZILLOW_RESEARCH",
                    "US_CENSUS_ACS");

            verify(prices).getPriceStatistics(MarketGeographyLevel.COUNTY, "12086", FROM, TO, "ZILLOW_RESEARCH",
                    "US_CENSUS_ACS");
            verify(inventory).getInventoryDemand(MarketGeographyLevel.COUNTY, "12086", FROM, TO, "ZILLOW_RESEARCH");
            assertThat(summary.getMarketId()).isEqualTo("COUNTY-12086");
            assertThat(summary.getGeographyName()).isEqualTo("Miami-Dade");
            assertThat(summary.getRequestedFrom()).isEqualTo(FROM);
            assertThat(summary.getRequestedTo()).isEqualTo(TO);
            assertThat(summary.getGeneratedAt()).isNotNull();
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = { "  ", "12086", "TOWN-12086", "COUNTY-", "COUNTY 12086", "ZIP-331 39" })
        @DisplayName("A missing or malformed marketId is a 400 before any service is called")
        void invalidMarketId(String marketId) {
            assertThatThrownBy(() -> service.getSummary(marketId, null, null, null, null))
                    .isInstanceOf(IllegalArgumentException.class);
            verifyNoInteractions(prices, inventory);
        }

        @Test
        @DisplayName("A code or period the price service rejects is a 400; the other service is not called")
        void serviceValidationIsKept() {
            when(prices.getPriceStatistics(any(), anyString(), any(), any(), any(), any()))
                    .thenThrow(new IllegalArgumentException("to must not be before from"));

            assertThatThrownBy(() -> service.getSummary("ZIP-33139", TO, FROM, null, null))
                    .isInstanceOf(IllegalArgumentException.class).hasMessage("to must not be before from");
            verifyNoInteractions(inventory);
        }
    }

    @Nested
    @DisplayName("Sections and status")
    class Sections {

        @Test
        @DisplayName("Every section AVAILABLE: COMPLETE, with freshness and coverage copied from the services")
        void complete() {
            given(prices(AVAILABLE, AVAILABLE, AVAILABLE, AVAILABLE),
                    indicators(List.of(indicator("ACTIVE_LISTINGS", AVAILABLE, TO)),
                            List.of(indicator("RECORDED_SALES", AVAILABLE, TO))));

            MarketSummaryDTO summary = service.getSummary("COUNTY-12086", null, null, null, null);

            assertThat(summary.getStatus()).isEqualTo(MarketSummaryDTO.STATUS_COMPLETE);
            assertThat(summary.getSections()).extracting(SectionDTO::getSection).containsExactly("SALES",
                    "LISTINGS", "ASKING_RENTS", "ACHIEVED_RENTS", "INVENTORY", "DEMAND");
            SectionDTO sales = section(summary, "SALES");
            assertThat(sales.getSource()).isEqualTo("REALTOR_COM_RESEARCH");
            assertThat(sales.getSourceReleaseDate()).isEqualTo(LocalDate.of(2026, 12, 5));
            assertThat(sales.getLatestDataDate()).isEqualTo(TO);
            assertThat(sales.getMonthsWithData()).isEqualTo(12);
            assertThat(sales.getMonthsInPeriod()).isEqualTo(12);
            SectionDTO achieved = section(summary, "ACHIEVED_RENTS");
            assertThat(achieved.getPeriodFrom()).isEqualTo(LocalDate.of(2019, 1, 1));
            assertThat(achieved.getLatestDataDate()).isEqualTo(LocalDate.of(2023, 12, 31));
            assertThat(achieved.getMonthsWithData()).isNull();
            assertThat(section(summary, "INVENTORY").getAvailableIndicators()).isEqualTo(1);
            assertThat(summary.getPrices()).isNotNull();
            assertThat(summary.getInventoryDemand()).isNotNull();
        }

        @Test
        @DisplayName("Some sections missing or thin: PARTIAL, each keeps its service's status and reason")
        void partial() {
            given(prices(INSUFFICIENT, AVAILABLE, NO_DATA, AVAILABLE),
                    indicators(List.of(indicator("ACTIVE_LISTINGS", AVAILABLE, TO),
                            indicator("MONTHS_OF_SUPPLY", INSUFFICIENT, null)),
                            List.of(indicator("RECORDED_SALES", AVAILABLE, TO),
                                    indicator("POPULATION_CHANGE", NO_DATA, null))));

            MarketSummaryDTO summary = service.getSummary("COUNTY-12086", null, null, null, null);

            assertThat(summary.getStatus()).isEqualTo(MarketSummaryDTO.STATUS_PARTIAL);
            SectionDTO sales = section(summary, "SALES");
            assertThat(sales.getStatus()).isEqualTo(INSUFFICIENT);
            assertThat(sales.getStatusReason()).isEqualTo("2 months of data, at least 3 are needed");
            assertThat(sales.getMonthsWithData()).isEqualTo(2);
            assertThat(section(summary, "ASKING_RENTS").getStatus()).isEqualTo(NO_DATA);
            assertThat(section(summary, "ASKING_RENTS").getStatusReason())
                    .isEqualTo("No rent observation for this market");
            SectionDTO stock = section(summary, "INVENTORY");
            assertThat(stock.getStatus()).isEqualTo(MarketSummaryDTO.SECTION_PARTIAL);
            assertThat(stock.getAvailableIndicators()).isEqualTo(1);
            assertThat(stock.getTotalIndicators()).isEqualTo(2);
            assertThat(stock.getStatusReason()).isEqualTo("Without a value: MONTHS_OF_SUPPLY INSUFFICIENT_DATA");
        }

        @Test
        @DisplayName("Evidence exists but no section reaches its minimum: INSUFFICIENT_DATA, no figure invented")
        void insufficient() {
            given(prices(INSUFFICIENT, INSUFFICIENT, NO_DATA, NO_DATA),
                    indicators(List.of(indicator("MONTHS_OF_SUPPLY", INSUFFICIENT, null)),
                            List.of(indicator("RECORDED_SALES", NO_DATA, null))));

            MarketSummaryDTO summary = service.getSummary("ZIP-33139", null, null, null, null);

            assertThat(summary.getStatus()).isEqualTo(MarketSummaryDTO.STATUS_INSUFFICIENT_DATA);
            assertThat(section(summary, "INVENTORY").getStatus()).isEqualTo(INSUFFICIENT);
            assertThat(section(summary, "INVENTORY").getLatestDataDate()).isNull();
            assertThat(section(summary, "DEMAND").getStatus()).isEqualTo(NO_DATA);
        }

        @Test
        @DisplayName("Nothing imported and no default period: NO_DATA, coverage left empty, never zero")
        void noData() {
            MarketPriceStatisticsDTO empty = prices(NO_DATA, NO_DATA, NO_DATA, NO_DATA);
            empty.setPeriodFrom(null);
            empty.setPeriodTo(null);
            empty.setGeographyName(null);
            empty.setGeographyLevel(MarketGeographyLevel.STATE);
            empty.setGeographyCode("FL");
            MarketInventoryDemandDTO none = indicators(List.of(), List.of());
            none.setPeriodFrom(null);
            none.setPeriodTo(null);
            given(empty, none);

            MarketSummaryDTO summary = service.getSummary("STATE-fl", null, null, null, null);

            assertThat(summary.getStatus()).isEqualTo(MarketSummaryDTO.STATUS_NO_DATA);
            assertThat(summary.getMarketId()).isEqualTo("STATE-FL");
            assertThat(summary.getGeographyName()).isNull();
            assertThat(summary.getSections()).allSatisfy(s -> assertThat(s.getStatus()).isEqualTo(NO_DATA));
            SectionDTO sales = section(summary, "SALES");
            assertThat(sales.getMonthsInPeriod()).isNull();
            SectionDTO stock = section(summary, "INVENTORY");
            assertThat(stock.getAvailableIndicators()).isZero();
            assertThat(stock.getTotalIndicators()).isZero();
            assertThat(stock.getStatusReason()).isEqualTo("No indicator was computed");
        }

        @Test
        @DisplayName("A block the price service did not return is a NO_DATA section, not an error")
        void missingBlocks() {
            MarketPriceStatisticsDTO partial = prices(AVAILABLE, AVAILABLE, AVAILABLE, AVAILABLE);
            partial.setSales(null);
            partial.setRents(null);
            given(partial, indicators(List.of(), List.of()));

            MarketSummaryDTO summary = service.getSummary("COUNTY-12086", null, null, null, null);

            assertThat(section(summary, "SALES").getStatus()).isEqualTo(NO_DATA);
            assertThat(section(summary, "ASKING_RENTS").getStatus()).isEqualTo(NO_DATA);
            assertThat(section(summary, "ACHIEVED_RENTS").getStatusReason()).contains("achieved rents");
            assertThat(summary.getStatus()).isEqualTo(MarketSummaryDTO.STATUS_PARTIAL);
        }
    }
}

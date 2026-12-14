package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.web.server.ResponseStatusException;

import com.geointelli.ai.property.service.dto.ComparableCandidateRequest;
import com.geointelli.ai.property.service.dto.ComparableResponse;
import com.geointelli.ai.property.service.dto.MarketInventoryDemandDTO;
import com.geointelli.ai.property.service.dto.MarketPriceStatisticsDTO;
import com.geointelli.ai.property.service.dto.MarketSummaryDTO;
import com.geointelli.ai.property.service.dto.MarketSummaryDTO.SectionDTO;
import com.geointelli.ai.property.service.dto.RealtorMarketContextCardDTO;
import com.geointelli.ai.property.service.dto.RealtorMarketContextCardDTO.ComparablesContext;
import com.geointelli.ai.property.service.dto.RealtorMarketContextCardDTO.MarketContext;
import com.geointelli.ai.property.service.dto.RealtorMarketContextCardDTO.PropertyContext;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.repository.CrmTransactionRepository;
import com.geointelli.ai.property.service.repository.CrmTransactionRepository.ActivePropertyRow;
import com.geointelli.ai.property.service.service.ComparableService;
import com.geointelli.ai.property.service.service.CurrentUserService;
import com.geointelli.ai.property.service.service.MarketSummaryService;

/**
 * SCRUM-111: the card shows the caller's own properties, with the market summary and the comparables of the existing
 * services unchanged, names the missing evidence and keeps every period apart.
 */
class RealtorDashboardMarketContextServiceImplTest {
    private static final Long USER = 42L;
    private static final Long MIAMI_DADE = 1L;
    private static final Long PALM_BEACH = 2L;
    private static final LocalDate FROM = LocalDate.of(2025, 11, 1);
    private static final LocalDate TO = LocalDate.of(2026, 10, 31);
    private static final LocalDate SALES_FROM = LocalDate.of(2024, 12, 14);
    private static final LocalDate AS_OF = LocalDate.of(2026, 12, 14);

    private final CurrentUserService currentUser = mock(CurrentUserService.class);
    private final CrmTransactionRepository transactions = mock(CrmTransactionRepository.class);
    private final MarketSummaryService markets = mock(MarketSummaryService.class);
    private final ComparableService comparables = mock(ComparableService.class);
    private final RealtorDashboardMarketContextServiceImpl service =
        new RealtorDashboardMarketContextServiceImpl(currentUser, transactions, markets, comparables);

    @BeforeEach
    void signedIn() {
        User user = new User();
        user.setId(USER);
        when(currentUser.getCurrentUserEntity()).thenReturn(user);
        when(comparables.findComparables(any(), any())).thenReturn(found("COMPARABLES_FOUND", 14));
    }

    private record Row(Long getPropertyId, String getSource, Long getRecordId, String getStage, String getAddress,
            String getCity, String getZip, Long getCountyId, String getCountyName, String getStateCode,
            String getFipsCode) implements ActivePropertyRow {
    }

    private static ActivePropertyRow deal(long propertyId, Long countyId, String fips) {
        return new Row(propertyId, "DEAL", propertyId + 1000, "OFFER", "120 NW 5th St", "Miami", "33128", countyId,
            countyId == null ? null : "County " + countyId, countyId == null ? null : "FL", fips);
    }

    private void givenProperties(ActivePropertyRow... rows) {
        when(transactions.findActiveProperties(USER)).thenReturn(List.of(rows));
    }

    private static MarketSummaryDTO summary(String status, LocalDate from, LocalDate to) {
        MarketSummaryDTO summary = new MarketSummaryDTO();
        summary.setStatus(status);
        MarketPriceStatisticsDTO prices = new MarketPriceStatisticsDTO();
        prices.setPeriodFrom(from);
        prices.setPeriodTo(to);
        summary.setPrices(prices);
        for (LocalDate latest : new LocalDate[] { to.minusMonths(1), null, to }) {
            SectionDTO section = new SectionDTO();
            section.setLatestDataDate(latest);
            summary.getSections().add(section);
        }
        return summary;
    }

    private void givenMarket(String fips, MarketSummaryDTO summary) {
        when(markets.getSummary("COUNTY-" + fips, null, null, null, null)).thenReturn(summary);
    }

    private static ComparableResponse found(String status, int count) {
        ComparableResponse response = new ComparableResponse();
        response.setStatus(status);
        response.setConsideredCandidates(count);
        response.setMinimumCandidates(3);
        response.setSaleDateFrom(SALES_FROM);
        response.setAsOfDate(AS_OF);
        response.setWarnings(List.of("a limit of the evidence"));
        return response;
    }

    @Test
    @DisplayName("A property shows its record, its county market unchanged and its comparables, each with its own dates")
    void completeProperty() {
        givenProperties(deal(1201, MIAMI_DADE, "12086"));
        MarketSummaryDTO summary = summary(MarketSummaryDTO.STATUS_COMPLETE, FROM, TO);
        givenMarket("12086", summary);

        RealtorMarketContextCardDTO card = service.getMarketContextCard(null, 3);

        assertThat(card.getScope()).isEqualTo("CURRENT_USER");
        assertThat(card.getGeneratedAt()).isNotNull();
        assertThat(card.getStatus()).isEqualTo("OK");
        assertThat(card.getUnavailableReason()).isNull();
        assertThat(card.getError()).isNull();
        assertThat(card.getLimit()).isEqualTo(3);
        assertThat(card.getActivePropertyCount()).isEqualTo(1);
        assertThat(card.getNote()).isNotBlank();
        assertThat(card.getProperties()).containsExactly(new PropertyContext(1201L, "120 NW 5th St", "Miami", "33128",
            "DEAL", 2201L, "OFFER", "/api/transactions/2201", MIAMI_DADE, null,
            new ComparablesContext("COMPARABLES_FOUND", 14, 3, false, SALES_FROM, AS_OF,
                List.of("a limit of the evidence"), "/api/properties/id/1201/comparables")));
        assertThat(card.getMarkets()).containsExactly(new MarketContext(MIAMI_DADE, "County 1", "FL", "COUNTY-12086",
            "OK", null, FROM, TO, TO, "/api/markets/COUNTY-12086/summary", summary));
        // same search as the link without parameters
        verify(comparables).findComparables(1201L, new ComparableCandidateRequest());
    }

    @Test
    @DisplayName("A lead links to the lead")
    void leadLink() {
        givenProperties(new Row(3405L, "LEAD", 7L, "CONTACTED", null, null, null, null, null, null, null));

        PropertyContext property = service.getMarketContextCard(null, 3).getProperties().get(0);

        assertThat(property.source()).isEqualTo("LEAD");
        assertThat(property.recordLink()).isEqualTo("/api/leads/7");
    }

    @Test
    @DisplayName("Two properties of one county: its market is read and listed once")
    void oneMarketPerCounty() {
        givenProperties(deal(1, MIAMI_DADE, "12086"), deal(2, MIAMI_DADE, "12086"));
        givenMarket("12086", summary(MarketSummaryDTO.STATUS_COMPLETE, FROM, TO));

        RealtorMarketContextCardDTO card = service.getMarketContextCard(null, 3);

        assertThat(card.getProperties()).hasSize(2);
        assertThat(card.getMarkets()).hasSize(1);
        verify(markets, times(1)).getSummary(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Two counties with different periods: each market keeps its own dates")
    void periodsStayApart() {
        givenProperties(deal(1, MIAMI_DADE, "12086"), deal(2, PALM_BEACH, "12099"));
        givenMarket("12086", summary(MarketSummaryDTO.STATUS_COMPLETE, FROM, TO));
        givenMarket("12099", summary(MarketSummaryDTO.STATUS_PARTIAL, FROM.minusMonths(6), TO.minusMonths(6)));

        List<MarketContext> shown = service.getMarketContextCard(null, 3).getMarkets();

        assertThat(shown).extracting(MarketContext::countyId).containsExactly(MIAMI_DADE, PALM_BEACH);
        assertThat(shown).extracting(MarketContext::periodFrom).containsExactly(FROM, FROM.minusMonths(6));
        assertThat(shown).extracting(MarketContext::periodTo).containsExactly(TO, TO.minusMonths(6));
        assertThat(shown).extracting(MarketContext::status).containsExactly("OK", "OK");
    }

    @Test
    @DisplayName("Without sales or listings the period is the one of the inventory and demand")
    void periodOfTheIndicators() {
        givenProperties(deal(1, MIAMI_DADE, "12086"));
        MarketSummaryDTO summary = summary(MarketSummaryDTO.STATUS_PARTIAL, FROM, TO);
        summary.setPrices(new MarketPriceStatisticsDTO());
        MarketInventoryDemandDTO indicators = new MarketInventoryDemandDTO();
        indicators.setPeriodFrom(FROM.plusMonths(1));
        indicators.setPeriodTo(TO);
        summary.setInventoryDemand(indicators);
        givenMarket("12086", summary);

        MarketContext market = service.getMarketContextCard(null, 3).getMarkets().get(0);

        assertThat(market.periodFrom()).isEqualTo(FROM.plusMonths(1));
        assertThat(market.periodTo()).isEqualTo(TO);
    }

    @Test
    @DisplayName("limit keeps the first properties; only those are searched, and the total is kept")
    void limit() {
        givenProperties(deal(1, null, null), deal(2, null, null), deal(3, null, null));

        RealtorMarketContextCardDTO card = service.getMarketContextCard(null, 2);

        assertThat(card.getProperties()).extracting(PropertyContext::propertyId).containsExactly(1L, 2L);
        assertThat(card.getActivePropertyCount()).isEqualTo(3);
        verify(comparables, never()).findComparables(eq(3L), any());
    }

    @Test
    @DisplayName("propertyId shows that property only, even when it is after the limit")
    void chosenProperty() {
        givenProperties(deal(1, null, null), deal(2, null, null));

        RealtorMarketContextCardDTO card = service.getMarketContextCard(2L, 1);

        assertThat(card.getProperties()).extracting(PropertyContext::propertyId).containsExactly(2L);
        assertThat(card.getActivePropertyCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("No open deal or lead: UNAVAILABLE, NO_ACTIVE_PROPERTY, and nothing is searched")
    void noActiveProperty() {
        givenProperties();

        RealtorMarketContextCardDTO card = service.getMarketContextCard(null, 3);

        assertThat(card.getStatus()).isEqualTo("UNAVAILABLE");
        assertThat(card.getUnavailableReason()).isEqualTo("NO_ACTIVE_PROPERTY");
        assertThat(card.getError()).isNotBlank();
        assertThat(card.getActivePropertyCount()).isZero();
        assertThat(card.getProperties()).isEmpty();
        assertThat(card.getMarkets()).isEmpty();
        verifyNoInteractions(markets, comparables);
    }

    @Test
    @DisplayName("Property without a county: kept, NO_COUNTY, and no market is guessed")
    void noCounty() {
        givenProperties(deal(1, null, null));

        RealtorMarketContextCardDTO card = service.getMarketContextCard(null, 3);

        assertThat(card.getStatus()).isEqualTo("OK");
        assertThat(card.getProperties().get(0).marketUnavailableReason()).isEqualTo("NO_COUNTY");
        assertThat(card.getMarkets()).isEmpty();
        verifyNoInteractions(markets);
    }

    @Test
    @DisplayName("County without a FIPS code: MARKET_NOT_SUPPORTED, no market and no link")
    void noFipsCode() {
        givenProperties(deal(1, MIAMI_DADE, null));

        RealtorMarketContextCardDTO card = service.getMarketContextCard(null, 3);

        assertThat(card.getProperties().get(0).marketUnavailableReason()).isEqualTo("MARKET_NOT_SUPPORTED");
        assertThat(card.getMarkets()).containsExactly(new MarketContext(MIAMI_DADE, "County 1", "FL", null,
            "UNAVAILABLE", "MARKET_NOT_SUPPORTED", null, null, null, null, null));
        verifyNoInteractions(markets);
    }

    @Test
    @DisplayName("No evidence for the county: NO_MARKET_DATA and no figure")
    void noMarketData() {
        givenProperties(deal(1, MIAMI_DADE, "12086"));
        givenMarket("12086", summary(MarketSummaryDTO.STATUS_NO_DATA, FROM, TO));

        RealtorMarketContextCardDTO card = service.getMarketContextCard(null, 3);

        assertThat(card.getProperties().get(0).marketUnavailableReason()).isEqualTo("NO_MARKET_DATA");
        assertThat(card.getMarkets()).containsExactly(new MarketContext(MIAMI_DADE, "County 1", "FL", "COUNTY-12086",
            "UNAVAILABLE", "NO_MARKET_DATA", null, null, null, "/api/markets/COUNTY-12086/summary", null));
    }

    @Test
    @DisplayName("Too few comparables: the service's own status and count")
    void fewComparables() {
        givenProperties(deal(1, null, null));
        when(comparables.findComparables(any(), any())).thenReturn(found("INSUFFICIENT_DATA", 1));

        ComparablesContext context = service.getMarketContextCard(null, 3).getProperties().get(0).comparables();

        assertThat(context.status()).isEqualTo("INSUFFICIENT_DATA");
        assertThat(context.foundCount()).isEqualTo(1);
        assertThat(context.minimumCount()).isEqualTo(3);
    }

    @Test
    @DisplayName("A comparable search that fails or times out is UNAVAILABLE without a figure; the rest is kept")
    void comparablesFail() {
        givenProperties(deal(1, MIAMI_DADE, "12086"), deal(2, MIAMI_DADE, "12086"), deal(3, MIAMI_DADE, "12086"));
        givenMarket("12086", summary(MarketSummaryDTO.STATUS_COMPLETE, FROM, TO));
        when(comparables.findComparables(eq(1L), any())).thenThrow(new QueryTimeoutException("slow"));
        when(comparables.findComparables(eq(2L), any())).thenThrow(new TransactionTimedOutException("slow"));

        RealtorMarketContextCardDTO card = service.getMarketContextCard(null, 3);

        assertThat(card.getStatus()).isEqualTo("OK");
        assertThat(card.getMarkets()).hasSize(1);
        assertThat(card.getProperties()).extracting(p -> p.comparables().status())
            .containsExactly("UNAVAILABLE", "UNAVAILABLE", "COMPARABLES_FOUND");
        assertThat(card.getProperties().get(0).comparables()).isEqualTo(new ComparablesContext("UNAVAILABLE", null,
            null, null, null, null, List.of(), "/api/properties/id/1/comparables"));
    }

    @Test
    @DisplayName("A property in none of my open deals and leads is a 404 before any market or sale is read")
    void propertyNotMine() {
        givenProperties(deal(1, MIAMI_DADE, "12086"));

        assertThatThrownBy(() -> service.getMarketContextCard(9L, 3))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        verifyNoInteractions(markets, comparables);
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 6 })
    @DisplayName("limit outside 1 to 5 is refused before the user is read")
    void invalidLimit(int limit) {
        assertThatThrownBy(() -> service.getMarketContextCard(null, limit))
            .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(currentUser, transactions);
    }

    @ParameterizedTest
    @ValueSource(longs = { 0, -1 })
    @DisplayName("A propertyId that is not positive is refused before the user is read")
    void invalidPropertyId(long propertyId) {
        assertThatThrownBy(() -> service.getMarketContextCard(propertyId, 3))
            .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(currentUser, transactions);
    }

    @Test
    @DisplayName("Without a token the 401 is kept and no record is read")
    void noToken() {
        when(currentUser.getCurrentUserEntity()).thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED));

        assertThatThrownBy(() -> service.getMarketContextCard(null, 3))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED));
        verifyNoInteractions(transactions, markets, comparables);
    }
}

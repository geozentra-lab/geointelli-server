package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.stubbing.Answer;
import org.slf4j.LoggerFactory;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.InvalidDataAccessResourceUsageException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.orm.jpa.JpaSystemException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * SCRUM-111: the card shows the caller's own properties, with the market summary and the comparables of the existing
 * services unchanged, names the missing evidence and keeps every period apart. Its reads share a time budget, measured
 * on a test clock that only the fake services move; only timeouts and temporary database errors are shown as
 * UNAVAILABLE, any other error fails the card.
 */
class RealtorDashboardMarketContextServiceImplTest {
    private static final Long USER = 42L;
    private static final Long MIAMI_DADE = 1L;
    private static final Long PALM_BEACH = 2L;
    private static final LocalDate FROM = LocalDate.of(2025, 11, 1);
    private static final LocalDate TO = LocalDate.of(2026, 10, 31);
    private static final LocalDate SALES_FROM = LocalDate.of(2024, 12, 14);
    private static final LocalDate AS_OF = LocalDate.of(2026, 12, 14);
    private static final int BUDGET_SECONDS = 10;

    private final CurrentUserService currentUser = mock(CurrentUserService.class);
    private final CrmTransactionRepository transactions = mock(CrmTransactionRepository.class);
    private final MarketSummaryService markets = mock(MarketSummaryService.class);
    private final ComparableService comparables = mock(ComparableService.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final TestClock clock = new TestClock();
    private final RealtorDashboardMarketContextServiceImpl service = new RealtorDashboardMarketContextServiceImpl(
        currentUser, transactions, markets, comparables, transactionManager, BUDGET_SECONDS, clock);
    private final Logger serviceLog = (Logger) LoggerFactory.getLogger(RealtorDashboardMarketContextServiceImpl.class);
    private final ListAppender<ILoggingEvent> logged = new ListAppender<>();

    /** Clock that moves only when a fake service takes time. */
    private static final class TestClock extends Clock {
        private Instant now = Instant.parse("2026-12-14T10:30:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    @BeforeEach
    void signedIn() {
        User user = new User();
        user.setId(USER);
        when(currentUser.getCurrentUserEntity()).thenReturn(user);
        when(comparables.findComparables(any(), any())).thenReturn(found("COMPARABLES_FOUND", 14));
        logged.start();
        serviceLog.addAppender(logged);
    }

    @AfterEach
    void detachLog() {
        serviceLog.detachAppender(logged);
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

    /** A comparables search that takes {@code duration} on the test clock. */
    private Answer<ComparableResponse> searchTaking(Duration duration) {
        return invocation -> {
            clock.advance(duration);
            return found("COMPARABLES_FOUND", 14);
        };
    }

    /** The transactions opened by the card, in order. */
    private List<TransactionDefinition> openedTransactions() {
        ArgumentCaptor<TransactionDefinition> opened = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactionManager, atLeastOnce()).getTransaction(opened.capture());
        return opened.getAllValues();
    }

    private static ComparablesContext unavailable(long propertyId, String reason) {
        return new ComparablesContext("UNAVAILABLE", reason, null, null, null, null, null, List.of(),
            "/api/properties/id/" + propertyId + "/comparables");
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
            new ComparablesContext("COMPARABLES_FOUND", null, 14, 3, false, SALES_FROM, AS_OF,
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
    @DisplayName("A comparable search that times out is UNAVAILABLE without a figure; the rest is kept")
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
        assertThat(card.getProperties().get(0).comparables()).isEqualTo(unavailable(1, "TIMED_OUT"));
    }

    @Test
    @DisplayName("Each read runs in a read-only transaction of its own whose timeout is the time left, rounded up")
    void readsShareTheBudget() {
        givenProperties(deal(1, MIAMI_DADE, "12086"), deal(2, MIAMI_DADE, "12086"), deal(3, MIAMI_DADE, "12086"));
        givenMarket("12086", summary(MarketSummaryDTO.STATUS_COMPLETE, FROM, TO));
        when(comparables.findComparables(any(), any())).thenAnswer(searchTaking(Duration.ofMillis(3500)));

        RealtorMarketContextCardDTO card = service.getMarketContextCard(null, 3);

        assertThat(card.getProperties()).extracting(p -> p.comparables().status())
            .containsExactly("COMPARABLES_FOUND", "COMPARABLES_FOUND", "COMPARABLES_FOUND");
        // The market, then the searches started at 0, 3.5 and 7 s of the 10 s budget
        assertThat(openedTransactions()).extracting(TransactionDefinition::getTimeout).containsExactly(10, 10, 7, 3);
        assertThat(openedTransactions()).allMatch(TransactionDefinition::isReadOnly);
    }

    @Test
    @DisplayName("With less than a second left the other searches are not run: UNAVAILABLE, TIME_BUDGET_EXCEEDED")
    void budgetUsedUp() {
        givenProperties(deal(1, null, null), deal(2, null, null), deal(3, null, null));
        when(comparables.findComparables(eq(1L), any())).thenAnswer(searchTaking(Duration.ofMillis(9500)));

        RealtorMarketContextCardDTO card = service.getMarketContextCard(null, 3);

        assertThat(card.getStatus()).isEqualTo("OK");
        assertThat(card.getProperties()).extracting(PropertyContext::comparables).containsExactly(
            new ComparablesContext("COMPARABLES_FOUND", null, 14, 3, false, SALES_FROM, AS_OF,
                List.of("a limit of the evidence"), "/api/properties/id/1/comparables"),
            unavailable(2, "TIME_BUDGET_EXCEEDED"), unavailable(3, "TIME_BUDGET_EXCEEDED"));
        verify(comparables, never()).findComparables(eq(2L), any());
        verify(comparables, never()).findComparables(eq(3L), any());
    }

    @Test
    @DisplayName("A search stopped when the budget runs out is TIMED_OUT, and the next one is not run")
    void searchStoppedByTheBudget() {
        givenProperties(deal(1, null, null), deal(2, null, null));
        when(comparables.findComparables(eq(1L), any())).thenAnswer(invocation -> {
            clock.advance(Duration.ofSeconds(BUDGET_SECONDS));
            throw new QueryTimeoutException("canceling statement due to user request");
        });

        RealtorMarketContextCardDTO card = service.getMarketContextCard(null, 3);

        assertThat(card.getProperties()).extracting(PropertyContext::comparables)
            .containsExactly(unavailable(1, "TIMED_OUT"), unavailable(2, "TIME_BUDGET_EXCEEDED"));
        verify(comparables, never()).findComparables(eq(2L), any());
    }

    @Test
    @DisplayName("Markets are read before the searches; a market not read in time is UNAVAILABLE, TIME_BUDGET_EXCEEDED")
    void marketsFirst() {
        givenProperties(deal(1, MIAMI_DADE, "12086"), deal(2, PALM_BEACH, "12099"));
        when(markets.getSummary("COUNTY-12086", null, null, null, null)).thenAnswer(invocation -> {
            clock.advance(Duration.ofSeconds(BUDGET_SECONDS));
            return summary(MarketSummaryDTO.STATUS_COMPLETE, FROM, TO);
        });

        RealtorMarketContextCardDTO card = service.getMarketContextCard(null, 3);

        assertThat(card.getMarkets()).extracting(MarketContext::status).containsExactly("OK", "UNAVAILABLE");
        assertThat(card.getMarkets().get(1)).isEqualTo(new MarketContext(PALM_BEACH, "County 2", "FL", "COUNTY-12099",
            "UNAVAILABLE", "TIME_BUDGET_EXCEEDED", null, null, null, "/api/markets/COUNTY-12099/summary", null));
        assertThat(card.getProperties()).extracting(PropertyContext::marketUnavailableReason)
            .containsExactly(null, "TIME_BUDGET_EXCEEDED");
        assertThat(card.getProperties()).extracting(PropertyContext::comparables)
            .containsExactly(unavailable(1, "TIME_BUDGET_EXCEEDED"), unavailable(2, "TIME_BUDGET_EXCEEDED"));
        verify(markets, never()).getSummary(eq("COUNTY-12099"), any(), any(), any(), any());
        verifyNoInteractions(comparables);
    }

    @Test
    @DisplayName("A budget under one second is refused at startup")
    void invalidBudget() {
        assertThatThrownBy(() -> new RealtorDashboardMarketContextServiceImpl(currentUser, transactions, markets,
            comparables, transactionManager, 0, clock))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("time-budget-seconds");
    }

    /** How each layer reports a read stopped by its time limit. */
    static Stream<RuntimeException> timeouts() {
        return Stream.of(
            // JDBC query timeout through JPA
            new QueryTimeoutException("canceling statement due to user request"),
            // Spring, before a statement, once the deadline has passed
            new TransactionTimedOutException("Transaction timed out"),
            // Hibernate, before a statement that would start in the last second of the transaction
            new JpaSystemException(new org.hibernate.TransactionException("transaction timeout expired")),
            // JDBC query timeout through a JdbcTemplate on PostgreSQL
            new DataAccessResourceFailureException("StatementCallback",
                new SQLException("ERROR: canceling statement due to user request", "57014")));
    }

    @ParameterizedTest
    @MethodSource("timeouts")
    @DisplayName("A search stopped by its time limit is TIMED_OUT and logged with its stack trace; the rest is kept")
    void searchTimedOut(RuntimeException timeout) {
        givenProperties(deal(1, null, null), deal(2, null, null));
        when(comparables.findComparables(eq(1L), any())).thenThrow(timeout);

        RealtorMarketContextCardDTO card = service.getMarketContextCard(null, 3);

        assertThat(card.getStatus()).isEqualTo("OK");
        assertThat(card.getProperties().get(0).comparables()).isEqualTo(unavailable(1, "TIMED_OUT"));
        assertThat(card.getProperties().get(1).comparables().status()).isEqualTo("COMPARABLES_FOUND");
        assertThat(logged.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).contains("property 1");
            assertThat(event.getThrowableProxy().getClassName()).isEqualTo(timeout.getClass().getName());
            assertThat(event.getThrowableProxy().getStackTraceElementProxyArray()).isNotEmpty();
        });
    }

    static Stream<RuntimeException> temporaryErrors() {
        return Stream.of(new CannotAcquireLockException("could not obtain lock"),
            new PessimisticLockingFailureException("deadlock detected"),
            new TransientDataAccessResourceException("resource busy"));
    }

    @ParameterizedTest
    @MethodSource("temporaryErrors")
    @DisplayName("A search stopped by a temporary database error is TEMPORARY_ERROR and logged with its stack trace")
    void searchTemporaryError(RuntimeException error) {
        givenProperties(deal(1, null, null));
        when(comparables.findComparables(eq(1L), any())).thenThrow(error);

        RealtorMarketContextCardDTO card = service.getMarketContextCard(null, 3);

        assertThat(card.getProperties().get(0).comparables()).isEqualTo(unavailable(1, "TEMPORARY_ERROR"));
        assertThat(logged.list).singleElement().satisfies(
            event -> assertThat(event.getThrowableProxy().getClassName()).isEqualTo(error.getClass().getName()));
    }

    /** Errors that would come back on every request: they must reach the 500 handler, not look like missing data. */
    static Stream<RuntimeException> permanentErrors() {
        return Stream.of(
            new BadSqlGrammarException("comparables", "SELECT", new SQLException("column does not exist", "42703")),
            new InvalidDataAccessResourceUsageException("could not prepare statement"),
            new DataAccessResourceFailureException("Connection refused", new SQLException("refused", "08001")),
            new JpaSystemException(new org.hibernate.TransactionException("Transaction not successfully started")),
            new CannotCreateTransactionException("Could not open JPA EntityManager for transaction"),
            new IllegalStateException("a bug"));
    }

    @ParameterizedTest
    @MethodSource("permanentErrors")
    @DisplayName("Any other error of a search is not hidden: it fails the card")
    void searchPermanentError(RuntimeException error) {
        givenProperties(deal(1, null, null));
        when(comparables.findComparables(eq(1L), any())).thenThrow(error);

        assertThatThrownBy(() -> service.getMarketContextCard(null, 3)).isSameAs(error);
    }

    @Test
    @DisplayName("A market that times out is UNAVAILABLE, TIMED_OUT; the other market and the searches are kept")
    void marketTimedOut() {
        givenProperties(deal(1, MIAMI_DADE, "12086"), deal(2, PALM_BEACH, "12099"));
        when(markets.getSummary("COUNTY-12086", null, null, null, null))
            .thenThrow(new QueryTimeoutException("canceling statement due to user request"));
        givenMarket("12099", summary(MarketSummaryDTO.STATUS_COMPLETE, FROM, TO));

        RealtorMarketContextCardDTO card = service.getMarketContextCard(null, 3);

        assertThat(card.getStatus()).isEqualTo("OK");
        assertThat(card.getMarkets().get(0)).isEqualTo(new MarketContext(MIAMI_DADE, "County 1", "FL", "COUNTY-12086",
            "UNAVAILABLE", "TIMED_OUT", null, null, null, "/api/markets/COUNTY-12086/summary", null));
        assertThat(card.getMarkets().get(1).status()).isEqualTo("OK");
        assertThat(card.getProperties()).extracting(PropertyContext::marketUnavailableReason)
            .containsExactly("TIMED_OUT", null);
        assertThat(card.getProperties()).extracting(p -> p.comparables().status())
            .containsExactly("COMPARABLES_FOUND", "COMPARABLES_FOUND");
        assertThat(logged.list).singleElement()
            .satisfies(event -> assertThat(event.getFormattedMessage()).contains("COUNTY-12086"));
    }

    @Test
    @DisplayName("A market stopped by a temporary database error is UNAVAILABLE, TEMPORARY_ERROR")
    void marketTemporaryError() {
        givenProperties(deal(1, MIAMI_DADE, "12086"));
        when(markets.getSummary("COUNTY-12086", null, null, null, null))
            .thenThrow(new CannotAcquireLockException("could not obtain lock"));

        RealtorMarketContextCardDTO card = service.getMarketContextCard(null, 3);

        assertThat(card.getMarkets()).extracting(MarketContext::unavailableReason).containsExactly("TEMPORARY_ERROR");
        assertThat(card.getProperties().get(0).marketUnavailableReason()).isEqualTo("TEMPORARY_ERROR");
        assertThat(card.getProperties().get(0).comparables().status()).isEqualTo("COMPARABLES_FOUND");
    }

    @Test
    @DisplayName("Any other market error fails the card before any search")
    void marketPermanentError() {
        givenProperties(deal(1, MIAMI_DADE, "12086"));
        BadSqlGrammarException error = new BadSqlGrammarException("market summary", "SELECT",
            new SQLException("relation does not exist", "42P01"));
        when(markets.getSummary("COUNTY-12086", null, null, null, null)).thenThrow(error);

        assertThatThrownBy(() -> service.getMarketContextCard(null, 3)).isSameAs(error);
        verifyNoInteractions(comparables);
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

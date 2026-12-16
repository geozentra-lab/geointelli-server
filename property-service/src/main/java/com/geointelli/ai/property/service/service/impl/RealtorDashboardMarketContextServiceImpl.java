package com.geointelli.ai.property.service.service.impl;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import com.geointelli.ai.property.service.dto.ComparableCandidateRequest;
import com.geointelli.ai.property.service.dto.ComparableResponse;
import com.geointelli.ai.property.service.dto.MarketSummaryDTO;
import com.geointelli.ai.property.service.dto.MarketSummaryDTO.SectionDTO;
import com.geointelli.ai.property.service.dto.RealtorMarketContextCardDTO;
import com.geointelli.ai.property.service.dto.RealtorMarketContextCardDTO.ComparablesContext;
import com.geointelli.ai.property.service.dto.RealtorMarketContextCardDTO.MarketContext;
import com.geointelli.ai.property.service.dto.RealtorMarketContextCardDTO.PropertyContext;
import com.geointelli.ai.property.service.repository.CrmTransactionRepository;
import com.geointelli.ai.property.service.repository.CrmTransactionRepository.ActivePropertyRow;
import com.geointelli.ai.property.service.service.ComparableService;
import com.geointelli.ai.property.service.service.CurrentUserService;
import com.geointelli.ai.property.service.service.MarketSummaryService;
import com.geointelli.ai.property.service.service.RealtorDashboardMarketContextService;

import lombok.extern.slf4j.Slf4j;

/**
 * Finds the properties of the current user's open deals and leads, then reads their market and comparable sales from
 * the existing services.
 * <p>
 * The market and comparables reads of one card share a time budget ({@code
 * realtor-dashboard.market-context.time-budget-seconds}, 10 s by default) that starts with the request. Each read runs
 * in a read-only transaction of its own whose timeout is the time left: the services' transactions join it, so the
 * query timeout stops a slow query when the budget runs out, and a read is not started with less than a second left.
 * Markets are read before comparables because they are cheaper. A read that is not run, is stopped, or meets a
 * temporary database error makes only its market or its comparables UNAVAILABLE, with the reason; any other error
 * fails the card.
 * <p>
 * The class itself is not transactional, and must not be called inside a transaction: the reads would join it and lose
 * their time limit.
 */
@Service
@Slf4j
public class RealtorDashboardMarketContextServiceImpl implements RealtorDashboardMarketContextService {
    static final String NO_ACTIVE_PROPERTY = "No open deal or lead with a property";
    static final String NOTE = "Each market keeps its own period (periodFrom, periodTo); comparable sales are searched "
        + "over another one (saleDateFrom, saleDateTo). Compare dates before comparing figures: the card combines "
        + "neither periods nor counties.";
    /** PostgreSQL's query_canceled: how a query stopped by the JDBC query timeout ends. */
    private static final String QUERY_CANCELED = "57014";
    /** Hibernate's message when a statement would start with less than one second left in its transaction. */
    private static final String HIBERNATE_TIMEOUT = "transaction timeout expired";

    private final CurrentUserService currentUserService;
    private final CrmTransactionRepository transactionRepository;
    private final MarketSummaryService marketSummaryService;
    private final ComparableService comparableService;
    private final PlatformTransactionManager transactionManager;
    private final Duration timeBudget;
    private final Clock clock;

    /** @param timeBudgetSeconds time allowed for all the market and comparables reads of one card */
    @Autowired
    public RealtorDashboardMarketContextServiceImpl(CurrentUserService currentUserService,
            CrmTransactionRepository transactionRepository, MarketSummaryService marketSummaryService,
            ComparableService comparableService, PlatformTransactionManager transactionManager,
            @Value("${realtor-dashboard.market-context.time-budget-seconds:10}") int timeBudgetSeconds) {
        this(currentUserService, transactionRepository, marketSummaryService, comparableService, transactionManager,
            timeBudgetSeconds, Clock.systemUTC());
    }

    RealtorDashboardMarketContextServiceImpl(CurrentUserService currentUserService,
            CrmTransactionRepository transactionRepository, MarketSummaryService marketSummaryService,
            ComparableService comparableService, PlatformTransactionManager transactionManager, int timeBudgetSeconds,
            Clock clock) {
        if (timeBudgetSeconds < 1) {
            throw new IllegalArgumentException(
                "realtor-dashboard.market-context.time-budget-seconds must be at least 1");
        }
        this.currentUserService = currentUserService;
        this.transactionRepository = transactionRepository;
        this.marketSummaryService = marketSummaryService;
        this.comparableService = comparableService;
        this.transactionManager = transactionManager;
        this.timeBudget = Duration.ofSeconds(timeBudgetSeconds);
        this.clock = clock;
    }

    /** {@inheritDoc} */
    @Override
    public RealtorMarketContextCardDTO getMarketContextCard(Long propertyId, int limit) {
        if (propertyId != null && propertyId < 1) {
            throw new IllegalArgumentException("propertyId must be positive, got " + propertyId);
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_LIMIT + ", got " + limit);
        }
        Instant deadline = clock.instant().plus(timeBudget);
        Long userId = currentUserService.getCurrentUserEntity().getId();
        List<ActivePropertyRow> active = transactionRepository.findActiveProperties(userId);
        List<ActivePropertyRow> shown = active.stream()
            .filter(row -> propertyId == null || propertyId.equals(row.getPropertyId()))
            .limit(limit).toList();
        if (propertyId != null && shown.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Property not found in your open deals and leads");
        }

        // Markets first: one per county, read once even when several properties are in it
        Map<Long, MarketContext> markets = new LinkedHashMap<>();
        for (ActivePropertyRow row : shown) {
            if (row.getCountyId() != null) {
                markets.computeIfAbsent(row.getCountyId(), id -> market(row, deadline));
            }
        }
        List<PropertyContext> properties = new ArrayList<>();
        for (ActivePropertyRow row : shown) {
            properties.add(property(row, row.getCountyId() == null ? null : markets.get(row.getCountyId()), deadline));
        }

        RealtorMarketContextCardDTO card = new RealtorMarketContextCardDTO();
        card.setScope(RealtorMarketContextCardDTO.SCOPE_CURRENT_USER);
        card.setGeneratedAt(LocalDateTime.now());
        card.setLimit(limit);
        card.setActivePropertyCount(active.size());
        card.setProperties(properties);
        card.setMarkets(new ArrayList<>(markets.values()));
        card.setNote(NOTE);
        if (properties.isEmpty()) {
            card.setStatus(RealtorMarketContextCardDTO.STATUS_UNAVAILABLE);
            card.setUnavailableReason(RealtorMarketContextCardDTO.REASON_NO_ACTIVE_PROPERTY);
            card.setError(NO_ACTIVE_PROPERTY);
        } else {
            card.setStatus(RealtorMarketContextCardDTO.STATUS_OK);
        }
        return card;
    }

    private PropertyContext property(ActivePropertyRow row, MarketContext market, Instant deadline) {
        boolean deal = RealtorMarketContextCardDTO.SOURCE_DEAL.equals(row.getSource());
        return new PropertyContext(row.getPropertyId(), row.getAddress(), row.getCity(), row.getZip(), row.getSource(),
            row.getRecordId(), row.getStage(), (deal ? "/api/transactions/" : "/api/leads/") + row.getRecordId(),
            row.getCountyId(),
            market == null ? RealtorMarketContextCardDTO.REASON_NO_COUNTY : market.unavailableReason(),
            comparables(row.getPropertyId(), deadline));
    }

    /** The county's market summary, with its default period and providers. */
    private MarketContext market(ActivePropertyRow row, Instant deadline) {
        if (row.getFipsCode() == null) {
            return unavailableMarket(row, null, null, RealtorMarketContextCardDTO.REASON_MARKET_NOT_SUPPORTED);
        }
        String marketId = "COUNTY-" + row.getFipsCode();
        String link = "/api/markets/" + marketId + "/summary";
        Read<MarketSummaryDTO> read = withinBudget(deadline, "Market " + marketId,
            () -> marketSummaryService.getSummary(marketId, null, null, null, null));
        if (read.unavailableReason() != null) {
            return unavailableMarket(row, marketId, link, read.unavailableReason());
        }
        MarketSummaryDTO summary = read.value();
        if (MarketSummaryDTO.STATUS_NO_DATA.equals(summary.getStatus())) {
            return unavailableMarket(row, marketId, link, RealtorMarketContextCardDTO.REASON_NO_MARKET_DATA);
        }
        // The period of the sales and listings, or of the inventory and demand when there is none
        LocalDate from = null;
        LocalDate to = null;
        if (summary.getPrices() != null && summary.getPrices().getPeriodFrom() != null) {
            from = summary.getPrices().getPeriodFrom();
            to = summary.getPrices().getPeriodTo();
        } else if (summary.getInventoryDemand() != null) {
            from = summary.getInventoryDemand().getPeriodFrom();
            to = summary.getInventoryDemand().getPeriodTo();
        }
        LocalDate latest = summary.getSections().stream().map(SectionDTO::getLatestDataDate)
            .filter(Objects::nonNull).max(LocalDate::compareTo).orElse(null);
        return new MarketContext(row.getCountyId(), row.getCountyName(), row.getStateCode(), marketId,
            RealtorMarketContextCardDTO.STATUS_OK, null, from, to, latest, link, summary);
    }

    private static MarketContext unavailableMarket(ActivePropertyRow row, String marketId, String link,
            String reason) {
        return new MarketContext(row.getCountyId(), row.getCountyName(), row.getStateCode(), marketId,
            RealtorMarketContextCardDTO.STATUS_UNAVAILABLE, reason, null, null, null, link, null);
    }

    /** Same search as the link without parameters; a search that cannot be read leaves the property in the card. */
    private ComparablesContext comparables(Long propertyId, Instant deadline) {
        String link = "/api/properties/id/" + propertyId + "/comparables";
        Read<ComparableResponse> read = withinBudget(deadline, "Comparables of property " + propertyId,
            () -> comparableService.findComparables(propertyId, new ComparableCandidateRequest()));
        if (read.unavailableReason() != null) {
            return new ComparablesContext(RealtorMarketContextCardDTO.COMPARABLES_UNAVAILABLE, read.unavailableReason(),
                null, null, null, null, null, List.of(), link);
        }
        ComparableResponse found = read.value();
        return new ComparablesContext(found.getStatus(), null, found.getConsideredCandidates(),
            found.getMinimumCandidates(), found.isCandidatePoolLimitReached(), found.getSaleDateFrom(),
            found.getAsOfDate(), found.getWarnings(), link);
    }

    /** What one read returned, or why it returned nothing. */
    private record Read<T>(T value, String unavailableReason) {
        static <T> Read<T> unavailable(String reason) {
            return new Read<>(null, reason);
        }
    }

    /**
     * Runs one read in a read-only transaction of its own, whose timeout is the time left in the budget rounded up to
     * whole seconds. Timeouts are whole seconds down to the JDBC query timeout, so a slow read ends about a second
     * after the budget at most. With less than a second left the read is not run: Hibernate would refuse its first
     * statement anyway. A timeout or a temporary database error gives the reason instead of a value and is logged with
     * its stack trace; any other error is thrown.
     */
    private <T> Read<T> withinBudget(Instant deadline, String what, Supplier<T> reader) {
        long millisLeft = Duration.between(clock.instant(), deadline).toMillis();
        if (millisLeft < 1000) {
            log.warn("{} not read: the time budget of {} s was used up", what, timeBudget.toSeconds());
            return Read.unavailable(RealtorMarketContextCardDTO.REASON_TIME_BUDGET_EXCEEDED);
        }
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        transaction.setName("realtor-market-context");
        transaction.setReadOnly(true);
        transaction.setTimeout((int) ((millisLeft + 999) / 1000));
        try {
            return new Read<>(transaction.execute(status -> reader.get()), null);
        } catch (DataAccessException | TransactionException failure) {
            if (timedOut(failure)) {
                log.warn("{} stopped at the end of the time budget", what, failure);
                return Read.unavailable(RealtorMarketContextCardDTO.REASON_TIMED_OUT);
            }
            if (failure instanceof TransientDataAccessException) {
                log.warn("{} not read: temporary database error", what, failure);
                return Read.unavailable(RealtorMarketContextCardDTO.REASON_TEMPORARY_ERROR);
            }
            throw failure;
        }
    }

    /**
     * True when the read was stopped at its time limit: by Spring before a statement, by Hibernate before a statement
     * in the last second, or by the JDBC query timeout ({@link QueryTimeoutException} through JPA, a cancelled query
     * through a JdbcTemplate).
     */
    private static boolean timedOut(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            boolean stopped = cause instanceof QueryTimeoutException || cause instanceof TransactionTimedOutException
                || cause instanceof SQLException sql && QUERY_CANCELED.equals(sql.getSQLState())
                || cause instanceof org.hibernate.TransactionException && HIBERNATE_TIMEOUT.equals(cause.getMessage());
            if (stopped) {
                return true;
            }
        }
        return false;
    }
}

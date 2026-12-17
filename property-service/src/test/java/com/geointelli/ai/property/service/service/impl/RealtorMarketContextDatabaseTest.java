package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.annotation.PersistenceExceptionTranslationPostProcessor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.geointelli.ai.property.service.dto.ComparableResponse;
import com.geointelli.ai.property.service.dto.MarketSummaryDTO;
import com.geointelli.ai.property.service.dto.RealtorMarketContextCardDTO;
import com.geointelli.ai.property.service.dto.RealtorMarketContextCardDTO.MarketContext;
import com.geointelli.ai.property.service.dto.RealtorMarketContextCardDTO.PropertyContext;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.repository.CrmTransactionRepository;
import com.geointelli.ai.property.service.repository.CrmTransactionRepository.ActivePropertyRow;
import com.geointelli.ai.property.service.service.ComparableService;
import com.geointelli.ai.property.service.service.CurrentUserService;
import com.geointelli.ai.property.service.service.MarketSummaryService;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * Opt-in checks of the SCRUM-111 card on a real PostgreSQL: the native query of
 * {@link CrmTransactionRepository#findActiveProperties(Long)} (owner filter, open stages, one row per property, order),
 * and the time budget of {@link RealtorDashboardMarketContextServiceImpl}, whose transaction timeout must stop a slow
 * query run through JPA or through a JdbcTemplate. Same rules as PropertySearchCountDatabaseTest: a schema of its own
 * on a dedicated local test database whose name ends with _test, dropped afterwards; never the application's database.
 * <p>
 * Fixture, user 7 unless said otherwise. Deals: 11 PROSPECT and 13 OFFER on property 101, 12 VIEWING on 102, 16
 * UNDER_CONTRACT on 103, 19 PROSPECT on 109, 14 CLOSED and 15 CANCELLED on 105; user 8: 17 OFFER on 106, 18 PROSPECT on
 * 104. Leads: 21 QUALIFIED on 101, 27 NEW on 102, 22 NEW and 23 CONTACTED on 104, 24 CONVERTED and 25 LOST on 105, 26
 * NEW without property, 28 QUALIFIED on 107, 31 NEW on 110; user 8: 29 NEW on 106, 30 NEW on 108. Properties 101, 102,
 * 107 and 109 are in Miami-Dade (FIPS 12086), 103 in a county without FIPS code, 104 in no county and without address.
 */
@EnabledIfEnvironmentVariable(named = "ENVIRONMENTAL_TEST_DB_URL", matches = ".+")
@DataJpaTest(showSql = false, properties = {"spring.jpa.hibernate.ddl-auto=none", "spring.flyway.enabled=false"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({RealtorMarketContextDatabaseTest.SlowReads.class, PersistenceExceptionTranslationPostProcessor.class})
// The card must not be called inside a transaction, so the tests run outside the one @DataJpaTest would open
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class RealtorMarketContextDatabaseTest {

    private static final String SCHEMA = "market_context_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final long OWNER = 7;
    private static final long OTHER = 8;
    private static final long NOBODY = 9;
    private static final int BUDGET_SECONDS = 2;
    /** Each slow read would take this long without the budget. */
    private static final double SLOW = 5;

    @Autowired
    private CrmTransactionRepository repository;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private SlowReads slowReads;

    private final Logger serviceLog = (Logger) LoggerFactory.getLogger(RealtorDashboardMarketContextServiceImpl.class);
    private final ListAppender<ILoggingEvent> logged = new ListAppender<>();

    /**
     * Stands in for the comparables and market services: each read waits in PostgreSQL, in a transaction declared
     * like theirs, through JPA (like the comparables search) or through a JdbcTemplate (like some market statistics).
     * A {@code @Repository}, so its exceptions are translated like those of the real repositories.
     */
    @Repository
    static class SlowReads {
        @PersistenceContext
        private EntityManager entityManager;
        @Autowired
        private JdbcTemplate jdbc;

        /** Like ComparableServiceImpl: its own 30 s limit, which the card's shorter transaction replaces. */
        @Transactional(readOnly = true, timeout = 30)
        public ComparableResponse comparables(double... pauses) {
            for (double pause : pauses) {
                entityManager.createNativeQuery("SELECT 1 FROM pg_sleep(:pause)").setParameter("pause", pause)
                    .getSingleResult();
            }
            ComparableResponse response = new ComparableResponse();
            response.setStatus("COMPARABLES_FOUND");
            response.setWarnings(List.of());
            return response;
        }

        @Transactional(readOnly = true)
        public MarketSummaryDTO market(double pause) {
            jdbc.queryForObject("SELECT 1 FROM pg_sleep(?)", Integer.class, pause);
            return noData();
        }
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        String url = url();
        try (Connection connection = DriverManager.getConnection(url, System.getenv("DB_USER"),
                System.getenv("DB_PASSWORD")); Statement statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + SCHEMA);
            statement.execute("SET search_path = " + SCHEMA);
            fixture(statement);
        }
        registry.add("spring.datasource.url", () -> url + "?currentSchema=" + SCHEMA);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.datasource.username", () -> System.getenv("DB_USER"));
        registry.add("spring.datasource.password", () -> System.getenv("DB_PASSWORD"));
    }

    @AfterAll
    static void cleanup() throws Exception {
        try (Connection connection = DriverManager.getConnection(url(), System.getenv("DB_USER"),
                System.getenv("DB_PASSWORD")); Statement statement = connection.createStatement()) {
            // SCHEMA is generated here, never supplied by a caller; the database URL is checked.
            statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    private static String url() {
        String url = System.getenv("ENVIRONMENTAL_TEST_DB_URL");
        if (!url.matches("jdbc:postgresql://(localhost|127\\.0\\.0\\.1):[0-9]+/[A-Za-z0-9_]+_test")) {
            throw new IllegalStateException("Only a dedicated local database whose name ends with _test is allowed");
        }
        return url;
    }

    /** The columns the query reads, with the types of the application's schema. */
    private static void fixture(Statement db) throws Exception {
        db.execute("CREATE TABLE states (id bigint PRIMARY KEY, code varchar(2) NOT NULL, name varchar(100) NOT NULL)");
        db.execute("""
                CREATE TABLE counties (id bigint PRIMARY KEY, name varchar(100) NOT NULL,
                    state_id bigint NOT NULL REFERENCES states(id), fips_code char(5))""");
        db.execute("CREATE TABLE properties (id bigint PRIMARY KEY, county_id bigint REFERENCES counties(id))");
        db.execute("""
                CREATE TABLE addresses (id bigint PRIMARY KEY, property_id bigint UNIQUE REFERENCES properties(id),
                    address varchar(255), city varchar(255), zip varchar(255))""");
        db.execute("""
                CREATE TABLE crm_transactions (id bigint PRIMARY KEY, user_id bigint NOT NULL,
                    property_id bigint NOT NULL REFERENCES properties(id), stage varchar(30) NOT NULL)""");
        db.execute("""
                CREATE TABLE crm_leads (id bigint PRIMARY KEY, user_id bigint NOT NULL,
                    property_id bigint REFERENCES properties(id), stage varchar(20) NOT NULL)""");
        db.execute("INSERT INTO states VALUES (1, 'FL', 'Florida')");
        db.execute("INSERT INTO counties VALUES (10, 'Miami-Dade', 1, '12086'), (20, 'Unmapped', 1, NULL)");
        db.execute("""
                INSERT INTO properties VALUES (101, 10), (102, 10), (103, 20), (104, NULL), (105, 10), (106, 10),
                    (107, 10), (108, 10), (109, 10), (110, 10)""");
        db.execute("""
                INSERT INTO addresses VALUES (1, 101, '101 NW 5TH ST', 'Miami', '33128'),
                    (2, 102, '102 NW 5TH ST', 'Miami', '33128'), (3, 103, '1 LAKE RD', 'Okeechobee', '34972')""");
        db.execute("""
                INSERT INTO crm_transactions VALUES (11, 7, 101, 'PROSPECT'), (12, 7, 102, 'VIEWING'),
                    (13, 7, 101, 'OFFER'), (14, 7, 105, 'CLOSED'), (15, 7, 105, 'CANCELLED'),
                    (16, 7, 103, 'UNDER_CONTRACT'), (17, 8, 106, 'OFFER'), (18, 8, 104, 'PROSPECT'),
                    (19, 7, 109, 'PROSPECT')""");
        db.execute("""
                INSERT INTO crm_leads VALUES (21, 7, 101, 'QUALIFIED'), (22, 7, 104, 'NEW'), (23, 7, 104, 'CONTACTED'),
                    (24, 7, 105, 'CONVERTED'), (25, 7, 105, 'LOST'), (26, 7, NULL, 'NEW'), (27, 7, 102, 'NEW'),
                    (28, 7, 107, 'QUALIFIED'), (29, 8, 106, 'NEW'), (30, 8, 108, 'NEW'), (31, 7, 110, 'NEW')""");
    }

    @BeforeEach
    void captureLog() {
        logged.start();
        serviceLog.addAppender(logged);
    }

    @AfterEach
    void detachLog() {
        serviceLog.detachAppender(logged);
    }

    /** Property, source, record and stage of each row, in order. */
    private List<String> picked(long owner) {
        return repository.findActiveProperties(owner).stream()
            .map(row -> row.getPropertyId() + " " + row.getSource() + " " + row.getRecordId() + " " + row.getStage())
            .toList();
    }

    @Test
    @DisplayName("My open deals, then my open leads, newest first; one row per property, its deal winning over leads")
    void openRecordsInOrder() {
        assertThat(picked(OWNER)).containsExactly(
            "109 DEAL 19 PROSPECT", "103 DEAL 16 UNDER_CONTRACT", "101 DEAL 13 OFFER", "102 DEAL 12 VIEWING",
            "110 LEAD 31 NEW", "107 LEAD 28 QUALIFIED", "104 LEAD 23 CONTACTED");
    }

    @Test
    @DisplayName("Another user's deals and leads are never mine, even on a property I also work on")
    void ownerOnly() {
        assertThat(picked(OTHER)).containsExactly("104 DEAL 18 PROSPECT", "106 DEAL 17 OFFER", "108 LEAD 30 NEW");
        assertThat(picked(NOBODY)).isEmpty();
    }

    @Test
    @DisplayName("Each row has the property's address and county, null when unknown; the FIPS code has five digits")
    void addressAndCounty() {
        Map<Long, ActivePropertyRow> rows = repository.findActiveProperties(OWNER).stream()
            .collect(Collectors.toMap(ActivePropertyRow::getPropertyId, Function.identity()));

        ActivePropertyRow miami = rows.get(101L);
        assertThat(List.of(miami.getAddress(), miami.getCity(), miami.getZip(), miami.getCountyName(),
            miami.getStateCode(), miami.getFipsCode()))
            .containsExactly("101 NW 5TH ST", "Miami", "33128", "Miami-Dade", "FL", "12086");
        assertThat(miami.getCountyId()).isEqualTo(10L);
        ActivePropertyRow noFips = rows.get(103L);
        assertThat(noFips.getCountyId()).isEqualTo(20L);
        assertThat(noFips.getStateCode()).isEqualTo("FL");
        assertThat(noFips.getFipsCode()).isNull();
        ActivePropertyRow unknown = rows.get(104L);
        assertThat(unknown.getCountyId()).isNull();
        assertThat(unknown.getCountyName()).isNull();
        assertThat(unknown.getFipsCode()).isNull();
        assertThat(unknown.getAddress()).isNull();
    }

    private static MarketSummaryDTO noData() {
        MarketSummaryDTO summary = new MarketSummaryDTO();
        summary.setStatus(MarketSummaryDTO.STATUS_NO_DATA);
        return summary;
    }

    /** The owner's card with a budget of BUDGET_SECONDS, checked to end within a second and a half of it. */
    private RealtorMarketContextCardDTO card(ComparableService comparables, MarketSummaryService markets) {
        CurrentUserService currentUser = mock(CurrentUserService.class);
        User owner = new User();
        owner.setId(OWNER);
        when(currentUser.getCurrentUserEntity()).thenReturn(owner);
        RealtorDashboardMarketContextServiceImpl service = new RealtorDashboardMarketContextServiceImpl(currentUser,
            repository, markets, comparables, transactionManager, BUDGET_SECONDS, Clock.systemUTC());
        // A first run of the query can take a second (connection, plan); the budget is meant for the reads
        repository.findActiveProperties(OWNER);

        long start = System.nanoTime();
        RealtorMarketContextCardDTO card = service.getMarketContextCard(null, 3);
        Duration took = Duration.ofNanos(System.nanoTime() - start);
        assertThat(took).isLessThan(Duration.ofSeconds(BUDGET_SECONDS).plusMillis(1500));
        return card;
    }

    private static MarketSummaryService quickMarkets() {
        MarketSummaryService markets = mock(MarketSummaryService.class);
        when(markets.getSummary(any(), any(), any(), any(), any())).thenReturn(noData());
        return markets;
    }

    private IThrowableProxy loggedCause(int index) {
        IThrowableProxy cause = logged.list.get(index).getThrowableProxy();
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    @Test
    @DisplayName("Slow searches through JPA: the query timeout stops the first when the budget runs out, the last is "
            + "not run")
    void slowSearches() {
        RealtorMarketContextCardDTO card = card((propertyId, request) -> slowReads.comparables(SLOW), quickMarkets());

        assertThat(card.getStatus()).isEqualTo("OK");
        assertThat(card.getProperties()).extracting(PropertyContext::propertyId).containsExactly(109L, 103L, 101L);
        assertThat(card.getProperties()).extracting(p -> p.comparables().status()).containsOnly("UNAVAILABLE");
        assertThat(card.getProperties().get(0).comparables().unavailableReason()).isEqualTo("TIMED_OUT");
        assertThat(card.getProperties().get(2).comparables().unavailableReason()).isEqualTo("TIME_BUDGET_EXCEEDED");
        // PostgreSQL cancelled the statement: the JDBC query timeout came from the card's transaction
        assertThat(loggedCause(0).getMessage()).contains("canceling statement");
    }

    @Test
    @DisplayName("A statement that would start in the last second of the transaction is refused by Hibernate: also "
            + "TIMED_OUT, not an error")
    void statementInTheLastSecond() {
        // Three short statements, each well within its timeout; the fourth starts with less than a second left
        RealtorMarketContextCardDTO card = card((propertyId, request) -> slowReads.comparables(0.4, 0.4, 0.4, 0),
            quickMarkets());

        assertThat(card.getProperties().get(0).comparables().unavailableReason()).isEqualTo("TIMED_OUT");
        assertThat(loggedCause(0).getClassName()).isEqualTo(org.hibernate.TransactionException.class.getName());
        assertThat(card.getProperties()).extracting(p -> p.comparables().unavailableReason())
            .containsOnly("TIMED_OUT", "TIME_BUDGET_EXCEEDED");
    }

    @Test
    @DisplayName("A slow market through a JdbcTemplate is stopped when the budget runs out: TIMED_OUT, and no search "
            + "is run after it")
    void slowMarket() {
        ComparableService comparables = mock(ComparableService.class);
        RealtorMarketContextCardDTO card = card(comparables,
            (marketId, from, to, source, rentSource) -> slowReads.market(SLOW));

        assertThat(card.getMarkets()).extracting(MarketContext::unavailableReason)
            .containsExactly("TIMED_OUT", "MARKET_NOT_SUPPORTED");
        assertThat(card.getProperties()).extracting(p -> p.comparables().unavailableReason())
            .containsOnly("TIME_BUDGET_EXCEEDED");
        assertThat(loggedCause(0).getMessage()).contains("canceling statement");
    }
}

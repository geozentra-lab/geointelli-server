package com.geointelli.ai.property.service.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import com.geointelli.ai.property.service.dto.PropertyListingsDTO;
import com.geointelli.ai.property.service.entity.ListingStatus;

/**
 * Opt-in checks of the current-listing SQL of {@link PropertyListingJdbcRepository} on a real PostgreSQL database, on
 * tables built from migrations V45, V66 and V70 as written, with the same rules as ListingMatchDatabaseTest: a schema
 * of its own on a dedicated local test database whose name ends with _test, dropped afterwards; never the
 * application's database.
 */
@EnabledIfEnvironmentVariable(named = "ENVIRONMENTAL_TEST_DB_URL", matches = ".+")
class PropertyListingDatabaseTest {

    private static final String SCHEMA = "property_listing_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final Timestamp IMPORTED = Timestamp.from(Instant.parse("2026-12-14T08:00:00Z"));
    private static final BigDecimal PRICE = new BigDecimal("549000.00");
    private static final String REALTOR_COM = "REALTOR_COM";
    private static final String PATH = "123-Example-St_Miami_FL_33131_M00000-00000";
    private static final String PAGE = "https://www.realtor.com/realestateandhomes-detail/" + PATH;

    private static JdbcTemplate jdbc;
    private static PropertyListingJdbcRepository repository;
    private static long importId;

    @BeforeAll
    static void prepare() throws Exception {
        String url = System.getenv("ENVIRONMENTAL_TEST_DB_URL");
        if (!url.matches("jdbc:postgresql://(localhost|127\\.0\\.0\\.1):[0-9]+/[A-Za-z0-9_]+_test")) {
            throw new IllegalStateException("Only a dedicated local database whose name ends with _test is allowed");
        }
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setUrl(url);
        dataSource.setUser(System.getenv("DB_USER"));
        dataSource.setPassword(System.getenv("DB_PASSWORD"));
        try (Connection connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + SCHEMA);
        }
        dataSource.setCurrentSchema(SCHEMA);
        jdbc = new JdbcTemplate(dataSource);
        // The parts of counties, county_subdivisions and properties that V70 references; then V45, V66 and V70 as
        // written
        jdbc.execute("CREATE TABLE counties (id bigint PRIMARY KEY, name varchar(100) NOT NULL, fips_code char(5))");
        jdbc.execute("INSERT INTO counties VALUES (1, 'Miami-Dade', '12086')");
        jdbc.execute("CREATE TABLE county_subdivisions (id bigint PRIMARY KEY, county_id bigint NOT NULL "
                + "REFERENCES counties (id), name varchar(120) NOT NULL)");
        jdbc.execute("CREATE TABLE properties (id bigint PRIMARY KEY, county_id bigint REFERENCES counties (id))");
        jdbc.execute(Files.readString(Path.of("src/main/resources/db/migration/V45__add_listing_sources.sql")));
        jdbc.execute(Files.readString(Path.of("src/main/resources/db/migration/V66__add_listings.sql")));
        jdbc.execute(Files.readString(
                Path.of("src/main/resources/db/migration/V70__add_listing_property_matches.sql")));
        // V45 seeds Realtor.com as PENDING: authorize it here, and add a pending and a revoked source
        jdbc.update("UPDATE listing_sources SET authorization_status = 'AUTHORIZED' WHERE code = ?", REALTOR_COM);
        jdbc.update("INSERT INTO listing_sources (code, name, provider, access_method, authorization_status, "
                + "coverage, refresh_method, identity_fields) VALUES "
                + "('PENDING_FEED', 'Pending feed', 'Test', 'file', 'PENDING', 'none', 'BATCH_PULL', 'id'), "
                + "('REVOKED_FEED', 'Revoked feed', 'Test', 'file', 'REVOKED', 'none', 'BATCH_PULL', 'id')");
        repository = new PropertyListingJdbcRepository(new NamedParameterJdbcTemplate(dataSource));
    }

    @AfterAll
    static void cleanup() {
        // SCHEMA is generated here, never supplied by a caller; the database URL is checked above.
        if (jdbc != null) jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    @BeforeEach
    void empty() {
        jdbc.execute("TRUNCATE listing_property_matches, listings, listing_imports, properties RESTART IDENTITY");
        jdbc.execute("INSERT INTO properties (id, county_id) VALUES (1, 1), (2, 1), (3, 1)");
        importId = jdbc.queryForObject("INSERT INTO listing_imports (source_code, file_name, collected_at, "
                + "records_read, created, updated, unchanged, older, rejected, rejection_counts, imported_by, "
                + "imported_at) VALUES ('REALTOR_COM', 'f.json', ?, 0, 0, 0, 0, 0, 0, '{}', 'test', ?) RETURNING id",
                Long.class, IMPORTED, IMPORTED);
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private static Timestamp at(String instant) {
        return instant == null ? null : Timestamp.from(Instant.parse(instant));
    }

    /** A stored listing; returns its id. An empty sourceListingId is a home that was never listed at the source. */
    private static long listing(String sourceCode, String sourceListingId, String status, String listedAt,
                                String sourceUpdatedAt, String permalink) {
        return jdbc.queryForObject("""
                INSERT INTO listings (source_code, source_property_id, source_listing_id, listing_status,
                    asking_price, listed_at, source_updated_at, source_permalink, collected_at, last_seen_at,
                    county_fips, first_import_id, last_import_id, content_hash, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, '12086', ?, ?, repeat('a', 64), ?, ?)
                RETURNING id""", Long.class, sourceCode, UUID.randomUUID().toString().substring(0, 12),
                sourceListingId, status, "FOR_SALE".equals(status) ? PRICE : null, at(listedAt),
                at(sourceUpdatedAt), permalink, IMPORTED, IMPORTED, importId, importId, IMPORTED, IMPORTED);
    }

    /** A Realtor.com listing for sale, with its own listing id. */
    private static long listed(String listedAt, String sourceUpdatedAt) {
        return listing(REALTOR_COM, UUID.randomUUID().toString().substring(0, 12), "FOR_SALE", listedAt,
                sourceUpdatedAt, PATH);
    }

    /** A tax-record-only Realtor.com record of a home that was never listed: empty listing id, no list date. */
    private static long neverListed(String sourceUpdatedAt) {
        return listing(REALTOR_COM, "", "OFF_MARKET", null, sourceUpdatedAt, PATH);
    }

    /** The matching outcome of a listing; propertyId only for MATCHED and CONFLICT. */
    private static void link(long listingId, String status, Long propertyId) {
        jdbc.update("INSERT INTO listing_property_matches (listing_id, status, reason, property_id, matched_at, "
                + "checked_at, listing_updated_at, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                listingId, status, "MATCHED".equals(status) ? null : "REVIEW", propertyId,
                propertyId == null ? null : IMPORTED, IMPORTED, IMPORTED, IMPORTED, IMPORTED);
    }

    private static PropertyListingsDTO.CurrentListing current(long propertyId) {
        return repository.findCurrent(propertyId).orElseThrow();
    }

    // ------------------------------------------------------------------------------------------------ the SQL

    @Test
    @DisplayName("When several listings are linked, then the one with the latest listing date is returned with its "
            + "status, price, source and freshness")
    void whenSeveralLinked_thenLatestListingDateWins() {
        link(listed("2024-03-01T00:00:00Z", "2026-12-12T00:00:00Z"), "MATCHED", 1L);
        long newest = listed("2026-11-02T14:00:00Z", "2026-12-10T08:12:00Z");
        link(newest, "MATCHED", 1L);
        link(listed("2025-06-01T00:00:00Z", "2026-12-11T00:00:00Z"), "MATCHED", 1L);

        PropertyListingsDTO.CurrentListing current = current(1);

        assertEquals(newest, current.listingId());
        assertEquals(ListingStatus.FOR_SALE, current.listingStatus());
        assertEquals(PRICE, current.askingPrice());
        assertNull(current.hoaFeeMonthly());
        assertEquals(Instant.parse("2026-11-02T14:00:00Z"), current.listedAt());
        assertEquals(REALTOR_COM, current.source().code());
        assertEquals("Realtor.com listing search", current.source().name());
        assertEquals(Instant.parse("2026-12-10T08:12:00Z"), current.freshness().sourceUpdatedAt());
        assertEquals(IMPORTED.toInstant(), current.freshness().lastSeenAt());
        assertTrue(repository.findCurrent(2).isEmpty(), "a property with no link has no listing");
    }

    @Test
    @DisplayName("When two listings have the same listing date, then the later source change wins, then the higher id")
    void whenSameListingDate_thenSourceChangeThenId() {
        link(listed("2026-11-02T00:00:00Z", "2026-12-01T00:00:00Z"), "MATCHED", 1L);
        long changedLater = listed("2026-11-02T00:00:00Z", "2026-12-05T00:00:00Z");
        link(changedLater, "MATCHED", 1L);
        link(listed("2026-11-02T00:00:00Z", "2026-12-01T00:00:00Z"), "MATCHED", 2L);
        long higherId = listed("2026-11-02T00:00:00Z", "2026-12-01T00:00:00Z");
        link(higherId, "MATCHED", 2L);

        assertEquals(changedLater, current(1).listingId());
        assertEquals(higherId, current(2).listingId());
    }

    @Test
    @DisplayName("When a listing has no listing date, then it comes after every dated one")
    void whenNoListingDate_thenSortedLast() {
        long dated = listed("2020-01-01T00:00:00Z", "2020-01-01T00:00:00Z");
        link(dated, "MATCHED", 1L);
        link(listed(null, "2026-12-10T00:00:00Z"), "MATCHED", 1L);
        // with no date on either, the later source change decides
        link(listed(null, "2026-12-01T00:00:00Z"), "MATCHED", 2L);
        long changedLater = listed(null, "2026-12-10T00:00:00Z");
        link(changedLater, "MATCHED", 2L);

        assertEquals(dated, current(1).listingId());
        assertEquals(changedLater, current(2).listingId());
    }

    @Test
    @DisplayName("When newer listings are CONFLICT, UNMATCHED or linked to another property, then they are ignored")
    void whenNotMatchedToTheProperty_thenIgnored() {
        long matched = listed("2025-01-10T00:00:00Z", null);
        link(matched, "MATCHED", 1L);
        link(listed("2026-10-01T00:00:00Z", null), "CONFLICT", 1L);
        link(listed("2026-11-01T00:00:00Z", null), "UNMATCHED", null);
        link(listed("2026-12-01T00:00:00Z", null), "MATCHED", 2L);
        link(listed("2026-12-02T00:00:00Z", null), "CONFLICT", 3L);

        assertEquals(matched, current(1).listingId());
        assertTrue(repository.findCurrent(3).isEmpty(), "a link under review is not a listing of the property");
    }

    @Test
    @DisplayName("When newer listings come from a pending or revoked source, then they are ignored")
    void whenSourceNotAuthorized_thenIgnored() {
        long authorized = listed("2025-01-10T00:00:00Z", null);
        link(authorized, "MATCHED", 1L);
        link(listing("PENDING_FEED", "P1", "FOR_SALE", "2026-11-01T00:00:00Z", null, PATH), "MATCHED", 1L);
        link(listing("REVOKED_FEED", "R1", "FOR_SALE", "2026-12-01T00:00:00Z", null, PATH), "MATCHED", 1L);
        link(listing("REVOKED_FEED", "R2", "FOR_SALE", "2026-12-01T00:00:00Z", null, PATH), "MATCHED", 2L);

        assertEquals(authorized, current(1).listingId());
        assertTrue(repository.findCurrent(2).isEmpty(), "only a revoked source's listing: no listing");
    }

    @Test
    @DisplayName("When the only linked record is of a home that was never listed, then the property has no listing")
    void whenOnlyNeverListed_thenEmpty() {
        link(neverListed("2026-12-10T00:00:00Z"), "MATCHED", 1L);

        assertTrue(repository.findCurrent(1).isEmpty());
    }

    @Test
    @DisplayName("When a never-listed record and a real listing are linked, then the real listing is returned even "
            + "if the record changed later")
    void whenNeverListedAndListing_thenTheListing() {
        long real = listed(null, "2025-05-01T00:00:00Z");
        link(real, "MATCHED", 1L);
        // without the rule this record would win: no listing date on either, and a later source change
        link(neverListed("2026-12-10T00:00:00Z"), "MATCHED", 1L);

        assertEquals(real, current(1).listingId());
    }

    @Test
    @DisplayName("When the permalink is a path, then url is the absolute Realtor.com page; an absolute permalink is "
            + "kept and a missing one stays null")
    void whenPermalink_thenAbsoluteUrl() {
        String absolute = "http://www.realtor.com/realestateandhomes-detail/456-Sample-Ave_Tampa_FL_33602_M11111-11111";
        link(listing(REALTOR_COM, "L1", "FOR_SALE", "2026-11-02T00:00:00Z", null, PATH), "MATCHED", 1L);
        link(listing(REALTOR_COM, "L2", "FOR_SALE", "2026-11-02T00:00:00Z", null, absolute), "MATCHED", 2L);
        link(listing(REALTOR_COM, "L3", "FOR_SALE", "2026-11-02T00:00:00Z", null, null), "MATCHED", 3L);

        assertEquals(PAGE, current(1).source().url());
        assertEquals(absolute, current(2).source().url());
        assertNull(current(3).source().url());
    }
}

package com.geointelli.ai.property.service.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.geointelli.ai.property.service.dto.ListingDTO;
import com.geointelli.ai.property.service.dto.ListingImportRequest;
import com.geointelli.ai.property.service.dto.ListingImportResultDTO;
import com.geointelli.ai.property.service.entity.ListingAuthorizationStatus;
import com.geointelli.ai.property.service.entity.ListingSource;
import com.geointelli.ai.property.service.entity.ListingStatus;
import com.geointelli.ai.property.service.service.ReferenceDataScopeService;
import com.geointelli.ai.property.service.service.impl.ListingImportServiceImpl;
import com.geointelli.ai.property.service.service.impl.ListingNormalizationServiceImpl;

/**
 * Opt-in checks of migration V66 and the listing import SQL (SCRUM-119) on a real PostgreSQL database, with the same
 * rules as EconomicIndicatorDatabaseTest: a schema of its own on a dedicated local test database whose name ends with
 * _test, dropped afterwards; never the application's database.
 */
@EnabledIfEnvironmentVariable(named = "ENVIRONMENTAL_TEST_DB_URL", matches = ".+")
class ListingDatabaseTest {

    private static final String SCHEMA = "listing_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant COLLECTED = Instant.parse("2026-11-20T08:00:00Z");

    private static JdbcTemplate jdbc;
    private static ListingImportServiceImpl service;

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
        // The part of counties that the import uses (fips_code comes from V42), then V45 and V66 as written
        jdbc.execute("CREATE TABLE counties (id bigint PRIMARY KEY, name varchar(100) NOT NULL, fips_code char(5))");
        jdbc.execute("INSERT INTO counties VALUES (1, 'Miami-Dade', '12086'), (2, 'Maricopa', '04013'), "
                + "(3, 'No code', NULL)");
        jdbc.execute(Files.readString(Path.of("src/main/resources/db/migration/V45__add_listing_sources.sql")));
        jdbc.execute(Files.readString(Path.of("src/main/resources/db/migration/V66__add_listings.sql")));
        jdbc.execute(Files.readString(Path.of("src/main/resources/db/migration/V72__add_listing_observations.sql")));

        ListingSource source = new ListingSource();
        source.setCode("REALTOR_COM");
        source.setAuthorizationStatus(ListingAuthorizationStatus.AUTHORIZED);
        ListingSourceRepository sources = mock(ListingSourceRepository.class);
        when(sources.findByCodeIgnoreCase(anyString())).thenReturn(Optional.of(source));
        ReferenceDataScopeService scopes = mock(ReferenceDataScopeService.class);
        when(scopes.hasTable("listings")).thenReturn(true);
        when(scopes.hasTable("listing_observations")).thenReturn(true);
        service = new ListingImportServiceImpl(sources,
                new ListingJdbcRepository(new NamedParameterJdbcTemplate(dataSource)),
                new ListingNormalizationServiceImpl(), scopes, JSON, new DataSourceTransactionManager(dataSource));
    }

    @AfterAll
    static void cleanup() {
        // SCHEMA is generated here, never supplied by a caller; the database URL is checked above.
        if (jdbc != null) jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    @BeforeEach
    void empty() {
        jdbc.execute("TRUNCATE listing_observations, listings, listing_imports RESTART IDENTITY");
    }

    private static ObjectNode home() throws Exception {
        return (ObjectNode) JSON.readTree("""
                {"property_id":"9876543210","listing_id":"2971234567","status":"for_sale",
                 "list_price":450000,"price_per_sqft":250,"list_date":"2026-10-05T14:00:00Z",
                 "last_update_date":"2026-11-18T09:30:00Z","last_sold_price":310000,"last_sold_date":"2019-06-12",
                 "tags":["swimming_pool","assumable_loan"],"source":{"listing_id":"A11223344","id":"MFRMLS"},
                 "location":{"address":{"line":"1234 NW 5th Ave","city":"Miami","state_code":"FL",
                   "postal_code":"33136","coordinate":{"lat":25.79,"lon":-80.2}},
                   "county":{"name":"Miami-Dade","fips_code":"12086"}},
                 "description":{"type":"single_family","beds":3,"baths_full":2,"sqft":1800}}
                """);
    }

    private static ListingImportResultDTO run(JsonNode... records) {
        return run(COLLECTED, records);
    }

    private static ListingImportResultDTO run(Instant collectedAt, JsonNode... records) {
        return service.importListings(new ListingImportRequest("REALTOR_COM", "f.json", collectedAt,
                List.of(records)), "admin");
    }

    private static Instant hours(long hours) {
        return COLLECTED.plusSeconds(hours * 3600);
    }

    private static ListingDTO stored() {
        return service.find("REALTOR_COM", "9876543210", null, null).get(0);
    }

    @Test
    @DisplayName("When a home is imported, then every column is stored and read back, prices kept apart")
    void whenImported_thenStoredAndReadBack() throws Exception {
        ListingImportResultDTO result = run(home());

        assertEquals(1, result.created());
        ListingDTO listing = stored();
        assertEquals(new BigDecimal("450000.00"), listing.listing().askingPrice());
        assertEquals(new BigDecimal("310000.00"), listing.listing().lastSoldPrice());
        assertEquals(List.of("swimming_pool"), listing.listing().tags());
        assertEquals(Instant.parse("2026-10-05T14:00:00Z"), listing.listing().listedAt());
        assertEquals("A11223344", listing.listing().mlsNumber());
        assertEquals(new BigDecimal("25.790000"), listing.listing().latitude());
        assertNull(listing.listing().bathroomsHalf());
        assertEquals(COLLECTED, listing.collectedAt());
        assertEquals(COLLECTED, listing.lastSeenAt());
        assertEquals(result.importId(), listing.firstImportId());

        Map<String, Object> load = jdbc.queryForMap("SELECT records_read, created, rejection_counts::text AS counts "
                + "FROM listing_imports WHERE id = ?", result.importId());
        assertEquals(1, load.get("records_read"));
        assertTrue(load.get("counts").toString().contains("\"MISSING_PROPERTY_ID\": 0"));
    }

    @Test
    @DisplayName("When the same file is imported again, then nothing is duplicated or written")
    void whenSameFileAgain_thenUnchanged() throws Exception {
        run(home());
        ListingImportResultDTO again = run(home());

        assertEquals(1, again.unchanged());
        assertEquals(0, again.created());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM listings", Integer.class));
        assertEquals(stored().firstImportId(), stored().lastImportId());
    }

    @Test
    @DisplayName("When the home is sold without a list price, then the asking price is kept and the sale stored apart")
    void whenSold_thenAskingPriceKept() throws Exception {
        run(home());
        ObjectNode sold = home();
        sold.put("status", "sold");
        sold.putNull("list_price");
        sold.put("price_per_sqft", 244);
        sold.put("last_sold_price", 440000);
        sold.put("last_sold_date", "2026-12-01");
        sold.put("last_update_date", "2026-12-01T10:00:00Z");

        assertEquals(1, run(sold).updated());
        ListingDTO listing = stored();
        assertEquals(ListingStatus.SOLD, listing.listing().listingStatus());
        assertEquals(new BigDecimal("450000.00"), listing.listing().askingPrice());
        assertEquals(new BigDecimal("250.00"), listing.listing().askingPricePerSqft());
        assertEquals(new BigDecimal("440000.00"), listing.listing().lastSoldPrice());
        assertTrue(listing.lastImportId() > listing.firstImportId());
    }

    @Test
    @DisplayName("When a record is older at the source than the stored one, then it is not written")
    void whenOlder_thenNotWritten() throws Exception {
        ObjectNode newer = home();
        newer.put("last_update_date", "2026-12-01T00:00:00Z");
        run(newer);
        ObjectNode older = home();
        older.put("list_price", 1);

        assertEquals(1, run(older).older());
        assertEquals(new BigDecimal("450000.00"), stored().listing().askingPrice());
    }

    @Test
    @DisplayName("When the home is relisted, then a new row is added and the previous listing is kept")
    void whenRelisted_thenNewRow() throws Exception {
        run(home());
        ObjectNode relisted = home();
        relisted.put("listing_id", "3000000001");
        relisted.put("list_date", "2027-01-01T00:00:00Z");

        assertEquals(1, run(relisted).created());
        List<ListingDTO> both = service.find("REALTOR_COM", "9876543210", null, null);
        assertEquals(2, both.size());
        assertEquals("3000000001", both.get(0).listing().sourceListingId());
        assertEquals(2, service.find("REALTOR_COM", null, "33136", 10).size());
    }

    @Test
    @DisplayName("V66 refuses a second row with the same source identity, a negative price, and seen before collected")
    void whenConstraintBroken_thenRefused() throws Exception {
        run(home());
        long importId = jdbc.queryForObject("SELECT max(id) FROM listing_imports", Long.class);
        String insert = "INSERT INTO listings (source_code, source_property_id, source_listing_id, listing_status, "
                + "asking_price, collected_at, last_seen_at, county_fips, first_import_id, last_import_id, "
                + "content_hash, created_at, updated_at) VALUES ('REALTOR_COM', ?, '2971234567', 'FOR_SALE', ?, now(), "
                + "now() + CAST(? AS interval), '12086', ?, ?, repeat('a', 64), now(), now())";

        assertThrows(DataIntegrityViolationException.class,
                () -> jdbc.update(insert, "9876543210", 1, "0 s", importId, importId));
        assertThrows(DataIntegrityViolationException.class,
                () -> jdbc.update(insert, "other", -1, "0 s", importId, importId));
        assertThrows(DataIntegrityViolationException.class,
                () -> jdbc.update(insert, "other", 1, "-1 hour", importId, importId));
    }

    @Test
    @DisplayName("When last_update_date is the same, then a file collected earlier does not undo a later one")
    void whenSameDateEarlierFile_thenNotWritten() throws Exception {
        run(hours(2), home());
        ObjectNode earlier = home();
        earlier.put("list_price", 1);

        ListingImportResultDTO result = run(hours(1), earlier);

        assertEquals(1, result.older());
        assertEquals(new BigDecimal("450000.00"), stored().listing().askingPrice());
        assertEquals(hours(2), stored().collectedAt());
        assertEquals(hours(2), stored().lastSeenAt());

        ObjectNode later = home();
        later.put("list_price", 440000);
        assertEquals(1, run(hours(3), later).updated());
        assertEquals(new BigDecimal("440000.00"), stored().listing().askingPrice());
        assertEquals(hours(3), stored().collectedAt());
    }

    @Test
    @DisplayName("When a later file holds the same values, then they are confirmed, so an earlier file stays older")
    void whenUnchangedLaterFile_thenConfirmed() throws Exception {
        ObjectNode undated = home();
        undated.remove("last_update_date");
        run(hours(1), undated);
        assertEquals(1, run(hours(3), undated).unchanged());
        assertEquals(hours(3), stored().collectedAt());
        assertEquals(hours(3), stored().lastSeenAt());

        ObjectNode between = home();
        between.remove("last_update_date");
        between.put("list_price", 1);
        assertEquals(1, run(hours(2), between).older());
        assertEquals(new BigDecimal("450000.00"), stored().listing().askingPrice());
    }

    @Test
    @DisplayName("When a file holds an older record, then only last_seen_at moves, and never backwards")
    void whenOlderRecord_thenOnlySeen() throws Exception {
        ObjectNode newer = home();
        newer.put("last_update_date", "2026-12-01T00:00:00Z");
        run(hours(1), newer);

        ObjectNode older = home();
        older.put("list_price", 1);
        assertEquals(1, run(hours(5), older).older());
        assertEquals(hours(1), stored().collectedAt());
        assertEquals(hours(5), stored().lastSeenAt());

        run(hours(4), newer);
        assertEquals(hours(5), stored().lastSeenAt());
    }

    @Test
    @DisplayName("When a file has impossible values, then those records are rejected and the others written")
    void whenImpossibleValues_thenOthersWritten() throws Exception {
        ObjectNode infinite = (ObjectNode) JSON.readTree(home().toString()
                .replace("\"property_id\":\"9876543210\"", "\"property_id\":\"P2\"")
                .replace("\"list_price\":450000", "\"list_price\":1e999"));
        ObjectNode exponent = home();
        exponent.put("property_id", "P3");
        exponent.put("list_price", "1e300000000");
        ObjectNode nul = home();
        nul.put("property_id", "P4");
        nul.put("mls_status", "Act" + '\0' + "ive");
        ObjectNode year = home();
        year.put("property_id", "P5");
        year.put("list_date", "+200000-01-01T00:00:00Z");
        ObjectNode floatId = (ObjectNode) JSON.readTree(home().toString()
                .replace("\"property_id\":\"9876543210\"", "\"property_id\":9876543210.0"));

        ListingImportResultDTO result = run(home(), infinite, exponent, nul, year, floatId);

        assertEquals(1, result.created());
        assertEquals(5, result.rejected());
        assertEquals(List.of("INVALID_PRICE", "INVALID_PRICE", "INVALID_TEXT", "INVALID_DATE", "DUPLICATE_IN_FILE"),
                result.rejections().stream().map(ListingImportResultDTO.Rejection::reason).toList());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM listings", Integer.class));
    }
}

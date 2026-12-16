package com.geointelli.ai.property.service.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Timestamp;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.geointelli.ai.property.service.dto.ListingMatchCoverageDTO;
import com.geointelli.ai.property.service.dto.ListingMatchRunResultDTO;
import com.geointelli.ai.property.service.entity.ListingSource;
import com.geointelli.ai.property.service.service.ReferenceDataScopeService;
import com.geointelli.ai.property.service.service.impl.ListingMatchingServiceImpl;

/**
 * Opt-in checks of migration V70 and the matching SQL of SCRUM-120 ({@link ListingMatchJdbcRepository}) on a real
 * PostgreSQL + PostGIS database, through the real matching service, with the same rules as ListingDatabaseTest: a
 * schema of its own on a dedicated local test database whose name ends with _test, dropped afterwards; never the
 * application's database.
 */
@EnabledIfEnvironmentVariable(named = "ENVIRONMENTAL_TEST_DB_URL", matches = ".+")
class ListingMatchDatabaseTest {

    private static final String SCHEMA = "listing_match_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final Timestamp IMPORTED = Timestamp.from(Instant.parse("2026-12-14T08:00:00Z"));
    /** A parcel around the point 25.765, -80.19. */
    private static final String PARCEL = "ST_Multi(ST_MakeEnvelope(-80.191, 25.764, -80.189, 25.766, 4326))";

    private static JdbcTemplate jdbc;
    private static ListingMatchingServiceImpl service;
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
        // PostGIS lives in public.
        dataSource.setCurrentSchema(SCHEMA + ",public");
        jdbc = new JdbcTemplate(dataSource);
        // The parts of counties (type from V68), county_subdivisions (V68, SCRUM-224), properties (subdivision_id from
        // V69), addresses and parcels that the matching reads; then V45, V66 and V70 as written
        jdbc.execute("CREATE TABLE counties (id bigint PRIMARY KEY, name varchar(100) NOT NULL, fips_code char(5), "
                + "type varchar(20) NOT NULL DEFAULT 'COUNTY')");
        jdbc.execute("INSERT INTO counties VALUES (1, 'Miami-Dade', '12086', 'COUNTY'), "
                + "(2, 'Broward', '12011', 'COUNTY')");
        jdbc.execute("CREATE TABLE county_subdivisions (id bigint PRIMARY KEY, county_id bigint NOT NULL "
                + "REFERENCES counties (id), parent_subdivision_id bigint, geoid varchar(10) NOT NULL, "
                + "name varchar(120) NOT NULL, type varchar(20) NOT NULL)");
        jdbc.execute("CREATE TABLE properties (id bigint PRIMARY KEY, parent_property_id bigint REFERENCES properties "
                + "(id), county_id bigint REFERENCES counties (id), subdivision_id bigint REFERENCES "
                + "county_subdivisions (id), folio varchar(50))");
        jdbc.execute("CREATE INDEX ON properties (parent_property_id)");
        jdbc.execute("CREATE TABLE addresses (id bigserial PRIMARY KEY, property_id bigint REFERENCES properties (id), "
                + "street_number integer NOT NULL, street_prefix varchar(10), street_name varchar(100), "
                + "street_suffix varchar(20), street_suffix_direction varchar(10), unit varchar(40), zip varchar(10))");
        jdbc.execute("CREATE TABLE parcels (id bigserial PRIMARY KEY, property_id bigint, "
                + "geom geometry(MultiPolygon, 4326))");
        jdbc.execute(Files.readString(Path.of("src/main/resources/db/migration/V45__add_listing_sources.sql")));
        jdbc.execute(Files.readString(Path.of("src/main/resources/db/migration/V66__add_listings.sql")));
        jdbc.execute(Files.readString(
                Path.of("src/main/resources/db/migration/V70__add_listing_property_matches.sql")));

        ListingSource source = new ListingSource();
        source.setCode("REALTOR_COM");
        ListingSourceRepository sources = mock(ListingSourceRepository.class);
        when(sources.findByCodeIgnoreCase(anyString())).thenReturn(Optional.of(source));
        ReferenceDataScopeService scopes = mock(ReferenceDataScopeService.class);
        when(scopes.hasTable(anyString())).thenReturn(true);
        ListingMatchJdbcRepository repository = new ListingMatchJdbcRepository(
                new NamedParameterJdbcTemplate(dataSource)) {
            @Override
            public boolean hasColumn(String table, String column) {
                // the migration check reads the public schema; this test's tables are in its own schema
                return true;
            }
        };
        service = new ListingMatchingServiceImpl(repository, sources, scopes, new ObjectMapper(),
                new DataSourceTransactionManager(dataSource));
    }

    @AfterAll
    static void cleanup() {
        // SCHEMA is generated here, never supplied by a caller; the database URL is checked above.
        if (jdbc != null) jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    @BeforeEach
    void empty() {
        jdbc.execute("TRUNCATE listing_property_matches, listings, listing_imports, parcels, addresses, properties, "
                + "county_subdivisions RESTART IDENTITY");
        importId = jdbc.queryForObject("INSERT INTO listing_imports (source_code, file_name, collected_at, "
                + "records_read, created, updated, unchanged, older, rejected, rejection_counts, imported_by, "
                + "imported_at) VALUES ('REALTOR_COM', 'f.json', ?, 0, 0, 0, 0, 0, 0, '{}', 'test', ?) RETURNING id",
                Long.class, IMPORTED, IMPORTED);
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private static void property(long id, Long parentId, String prefix, int number, String name, String suffix,
                                 String unit, String zip) {
        jdbc.update("INSERT INTO properties (id, parent_property_id, county_id, folio) VALUES (?, ?, 1, ?)", id,
                parentId, "F" + id);
        jdbc.update("INSERT INTO addresses (property_id, street_number, street_prefix, street_name, street_suffix, "
                + "unit, zip) VALUES (?, ?, ?, ?, ?, ?, ?)", id, number, prefix, name, suffix, unit, zip);
    }

    /** A Miami-Dade listing; returns its id. */
    private static long listing(String number, String direction, String name, String suffix, String unit, String zip,
                                boolean withPoint) {
        String key = UUID.randomUUID().toString().substring(0, 12);
        return jdbc.queryForObject("""
                INSERT INTO listings (source_code, source_property_id, source_listing_id, listing_status,
                    collected_at, last_seen_at, street_number, street_direction, street_name, street_suffix, unit,
                    zip_code, latitude, longitude, county_fips, first_import_id, last_import_id, content_hash,
                    created_at, updated_at)
                VALUES ('REALTOR_COM', ?, ?, 'FOR_SALE', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, '12086', ?, ?,
                    repeat('a', 64), ?, ?)
                RETURNING id""", Long.class, key, key + "-L", IMPORTED, IMPORTED, number, direction, name, suffix,
                unit, zip, withPoint ? 25.765 : null, withPoint ? -80.19 : null, importId, importId, IMPORTED,
                IMPORTED);
    }

    private static ListingMatchRunResultDTO run(boolean recheckMatched, boolean recheckUnmatched, Long after,
                                                Integer max) {
        return service.run(null, null, recheckMatched, recheckUnmatched, after, max);
    }

    private static Map<String, Object> stored(long listingId) {
        return jdbc.queryForMap("SELECT status, reason, property_id, method, matched_at, checked_at, "
                + "candidate_property_ids::text AS candidates FROM listing_property_matches WHERE listing_id = ?",
                listingId);
    }

    // ------------------------------------------------------------------------------------------------ F1: progress

    @Test
    @DisplayName("When most listings stay unmatched and there are more than maxListings, then repeated runs reach "
            + "every listing and more becomes false")
    void whenManyUnmatched_thenRepeatedRunsReachTheEnd() {
        for (int i = 1; i <= 20; i++) {
            listing("9999", null, "Nowhere", "Rd", null, "33130", false);
        }
        for (int i = 1; i <= 10; i++) {
            property(i, null, null, i, "MAIN", "ST", null, "33130");
            listing(String.valueOf(i), null, "Main", "St", null, "33130", false);
        }

        ListingMatchRunResultDTO first = run(false, false, null, 10);
        ListingMatchRunResultDTO second = run(false, false, null, 10);
        ListingMatchRunResultDTO third = run(false, false, null, 10);
        ListingMatchRunResultDTO fourth = run(false, false, null, 10);

        assertEquals(List.of(10, 10, 10, 0), List.of(first.checked(), second.checked(), third.checked(),
                fourth.checked()));
        assertEquals(List.of(10L, 20L, 30L), List.of(first.lastListingId(), second.lastListingId(),
                third.lastListingId()));
        assertTrue(first.more());
        assertTrue(second.more());
        assertFalse(third.more(), "the last 10 were checked: nothing is waiting");
        assertFalse(fourth.more());
        assertNull(fourth.lastListingId());
        assertEquals(10, first.unmatched());
        assertEquals(10, third.matched());
        assertEquals(10, third.newlyMatched());

        ListingMatchCoverageDTO coverage = service.coverage(null, null);
        assertEquals(30, coverage.listings());
        assertEquals(0, coverage.notChecked());
        assertEquals(10, coverage.matched());
        assertEquals(20, coverage.unmatched());
        assertEquals(30, jdbc.queryForObject("SELECT count(*) FROM listing_property_matches", Integer.class));
    }

    @Test
    @DisplayName("When a listing changes, then only it is checked again; a recheck goes on after lastListingId")
    void whenChangedOrRecheck_thenCheckedAgain() {
        long a = listing("9999", null, "Nowhere", "Rd", null, "33130", false);
        long b = listing("9998", null, "Nowhere", "Rd", null, "33130", false);
        long c = listing("9997", null, "Nowhere", "Rd", null, "33130", false);
        property(1, null, null, 1, "MAIN", "ST", null, "33130");
        property(2, null, null, 2, "MAIN", "ST", null, "33130");
        listing("1", null, "Main", "St", null, "33130", false);
        listing("2", null, "Main", "St", null, "33130", false);
        assertEquals(5, run(false, false, null, null).checked());
        assertEquals(0, run(false, false, null, null).checked());

        jdbc.update("UPDATE listings SET updated_at = updated_at + interval '1 hour' WHERE id = ?", b);
        ListingMatchRunResultDTO changed = run(false, false, null, null);
        assertEquals(1, changed.checked());
        assertEquals(b, changed.lastListingId());

        // the property arrives: a recheck of the listings not matched finds it, two at a time
        property(9998, null, null, 9998, "NOWHERE", "RD", null, "33130");
        ListingMatchRunResultDTO page1 = run(false, true, null, 2);
        assertEquals(2, page1.checked());
        assertEquals(b, page1.lastListingId());
        assertTrue(page1.more());
        ListingMatchRunResultDTO page2 = run(false, true, page1.lastListingId(), 2);
        assertEquals(1, page2.checked());
        assertEquals(c, page2.lastListingId());
        assertFalse(page2.more());
        assertEquals(1, page1.matched() + page2.matched());
        assertEquals("MATCHED", stored(b).get("status"));
        assertEquals(9998L, stored(b).get("property_id"));
        assertEquals("UNMATCHED", stored(a).get("status"));

        ListingMatchRunResultDTO matched = run(true, false, null, null);
        assertEquals(3, matched.checked());
        assertEquals(3, matched.matched());
        assertEquals(0, matched.newlyMatched());
        assertEquals(5, jdbc.queryForObject("SELECT count(*) FROM listing_property_matches", Integer.class));
    }

    // ------------------------------------------------------------------------------------------------ the SQL

    @Test
    @DisplayName("When more than 500 properties have the house number in a county and the listing has no ZIP, then "
            + "AMBIGUOUS TOO_MANY_CANDIDATES; with its ZIP, the one property is linked")
    void whenCountyWideOverCap_thenTooManyCandidates() {
        jdbc.update("INSERT INTO properties (id, county_id, folio) "
                + "SELECT g, 1, 'F' || g FROM generate_series(1, 501) g");
        // 499 other streets, then 300 PALM AVE in two cities: 500 in 33010 and 501 in 33139
        jdbc.update("""
                INSERT INTO addresses (property_id, street_number, street_name, street_suffix, zip)
                SELECT g, 300, CASE WHEN g >= 500 THEN 'PALM' ELSE 'OTHER ' || g END, 'AVE',
                       CASE WHEN g = 501 THEN '33139' ELSE '33010-0000' END
                FROM generate_series(1, 501) g""");
        long noZip = listing("300", null, "Palm", "Ave", null, null, false);
        long withZip = listing("300", null, "Palm", "Ave", null, "33010", false);

        run(false, false, null, null);

        Map<String, Object> ambiguous = stored(noZip);
        assertEquals("AMBIGUOUS", ambiguous.get("status"));
        assertEquals("TOO_MANY_CANDIDATES", ambiguous.get("reason"));
        assertNull(ambiguous.get("property_id"));
        Map<String, Object> linked = stored(withZip);
        assertEquals("MATCHED", linked.get("status"));
        assertEquals(500L, linked.get("property_id"));
        assertEquals("AMBIGUOUS", service.findMatches("ambiguous", "too_many_candidates", null, null, null, null, null)
                .content().get(0).status());
    }

    @Test
    @DisplayName("When the county stores 'SW 8 ST' with a ZIP+4 and a parcel under the point, then the listing "
            + "'1000 SW 8th St' is linked by address and parcel; new contradicting evidence makes it CONFLICT")
    void whenNumberedStreetAndParcel_thenLinkedThenConflict() {
        property(101, null, "SW", 1000, "8", "ST", null, "33130-1234");
        property(102, null, "SW", 1000, "18", "ST", null, "33130");
        jdbc.update("INSERT INTO parcels (property_id, geom) VALUES (101, " + PARCEL + ")");
        long id = listing("1000", "SW", "8th", "St", null, "33130", true);

        ListingMatchRunResultDTO result = run(false, false, null, null);

        assertEquals(1, result.matched());
        Map<String, Object> linked = stored(id);
        assertEquals("MATCHED", linked.get("status"));
        assertEquals(101L, linked.get("property_id"));
        assertEquals("ADDRESS_AND_PARCEL", linked.get("method"));
        Object matchedAt = linked.get("matched_at");

        // a second property at the same address appears and the listing is re-imported
        property(103, null, "SW", 1000, "8TH", "STREET", null, "33130");
        jdbc.update("UPDATE listings SET updated_at = updated_at + interval '1 hour' WHERE id = ?", id);
        jdbc.update("UPDATE parcels SET property_id = 103");
        run(false, false, null, null);

        Map<String, Object> conflict = stored(id);
        assertEquals("CONFLICT", conflict.get("status"));
        assertEquals("EXISTING_LINK_CONFLICT", conflict.get("reason"));
        assertEquals(101L, conflict.get("property_id"));
        assertEquals("ADDRESS_AND_PARCEL", conflict.get("method"));
        assertEquals(matchedAt, conflict.get("matched_at"));
        assertEquals("{103}", conflict.get("candidates"));
    }

    @Test
    @DisplayName("When a building's units are properties of their own, then a listing without a unit is not linked "
            + "to the building, and a listing with a unit is linked to that unit")
    void whenBuildingWithUnits_thenNoLinkWithoutUnit() {
        property(800, null, null, 200, "MAIN", "ST", null, "33130");
        property(801, 800L, null, 200, "MAIN", "ST", "801", "33130");
        property(802, 800L, null, 200, "MAIN", "ST", "802", "33130");
        jdbc.update("INSERT INTO parcels (property_id, geom) VALUES (800, " + PARCEL + ")");
        long building = listing("200", null, "Main", "St", null, "33130", true);
        long unit = listing("200", null, "Main", "St", "Unit 801", "33130", true);

        run(false, false, null, null);

        Map<String, Object> several = stored(building);
        assertEquals("AMBIGUOUS", several.get("status"));
        assertEquals("SEVERAL_PROPERTIES", several.get("reason"));
        assertEquals("{800}", several.get("candidates"));
        Map<String, Object> linked = stored(unit);
        assertEquals("MATCHED", linked.get("status"));
        assertEquals(801L, linked.get("property_id"));
        assertEquals("ADDRESS_AND_PARCEL", linked.get("method"));
    }
}

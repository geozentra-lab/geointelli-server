package com.geointelli.ai.property.service.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.data.jpa.repository.Query;

/**
 * Opt-in checks of {@link ParcelRepository#findDistinctCountyNames} on a real PostgreSQL + PostGIS database
 * (SCRUM-214): which counties it lists, and that it stays fast with every US county loaded while the properties sit
 * in one county. Same rules as LocationBoundariesDatabaseTest: a schema of its own on a dedicated local test database
 * whose name ends with _test, dropped afterwards; never the application's database.
 */
@EnabledIfEnvironmentVariable(named = "ENVIRONMENTAL_TEST_DB_URL", matches = ".+")
class ParcelCountyNamesDatabaseTest {

    private static final String SCHEMA = "parcel_counties_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final String MAPPED = "ST_Multi(ST_MakeEnvelope(-80.3, 25.7, -80.2, 25.8, 4326))";

    private static PGSimpleDataSource dataSource;

    @BeforeAll
    static void prepare() throws Exception {
        String url = System.getenv("ENVIRONMENTAL_TEST_DB_URL");
        if (!url.matches("jdbc:postgresql://(localhost|127\\.0\\.0\\.1):[0-9]+/[A-Za-z0-9_]+_test")) {
            throw new IllegalStateException("Only a dedicated local database whose name ends with _test is allowed");
        }
        dataSource = new PGSimpleDataSource();
        dataSource.setUrl(url);
        dataSource.setUser(System.getenv("DB_USER"));
        dataSource.setPassword(System.getenv("DB_PASSWORD"));
        // PostGIS lives in public.
        dataSource.setCurrentSchema(SCHEMA + ",public");
        execute("CREATE SCHEMA " + SCHEMA,
                "CREATE TABLE counties (id bigint PRIMARY KEY, name varchar(100) NOT NULL)",
                "CREATE TABLE properties (id bigint PRIMARY KEY, county_id bigint)",
                // the production tables lead an index with county_id: uq_properties_county_folio
                "CREATE INDEX ON properties (county_id)",
                "CREATE TABLE parcels (id bigint PRIMARY KEY, property_id bigint, geom geometry(MultiPolygon, 4326))",
                "CREATE INDEX ON parcels (property_id)");
    }

    @AfterAll
    static void cleanup() throws Exception {
        // SCHEMA is generated here, never supplied by a caller; the database URL is checked above.
        if (dataSource != null) execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    @BeforeEach
    void empty() throws Exception {
        execute("TRUNCATE counties, properties, parcels");
    }

    private static void execute(String... statements) throws Exception {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            for (String sql : statements) statement.execute(sql);
        }
    }

    /** Runs the repository's own SQL, cancelled by PostgreSQL itself after {@code timeout}. */
    private static List<String> countyNames(String timeout) throws Exception {
        String sql = ParcelRepository.class.getMethod("findDistinctCountyNames").getAnnotation(Query.class).value();
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("SET statement_timeout = '" + timeout + "'");
            List<String> names = new ArrayList<>();
            try (ResultSet rows = statement.executeQuery(sql)) {
                while (rows.next()) names.add(rows.getString(1));
            }
            return names;
        }
    }

    @Test
    @DisplayName("Lists the counties with a mapped parcel once each, by name; skips the others")
    void countiesWithMappedParcels() throws Exception {
        execute("""
                INSERT INTO counties VALUES
                    (10, 'Miami-Dade'), (11, 'Broward'), (12, 'Alachua'), (20, 'Orange'), (30, 'Orange')""",
                // Broward's only parcel has no geometry; Alachua has no property; the last property has no county
                "INSERT INTO properties VALUES (1, 10), (2, 10), (3, 11), (4, 20), (5, 30), (6, NULL)",
                "INSERT INTO parcels VALUES (1, 1, " + MAPPED + "), (2, 2, " + MAPPED + "), (3, 3, NULL), "
                        + "(4, 4, " + MAPPED + "), (5, 5, " + MAPPED + "), (6, 6, " + MAPPED + ")");

        assertEquals(List.of("Miami-Dade", "Orange"), countyNames("10s"));
    }

    @Test
    @DisplayName("Every US county loaded, properties in one county: answers in seconds, not one scan per county")
    void everyCountyLoadedPropertiesInOne() throws Exception {
        // Like the local data after V57: 3,144 counties, the properties in one of them, one mapped parcel.
        execute("INSERT INTO counties SELECT g, 'County ' || lpad(g::text, 4, '0') FROM generate_series(1, 3144) g",
                "INSERT INTO properties SELECT g, 1500 FROM generate_series(1, 100000) g",
                "INSERT INTO parcels SELECT g, g, CASE WHEN g = 100000 THEN " + MAPPED + " END "
                        + "FROM generate_series(1, 100000) g",
                "ANALYZE counties", "ANALYZE properties", "ANALYZE parcels");

        // The query of #142 read every property for each of the 3,143 empty counties and ran out of time here.
        assertEquals(List.of("County 1500"), countyNames("5s"));
    }
}

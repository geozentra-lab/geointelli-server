package com.geointelli.ai.property.service.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Opt-in checks of the boundary queries of SCRUM-208 on a real PostgreSQL + PostGIS database: the SQL of
 * {@link CountyRepository#findBoundariesGeoJson} and {@link StateRepository#findBoundariesGeoJson}, read from their
 * {@code @Query}, with hasData computed once per answer. Same rules as BoundaryLayerDatabaseTest: a schema of its own on
 * a dedicated local test database whose name ends with _test, dropped afterwards; never the application's database.
 */
@EnabledIfEnvironmentVariable(named = "ENVIRONMENTAL_TEST_DB_URL", matches = ".+")
class LocationBoundariesDatabaseTest {

    private static final String SCHEMA = "location_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final ObjectMapper JSON = new ObjectMapper();

    private static JdbcTemplate jdbc;
    private static NamedParameterJdbcTemplate named;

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
        // PostGIS lives in public.
        dataSource.setCurrentSchema(SCHEMA + ",public");
        try (Connection connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + SCHEMA);
        }
        jdbc = new JdbcTemplate(dataSource);
        named = new NamedParameterJdbcTemplate(jdbc);
        jdbc.execute("""
                CREATE TABLE states (id bigint PRIMARY KEY, code varchar(2) NOT NULL, name varchar(100) NOT NULL,
                    fips_code char(2), boundary geometry(MultiPolygon, 4326), boundary_source varchar(200),
                    boundary_vintage varchar(20))""");
        jdbc.execute("""
                CREATE TABLE counties (id bigint PRIMARY KEY, state_id bigint NOT NULL REFERENCES states(id),
                    name varchar(100) NOT NULL, fips_code char(5), boundary geometry(MultiPolygon, 4326),
                    boundary_source varchar(200), boundary_vintage varchar(20))""");
        jdbc.execute("CREATE TABLE properties (id bigint PRIMARY KEY, county_id bigint)");
        jdbc.execute("""
                INSERT INTO states VALUES
                    (1, 'FL', 'Florida', '12', ST_Multi(ST_MakeEnvelope(-87.6, 24.5, -80.0, 31.0, 4326)), 'Census', '2024'),
                    (2, 'GA', 'Georgia', '13', ST_Multi(ST_MakeEnvelope(-85.6, 30.4, -80.8, 35.0, 4326)), 'Census', '2024'),
                    (3, 'TX', 'Texas', '48', NULL, NULL, NULL)""");
        jdbc.execute("""
                INSERT INTO counties VALUES
                    (10, 1, 'Miami-Dade', '12086', ST_Multi(ST_MakeEnvelope(-80.9, 25.1, -80.1, 25.98, 4326)), 'Census', '2024'),
                    (11, 1, 'Broward', '12011', ST_Multi(ST_MakeEnvelope(-80.9, 25.98, -80.0, 26.4, 4326)), 'Census', '2024'),
                    (12, 1, 'Alachua', '12001', NULL, NULL, NULL),
                    (20, 2, 'Fulton', '13121', ST_Multi(ST_MakeEnvelope(-84.9, 33.5, -84.1, 34.2, 4326)), 'Census', '2024')""");
        // Properties of Miami-Dade only, and one without a county
        jdbc.execute("INSERT INTO properties VALUES (1, 10), (2, 10), (3, NULL)");
    }

    @AfterAll
    static void cleanup() {
        // SCHEMA is generated here, never supplied by a caller; the database URL is checked above.
        if (jdbc != null) jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    private static String sql(Class<?> repository, String method, Class<?>... parameters) throws Exception {
        return repository.getMethod(method, parameters).getAnnotation(Query.class).value();
    }

    private static JsonNode counties(long stateId) throws Exception {
        String text = named.queryForObject(sql(CountyRepository.class, "findBoundariesGeoJson", Long.class, double.class),
                Map.of("stateId", stateId, "tolerance", 0.0005), String.class);
        return JSON.readTree(text);
    }

    private static List<String> names(JsonNode collection, String property) {
        List<String> names = new ArrayList<>();
        collection.get("features").forEach(feature -> names.add(feature.get("properties").get(property).asText()));
        return names;
    }

    @Test
    @DisplayName("County boundaries: the state's counties with a boundary, by name, hasData only where properties are")
    void countyBoundaries() throws Exception {
        JsonNode florida = counties(1);

        assertEquals("FeatureCollection", florida.get("type").asText());
        assertEquals(List.of("Broward", "Miami-Dade"), names(florida, "name"));
        JsonNode broward = florida.get("features").get(0);
        JsonNode miamiDade = florida.get("features").get(1);
        assertFalse(broward.get("properties").get("hasData").asBoolean());
        assertTrue(miamiDade.get("properties").get("hasData").asBoolean());
        assertEquals(10, miamiDade.get("id").asInt());
        assertEquals("12086", miamiDade.get("properties").get("fips").asText());
        assertEquals("FL", miamiDade.get("properties").get("state").asText());
        florida.get("features").forEach(county ->
                assertEquals("MultiPolygon", county.get("geometry").get("type").asText()));

        assertFalse(counties(2).get("features").get(0).get("properties").get("hasData").asBoolean());
        assertEquals(0, counties(3).get("features").size());
    }

    @Test
    @DisplayName("State boundaries: states with a boundary, by code, hasData only for the state holding properties")
    void stateBoundaries() throws Exception {
        String text = named.queryForObject(sql(StateRepository.class, "findBoundariesGeoJson", double.class),
                Map.of("tolerance", 0.02), String.class);
        JsonNode states = JSON.readTree(text);

        assertEquals(List.of("FL", "GA"), names(states, "code"));
        assertTrue(states.get("features").get(0).get("properties").get("hasData").asBoolean());
        assertFalse(states.get("features").get(1).get("properties").get("hasData").asBoolean());
        // a single-part boundary is simplified to a Polygon; the answer still says MultiPolygon, as documented
        states.get("features").forEach(state -> assertEquals("MultiPolygon", state.get("geometry").get("type").asText()));
    }

    @Test
    @DisplayName("County names of a state, for the import lookup, say which county has a FIPS code")
    void countyNamesInState() throws Exception {
        List<Map<String, Object>> rows = named.queryForList(
                sql(CountyRepository.class, "findNamesInState", String.class), Map.of("state", "florida"));

        assertEquals(3, rows.size());
        assertTrue(rows.stream().allMatch(row -> row.values().toArray()[2] instanceof Boolean));
    }
}

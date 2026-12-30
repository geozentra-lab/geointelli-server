package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.geointelli.ai.property.service.dto.PropertySearchItem;
import com.geointelli.ai.property.service.dto.PropertySearchRequest;
import com.geointelli.ai.property.service.dto.PropertySearchResponse;
import com.geointelli.ai.property.service.dto.StateDTO;
import com.geointelli.ai.property.service.repository.JdbcAmenityCoverageReader;
import com.geointelli.ai.property.service.repository.JdbcPlaceSearchReader;
import com.geointelli.ai.property.service.service.LocationService;
import com.geointelli.ai.property.service.service.PropertySearchValidationService;

/**
 * Opt-in check of the search of a whole state county by county (SCRUM-225) through the real JPA Criteria queries on
 * PostgreSQL + PostGIS, with the indexes of V71: pages, totals and every sort match one plain query over the whole
 * state, and each county's query reads its index in order. A schema of its own on a dedicated local test database whose
 * name ends with _test, dropped afterwards; never the application's database.
 * Fixture: Florida (Miami-Dade, Broward) holds properties 1 to 12,000, imported first; Arizona (Maricopa: odd IDs,
 * Pima: even IDs) holds 20,001 to 23,000, imported after. Every sort value is missing on some properties, the year is
 * sometimes invalid ('0000', 'abc') or padded (' 1990 '), and four properties have 20 or more bedrooms. Every third
 * property of Miami-Dade is in the city of Miami and every fifth in the Brickell neighborhood; every 50th of Broward
 * has the ZIP code 33301.
 */
@EnabledIfEnvironmentVariable(named = "ENVIRONMENTAL_TEST_DB_URL", matches = ".+")
@DataJpaTest(showSql = false, properties = {"spring.jpa.hibernate.ddl-auto=none", "spring.flyway.enabled=false",
        "spring.jpa.properties.hibernate.session_factory.statement_inspector="
                + "com.geointelli.ai.property.service.service.impl.RecordedStatements"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({PropertySearchServiceImpl.class, AmenityCoverageServiceImpl.class, JdbcAmenityCoverageReader.class,
    JdbcPlaceSearchReader.class})
class PropertySearchByCountyDatabaseTest {

    private static final String SCHEMA = "search_county_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final long FLORIDA = 1;
    private static final long ARIZONA = 2;
    /** Sort value of each sortBy, as plain SQL on properties p, for the expected order. */
    private static final Map<String, String> VALUES = Map.of(
        "bedrooms", "p.bedroom_count", "bathrooms", "p.bathroom_count", "livingAreaSqft", "p.building_heated_area",
        "lotSize", "p.lot_size", "yearBuilt", "CASE WHEN length(btrim(p.year_built)) = 4 AND "
            + "regexp_replace(btrim(p.year_built), '^[0-9]{4}$', '') = '' AND btrim(p.year_built) <> '0000' "
            + "THEN btrim(p.year_built) END");
    /** SQL of a query over the state's county list: the single query. */
    private static final String IN_COUNTIES = "\\w+\\.county_id in ?\\(";
    /** SQL of a query over one county: the search county by county. */
    private static final String ONE_COUNTY = "\\w+\\.county_id ?= ?\\?";

    @Autowired
    private PropertySearchServiceImpl search;
    @MockBean
    private PropertySearchValidationService validation;
    @MockBean
    private LocationService locationService;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        String url = url();
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + SCHEMA);
            // PostGIS lives in public.
            statement.execute("SET search_path = " + SCHEMA + ", public");
            fixture(statement);
        }
        registry.add("spring.datasource.url", () -> url + "?currentSchema=" + SCHEMA + ",public");
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.datasource.username", () -> System.getenv("DB_USER"));
        registry.add("spring.datasource.password", () -> System.getenv("DB_PASSWORD"));
    }

    @AfterAll
    static void cleanup() throws Exception {
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            // SCHEMA is generated here, never supplied by a caller; the database URL is checked.
            statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    private static Connection connect() throws Exception {
        return DriverManager.getConnection(url(), System.getenv("DB_USER"), System.getenv("DB_PASSWORD"));
    }

    private static String url() {
        String url = System.getenv("ENVIRONMENTAL_TEST_DB_URL");
        if (!url.matches("jdbc:postgresql://(localhost|127\\.0\\.0\\.1):[0-9]+/[A-Za-z0-9_]+_test")) {
            throw new IllegalStateException("Only a dedicated local database whose name ends with _test is allowed");
        }
        return url;
    }

    private static void fixture(Statement db) throws Exception {
        db.execute("CREATE TABLE states (id bigint PRIMARY KEY, code varchar(2) NOT NULL, name varchar(100) NOT NULL)");
        db.execute("""
                CREATE TABLE counties (id bigint PRIMARY KEY, name varchar(100) NOT NULL,
                    state_id bigint NOT NULL REFERENCES states(id), fips_code char(5))""");
        db.execute("""
                CREATE TABLE properties (id bigint PRIMARY KEY, folio varchar(255), county_id bigint,
                    bedroom_count numeric, bathroom_count numeric, building_heated_area numeric, lot_size float8,
                    year_built varchar(255), dor_code varchar(255), dor_description varchar(255),
                    neighborhood varchar(255), neighborhood_description varchar(255), parent_property_id bigint)""");
        db.execute("""
                CREATE TABLE addresses (id bigint PRIMARY KEY, property_id bigint UNIQUE, address varchar(255),
                    city varchar(255), zip varchar(255))""");
        db.execute("""
                CREATE TABLE parcels (fid bigint PRIMARY KEY, property_id bigint, folio varchar(255),
                    lot_size float8, geom geometry(MultiPolygon, 4326))""");
        db.execute("INSERT INTO states VALUES (1, 'FL', 'Florida'), (2, 'AZ', 'Arizona')");
        db.execute("""
                INSERT INTO counties VALUES (10, 'Miami-Dade', 1, '12086'), (11, 'Broward', 1, '12011'),
                    (20, 'Maricopa', 2, '04013'), (21, 'Pima', 2, '04019')""");
        String values = """
                CASE WHEN g %% 10 = 0 THEN NULL WHEN g IN (%s) THEN 25 ELSE g %% 6 END,
                CASE WHEN g %% 7 = 0 THEN NULL ELSE g %% 4 END,
                CASE WHEN g %% 9 = 0 THEN NULL ELSE (g * 37) %% 3000 END,
                CASE WHEN g %% 8 = 0 THEN NULL ELSE ((g * 13) %% 5000) / 4.0 END,
                CASE g %% 11 WHEN 0 THEN NULL WHEN 1 THEN '0000' WHEN 2 THEN 'abc' WHEN 3 THEN ' 1990 '
                    ELSE (1900 + g %% 120)::text END""";
        db.execute(("INSERT INTO properties (id, folio, county_id, bedroom_count, bathroom_count, building_heated_area, "
                + "lot_size, year_built) SELECT g, 'F' || g, CASE WHEN g <= 6000 THEN 10 ELSE 11 END, " + values
                + " FROM generate_series(1, 12000) g").formatted("7, 6007"));
        db.execute(("INSERT INTO properties (id, folio, county_id, bedroom_count, bathroom_count, building_heated_area, "
                + "lot_size, year_built) SELECT g, 'A' || g, CASE WHEN g %% 2 = 1 THEN 20 ELSE 21 END, " + values
                + " FROM generate_series(20001, 23000) g").formatted("20011, 22222"));
        db.execute("UPDATE properties SET neighborhood = 'Brickell' WHERE id <= 6000 AND id % 5 = 0");
        db.execute("""
                INSERT INTO addresses (id, property_id, address, city, zip)
                SELECT g, g, g || ' MAIN ST', CASE WHEN g <= 6000 AND g % 3 = 0 THEN 'Miami' ELSE 'Test City' END,
                    CASE WHEN g BETWEEN 6001 AND 12000 AND g % 50 = 0 THEN '33301' ELSE '00000' END
                FROM generate_series(1, 23000) g
                WHERE g <= 12000 OR g > 20000""");
        for (String index : migrationIndexes()) db.execute(index);
        db.execute("ANALYZE");
    }

    /** The CREATE INDEX statements of V71, so the test reads the very indexes RDS gets. */
    private static List<String> migrationIndexes() throws Exception {
        try (InputStream in = PropertySearchByCountyDatabaseTest.class.getResourceAsStream(
                "/db/migration/V71__add_property_search_county_sort_indexes.sql")) {
            String sql = new String(in.readAllBytes(), StandardCharsets.UTF_8).replaceAll("(?m)^--.*$", "");
            List<String> statements = new ArrayList<>();
            for (String statement : sql.split(";")) {
                if (!statement.isBlank()) statements.add(statement.trim());
            }
            return statements;
        }
    }

    @BeforeEach
    void states() {
        when(locationService.requireState("FL")).thenReturn(state(FLORIDA, "FL", "Florida"));
        when(locationService.requireState("AZ")).thenReturn(state(ARIZONA, "AZ", "Arizona"));
    }

    private static StateDTO state(long id, String code, String name) {
        StateDTO state = new StateDTO();
        state.setId(id);
        state.setCode(code);
        state.setName(name);
        return state;
    }

    private static PropertySearchRequest state(String code, String sortBy, String direction, int page, int size) {
        PropertySearchRequest request = new PropertySearchRequest();
        request.setState(code);
        request.setSortBy(sortBy);
        request.setDirection(direction);
        request.setPage(page);
        request.setSize(size);
        return request;
    }

    /** IDs of the page in the order of one plain query over the whole state. */
    private static List<Long> expected(long stateId, String sortBy, String direction, String filter, int page,
            int size) throws Exception {
        String order = "id".equals(sortBy) ? "p.id " + direction
            : "(%1$s) IS NULL, (%1$s) %2$s, p.id %2$s".formatted(VALUES.get(sortBy), direction);
        String sql = ("SELECT p.id FROM %s.properties p JOIN %s.counties c ON c.id = p.county_id WHERE c.state_id = %d"
            + "%s ORDER BY %s OFFSET %d LIMIT %d").formatted(SCHEMA, SCHEMA, stateId, filter, order, page * size, size);
        List<Long> ids = new ArrayList<>();
        try (Connection connection = connect(); Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery(sql)) {
            while (rows.next()) ids.add(rows.getLong(1));
        }
        return ids;
    }

    /** Number of matches of one plain query over the whole state. */
    private static long count(long stateId, String filter) throws Exception {
        String sql = ("SELECT count(*) FROM %s.properties p JOIN %s.counties c ON c.id = p.county_id "
            + "WHERE c.state_id = %d%s").formatted(SCHEMA, SCHEMA, stateId, filter);
        try (Connection connection = connect(); Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery(sql)) {
            rows.next();
            return rows.getLong(1);
        }
    }

    /** Plain SQL filter for {@link #expected}: the property's address matches this condition. */
    private static String address(String condition) {
        return " AND p.id IN (SELECT a.property_id FROM %s.addresses a WHERE %s)".formatted(SCHEMA, condition);
    }

    private static List<Long> ids(PropertySearchResponse response) {
        return response.content().stream().map(PropertySearchItem::id).toList();
    }

    /** The search, with the SQL it sent recorded in {@link RecordedStatements#SQL}. */
    private PropertySearchResponse recorded(PropertySearchRequest request) {
        RecordedStatements.SQL.clear();
        return search.search(request);
    }

    /**
     * The total and exactness of one plain query over the whole state, under the count limit of the requested page:
     * 10,000 or the end of the page when it lies further.
     */
    private static void assertTotal(PropertySearchResponse response, PropertySearchRequest request, long stateId,
            String filter) throws Exception {
        long limit = Math.max(10_000, (long) request.getPage() * request.getSize() + request.getSize());
        long matches = count(stateId, filter);
        assertThat(response.totalElements()).as("total").isEqualTo(Math.min(matches, limit + 1));
        assertThat(response.totalElementsExact()).as("exact").isEqualTo(matches <= limit);
    }

    /**
     * Searches with the single query (a count, then a page unless nothing matches, both over the state's county list)
     * and checks its page and total against one plain query over the whole state.
     */
    private void assertSingleQuery(PropertySearchRequest request, long stateId, String filter) throws Exception {
        PropertySearchResponse response = recorded(request);
        assertThat(RecordedStatements.SQL).as("statements").hasSizeBetween(1, 2)
            .allSatisfy(sql -> assertThat(sql).containsPattern(IN_COUNTIES).doesNotContainPattern(ONE_COUNTY));
        assertThat(ids(response)).isEqualTo(expected(stateId, request.getSortBy(), request.getDirection(), filter,
            request.getPage(), request.getSize()));
        assertTotal(response, request, stateId, filter);
    }

    /** Searches county by county and checks its page and total against one plain query over the whole state. */
    private void assertByCounty(PropertySearchRequest request, long stateId, String filter) throws Exception {
        PropertySearchResponse response = recorded(request);
        assertThat(RecordedStatements.SQL).as("statements")
            .anySatisfy(sql -> assertThat(sql).containsPattern(ONE_COUNTY))
            .noneSatisfy(sql -> assertThat(sql).containsPattern(IN_COUNTIES));
        assertThat(ids(response)).isEqualTo(expected(stateId, request.getSortBy(), request.getDirection(), filter,
            request.getPage(), request.getSize()));
        assertTotal(response, request, stateId, filter);
    }

    @Test
    @DisplayName("A state imported after Florida: pages 0 and 10, both directions, merged from its counties")
    void stateImportedLater() throws Exception {
        for (String direction : List.of("asc", "desc")) {
            for (int page : List.of(0, 10)) {
                PropertySearchResponse response = search.search(state("AZ", "id", direction, page, 20));
                assertThat(ids(response)).as("AZ id %s page %d", direction, page)
                    .hasSize(20).isEqualTo(expected(ARIZONA, "id", direction, "", page, 20));
                assertThat(response.totalElements()).isEqualTo(3000);
                assertThat(response.totalElementsExact()).isTrue();
            }
        }
        assertThat(ids(search.search(state("AZ", "id", "asc", 0, 20)))).startsWith(20_001L, 20_002L, 20_003L);
    }

    @Test
    @DisplayName("Every sort of a whole state, both directions, including the page where values run out")
    void everySort() throws Exception {
        for (String sortBy : VALUES.keySet()) {
            for (String direction : List.of("asc", "desc")) {
                for (int page : List.of(0, 1, 7)) {
                    assertThat(ids(search.search(state("FL", sortBy, direction, page, 20))))
                        .as("FL %s %s page %d", sortBy, direction, page)
                        .isEqualTo(expected(FLORIDA, sortBy, direction, "", page, 20));
                }
                // Arizona's last pages: the properties without the value come last, by ID in the same direction.
                for (int page : List.of(65, 66, 67, 68, 74, 75)) {
                    assertThat(ids(search.search(state("AZ", sortBy, direction, page, 40))))
                        .as("AZ %s %s page %d", sortBy, direction, page)
                        .isEqualTo(expected(ARIZONA, sortBy, direction, "", page, 40));
                }
            }
        }
    }

    @Test
    @DisplayName("A rare filter over a whole state: exact total, page from both counties")
    void rareFilter() throws Exception {
        PropertySearchRequest florida = state("FL", "id", "asc", 0, 20);
        florida.setMinBedrooms(new BigDecimal("20"));
        PropertySearchResponse fl = search.search(florida);
        assertThat(fl.totalElements()).isEqualTo(2);
        assertThat(fl.totalElementsExact()).isTrue();
        assertThat(ids(fl)).containsExactly(7L, 6007L);

        PropertySearchRequest arizona = state("AZ", "bedrooms", "desc", 0, 20);
        arizona.setMinBedrooms(new BigDecimal("20"));
        assertThat(ids(search.search(arizona))).containsExactly(22_222L, 20_011L);
    }

    @Test
    @DisplayName("Totals keep SCRUM-223's rules: counting stops at 10,001 across counties, and follows the page")
    void totals() {
        PropertySearchResponse florida = search.search(state("FL", "id", "asc", 0, 20));
        assertThat(florida.totalElements()).isEqualTo(10_001);
        assertThat(florida.totalElementsExact()).isFalse();
        assertThat(florida.content()).extracting(PropertySearchItem::stateCode).containsOnly("FL");

        PropertySearchResponse lastPage = search.search(state("FL", "id", "asc", 599, 20));
        assertThat(lastPage.totalElements()).isEqualTo(12_000);
        assertThat(lastPage.totalElementsExact()).isTrue();
        assertThat(lastPage.last()).isTrue();
        assertThat(ids(lastPage)).endsWith(12_000L);

        PropertySearchRequest twoBedrooms = state("FL", "id", "asc", 0, 20);
        twoBedrooms.setMinBedrooms(new BigDecimal("2"));
        twoBedrooms.setMaxBedrooms(new BigDecimal("2"));
        PropertySearchResponse narrow = search.search(twoBedrooms);
        assertThat(narrow.totalElements()).isEqualTo(1_600);
        assertThat(narrow.totalElementsExact()).isTrue();
    }

    @Test
    @DisplayName("Counted county by county, the total and its exactness are those of one count over the whole state")
    void countByCountyMatchesOneCount() throws Exception {
        // Each Florida county holds 6,000 properties: the second one takes the first two sums past the limit.
        assertByCounty(state("FL", "id", "asc", 0, 20), FLORIDA, "");
        assertThat(RecordedStatements.SQL).filteredOn(sql -> sql.contains("count(")).hasSize(2);

        PropertySearchRequest anyBathrooms = state("FL", "id", "asc", 0, 20);
        anyBathrooms.setMinBathrooms(BigDecimal.ZERO);
        assertByCounty(anyBathrooms, FLORIDA, " AND p.bathroom_count >= 0");

        PropertySearchRequest fewBathrooms = state("FL", "id", "asc", 0, 20);
        fewBathrooms.setMaxBathrooms(new BigDecimal("2"));
        assertByCounty(fewBathrooms, FLORIDA, " AND p.bathroom_count <= 2");

        assertByCounty(state("AZ", "id", "desc", 0, 20), ARIZONA, "");
    }

    @Test
    @DisplayName("A typed city, ZIP code, address or neighborhood over a whole state keeps the single query")
    void typedPlacesKeepTheSingleQuery() throws Exception {
        PropertySearchRequest city = state("FL", "id", "asc", 3, 20);
        city.setCity(" MIAMI ");
        assertSingleQuery(city, FLORIDA, address("lower(a.city) = 'miami'"));

        PropertySearchRequest cityByBedrooms = state("FL", "bedrooms", "desc", 2, 20);
        cityByBedrooms.setCity("miami");
        assertSingleQuery(cityByBedrooms, FLORIDA, address("lower(a.city) = 'miami'"));

        PropertySearchRequest zip = state("FL", "yearBuilt", "asc", 1, 20);
        zip.setZip("33301");
        assertSingleQuery(zip, FLORIDA, address("a.zip = '33301'"));

        PropertySearchRequest zipElsewhere = state("AZ", "id", "asc", 0, 20);
        zipElsewhere.setZip("33301");
        assertSingleQuery(zipElsewhere, ARIZONA, address("a.zip = '33301'"));

        PropertySearchRequest street = state("FL", "id", "desc", 0, 20);
        street.setAddress("1234 main");
        assertSingleQuery(street, FLORIDA, address("a.address ILIKE '%1234 main%'"));

        PropertySearchRequest neighborhood = state("FL", "lotSize", "asc", 4, 20);
        neighborhood.setNeighborhood("Brickell");
        assertSingleQuery(neighborhood, FLORIDA, " AND lower(p.neighborhood) = 'brickell'");
    }

    @Test
    @DisplayName("A state also picked as a place is searched in their common counties; none in common matches nothing")
    void pickedState() throws Exception {
        PropertySearchRequest both = state("FL", "bathrooms", "desc", 1, 20);
        both.setPlaceType("STATE");
        both.setPlaceId("fl");
        assertByCounty(both, FLORIDA, "");

        PropertySearchRequest placeOnly = state(null, "id", "desc", 10, 20);
        placeOnly.setPlaceType("STATE");
        placeOnly.setPlaceId("AZ");
        assertByCounty(placeOnly, ARIZONA, "");

        PropertySearchRequest apart = state("FL", "id", "asc", 0, 20);
        apart.setPlaceType("STATE");
        apart.setPlaceId("AZ");
        assertSingleQuery(apart, FLORIDA, " AND c.state_id = " + ARIZONA);
    }

    @Test
    @DisplayName("A page starting past the count limit keeps the single query; the capped total's last page is merged")
    void deepPageKeepsTheSingleQuery() throws Exception {
        assertSingleQuery(state("FL", "id", "asc", 501, 20), FLORIDA, "");
        assertSingleQuery(state("FL", "bedrooms", "desc", 101, 100), FLORIDA, "");
        assertSingleQuery(state("FL", "yearBuilt", "asc", 119, 100), FLORIDA, "");

        // The capped total (10,001) offers these as last pages: they start at 10,000 and end past it
        assertByCounty(state("FL", "id", "asc", 500, 20), FLORIDA, "");
        assertByCounty(state("FL", "lotSize", "desc", 100, 100), FLORIDA, "");
        assertByCounty(state("FL", "id", "asc", 499, 20), FLORIDA, "");
    }

    @Test
    @DisplayName("Each county's query reads a V71 index in order: no sort of the county, for every sort value")
    void countyQueriesReadTheIndexes() throws Exception {
        for (String sortBy : VALUES.keySet()) {
            for (String direction : List.of("asc", "desc")) {
                RecordedStatements.SQL.clear();
                search.search(state("AZ", sortBy, direction, 0, 20));
                List<String> countyPages = RecordedStatements.SQL.stream()
                    .filter(sql -> sql.contains("order by") && !sql.contains("count(")).toList();
                assertThat(countyPages).as("%s %s", sortBy, direction).isNotEmpty();
                for (String sql : countyPages) {
                    String plan = genericPlan(sql);
                    assertThat(plan).as("%s %s:%n%s%n%s", sortBy, direction, sql, plan)
                        .contains("idx_properties_county_").doesNotContain("Sort");
                }
            }
        }
    }

    /**
     * The plan PostgreSQL makes for the statement whatever its parameters (EXPLAIN GENERIC_PLAN, PostgreSQL 16+), with
     * sequential scans discouraged because the fixture is small: an index that cannot serve the order still shows.
     */
    private static String genericPlan(String sql) throws Exception {
        StringBuilder numbered = new StringBuilder();
        int parameter = 0;
        for (char c : sql.toCharArray()) {
            if (c == '?') numbered.append('$').append(++parameter);
            else numbered.append(c);
        }
        StringBuilder plan = new StringBuilder();
        // Simple query mode: the driver must not bind the statement's $n placeholders itself.
        try (Connection connection = DriverManager.getConnection(url() + "?preferQueryMode=simple",
                System.getenv("DB_USER"), System.getenv("DB_PASSWORD"));
                Statement statement = connection.createStatement()) {
            statement.execute("SET search_path = " + SCHEMA + ", public");
            statement.execute("SET enable_seqscan = off");
            try (ResultSet rows = statement.executeQuery("EXPLAIN (GENERIC_PLAN) " + numbered)) {
                while (rows.next()) plan.append(rows.getString(1)).append('\n');
            }
        }
        return plan.toString();
    }
}

package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.UUID;
import java.util.stream.LongStream;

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
 * Opt-in check of the limited match count of SCRUM-223 through the real JPA Criteria queries on PostgreSQL + PostGIS:
 * a search counts at most 10,000 matches, or up to the requested page, and says when its total is not exact. A schema
 * of its own on a dedicated local test database whose name ends with _test, dropped afterwards; never the
 * application's database.
 * Fixture: Miami-Dade (FL) holds properties 1 to 10,050, of which 1 to 30 have 4 bedrooms and 1 to 3 a parcel;
 * Maricopa (AZ) holds exactly 10,000, properties 20,001 to 30,000; Wyoming (WY) has no county.
 */
@EnabledIfEnvironmentVariable(named = "ENVIRONMENTAL_TEST_DB_URL", matches = ".+")
@DataJpaTest(showSql = false, properties = {"spring.jpa.hibernate.ddl-auto=none", "spring.flyway.enabled=false",
        "spring.jpa.properties.hibernate.session_factory.statement_inspector="
                + "com.geointelli.ai.property.service.service.impl.RecordedStatements"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({PropertySearchServiceImpl.class, AmenityCoverageServiceImpl.class, JdbcAmenityCoverageReader.class,
    JdbcPlaceSearchReader.class})
class PropertySearchCountDatabaseTest {

    private static final String SCHEMA = "search_count_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final long MIAMI_DADE = 10;
    private static final long MARICOPA = 20;

    @Autowired
    private PropertySearchServiceImpl search;
    @MockBean
    private PropertySearchValidationService validation;
    @MockBean
    private LocationService locationService;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        String url = url();
        try (Connection connection = DriverManager.getConnection(url, System.getenv("DB_USER"),
                System.getenv("DB_PASSWORD")); Statement statement = connection.createStatement()) {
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
        db.execute("INSERT INTO states VALUES (1, 'FL', 'Florida'), (2, 'AZ', 'Arizona'), (3, 'WY', 'Wyoming')");
        db.execute("INSERT INTO counties VALUES (10, 'Miami-Dade', 1, '12086'), (20, 'Maricopa', 2, '04013')");
        db.execute("""
                INSERT INTO properties (id, folio, county_id, bedroom_count)
                SELECT g, 'F' || g, 10, CASE WHEN g <= 30 THEN 4 ELSE 3 END FROM generate_series(1, 10050) g""");
        db.execute("""
                INSERT INTO properties (id, folio, county_id, bedroom_count)
                SELECT g, 'A' || g, 20, 3 FROM generate_series(20001, 30000) g""");
        db.execute("""
                INSERT INTO addresses (id, property_id, address, city, zip)
                SELECT g, g, g || ' OCEAN DR', 'Miami Beach', '33139' FROM generate_series(1, 10050) g""");
        db.execute("""
                INSERT INTO parcels (fid, property_id, geom)
                SELECT g, g, ST_Multi(ST_MakeEnvelope(-80.130 + g * 0.001, 25.780, -80.1295 + g * 0.001, 25.781, 4326))
                FROM generate_series(1, 3) g""");
        db.execute("ANALYZE");
    }

    @BeforeEach
    void states() {
        when(locationService.requireState("FL")).thenReturn(state(1L, "FL", "Florida"));
        when(locationService.requireState("AZ")).thenReturn(state(2L, "AZ", "Arizona"));
        when(locationService.requireState("WY")).thenReturn(state(3L, "WY", "Wyoming"));
    }

    private static StateDTO state(long id, String code, String name) {
        StateDTO state = new StateDTO();
        state.setId(id);
        state.setCode(code);
        state.setName(name);
        return state;
    }

    private static PropertySearchRequest county(long countyId, int page, int size) {
        PropertySearchRequest request = new PropertySearchRequest();
        request.setCountyId(countyId);
        request.setPage(page);
        request.setSize(size);
        return request;
    }

    private static Long[] range(long first, long last) {
        return LongStream.rangeClosed(first, last).boxed().toArray(Long[]::new);
    }

    @Test
    @DisplayName("More than 10,000 matches: counting stops at 10,001, the total says it is not exact, and the page "
            + "and the next one are still there")
    void broadSearch() {
        PropertySearchResponse response = search.search(county(MIAMI_DADE, 0, 20));

        assertThat(response.totalElements()).isEqualTo(10_001);
        assertThat(response.totalElementsExact()).isFalse();
        assertThat(response.totalPages()).isEqualTo(501);
        assertThat(response.first()).isTrue();
        assertThat(response.last()).isFalse();
        assertThat(response.content()).extracting(PropertySearchItem::id).containsExactly(range(1, 20));
        assertThat(response.content().get(0).stateCode()).isEqualTo("FL");
        assertThat(response.content().get(0).city()).isEqualTo("Miami Beach");
    }

    @Test
    @DisplayName("Exactly 10,000 matches, and fewer: the exact total, as before")
    void exactTotals() {
        PropertySearchResponse maricopa = search.search(county(MARICOPA, 0, 20));
        assertThat(maricopa.totalElements()).isEqualTo(10_000);
        assertThat(maricopa.totalElementsExact()).isTrue();
        assertThat(maricopa.totalPages()).isEqualTo(500);

        PropertySearchResponse lastPage = search.search(county(MARICOPA, 499, 20));
        assertThat(lastPage.totalElements()).isEqualTo(10_000);
        assertThat(lastPage.last()).isTrue();
        assertThat(lastPage.content()).extracting(PropertySearchItem::id).containsExactly(range(29_981, 30_000));

        PropertySearchRequest fourBedrooms = county(MIAMI_DADE, 1, 20);
        fourBedrooms.setMinBedrooms(new BigDecimal("4"));
        PropertySearchResponse narrow = search.search(fourBedrooms);
        assertThat(narrow.totalElements()).isEqualTo(30);
        assertThat(narrow.totalElementsExact()).isTrue();
        assertThat(narrow.last()).isTrue();
        assertThat(narrow.content()).extracting(PropertySearchItem::id).containsExactly(range(21, 30));
    }

    @Test
    @DisplayName("Paging past 10,000: the count follows the requested page, and becomes exact once the page reaches "
            + "the end")
    void pagingPastTheLimit() {
        PropertySearchResponse page499 = search.search(county(MIAMI_DADE, 499, 20));
        assertThat(page499.totalElements()).isEqualTo(10_001);
        assertThat(page499.totalElementsExact()).isFalse();
        assertThat(page499.last()).isFalse();
        assertThat(page499.content()).extracting(PropertySearchItem::id).containsExactly(range(9_981, 10_000));

        PropertySearchResponse page500 = search.search(county(MIAMI_DADE, 500, 20));
        assertThat(page500.totalElements()).isEqualTo(10_021);
        assertThat(page500.totalElementsExact()).isFalse();
        assertThat(page500.last()).isFalse();
        assertThat(page500.content()).extracting(PropertySearchItem::id).containsExactly(range(10_001, 10_020));

        PropertySearchResponse page502 = search.search(county(MIAMI_DADE, 502, 20));
        assertThat(page502.totalElements()).isEqualTo(10_050);
        assertThat(page502.totalElementsExact()).isTrue();
        assertThat(page502.last()).isTrue();
        assertThat(page502.content()).extracting(PropertySearchItem::id).containsExactly(range(10_041, 10_050));

        PropertySearchResponse beyond = search.search(county(MIAMI_DADE, 503, 20));
        assertThat(beyond.totalElements()).isEqualTo(10_050);
        assertThat(beyond.totalElementsExact()).isTrue();
        assertThat(beyond.content()).isEmpty();
    }

    @Test
    @DisplayName("A whole state and no filter at all stop counting the same way")
    void stateAndNoFilter() {
        PropertySearchRequest florida = new PropertySearchRequest();
        florida.setState("FL");
        PropertySearchResponse fl = search.search(florida);
        assertThat(fl.totalElements()).isEqualTo(10_001);
        assertThat(fl.totalElementsExact()).isFalse();

        PropertySearchRequest arizona = new PropertySearchRequest();
        arizona.setState("AZ");
        PropertySearchResponse az = search.search(arizona);
        assertThat(az.totalElements()).isEqualTo(10_000);
        assertThat(az.totalElementsExact()).isTrue();
        assertThat(az.content()).extracting(PropertySearchItem::id).containsExactly(range(20_001, 20_020));

        PropertySearchResponse all = search.search(new PropertySearchRequest());
        assertThat(all.totalElements()).isEqualTo(10_001);
        assertThat(all.totalElementsExact()).isFalse();
    }

    @Test
    @DisplayName("A map area (a parcel subquery inside the limited count) is counted exactly")
    void mapArea() {
        PropertySearchRequest area = county(MIAMI_DADE, 0, 20);
        area.setMinLon(new BigDecimal("-80.1300"));
        area.setMaxLon(new BigDecimal("-80.1260"));
        area.setMinLat(new BigDecimal("25.7800"));
        area.setMaxLat(new BigDecimal("25.7810"));

        PropertySearchResponse response = search.search(area);

        assertThat(response.totalElements()).isEqualTo(3);
        assertThat(response.totalElementsExact()).isTrue();
        assertThat(response.content()).extracting(PropertySearchItem::id).containsExactly(1L, 2L, 3L);
    }

    @Test
    @DisplayName("A state is compared with properties.county_id itself (SCRUM-227), in the count and in the page")
    void stateFiltersOnTheCountyColumn() {
        PropertySearchRequest florida = new PropertySearchRequest();
        florida.setState("FL");
        RecordedStatements.SQL.clear();

        search.search(florida);

        // Through the joined states (or counties) row PostgreSQL estimated Florida by its number of counties and
        // read the whole table; on the column itself it uses the column's statistics.
        assertThat(RecordedStatements.SQL).hasSize(2)
            .allSatisfy(sql -> assertThat(sql).containsPattern("\\w+\\.county_id in ?\\("));
    }

    @Test
    @DisplayName("A state without counties matches nothing")
    void stateWithoutCounties() {
        PropertySearchRequest wyoming = new PropertySearchRequest();
        wyoming.setState("WY");

        PropertySearchResponse response = search.search(wyoming);

        assertThat(response.totalElements()).isZero();
        assertThat(response.totalElementsExact()).isTrue();
        assertThat(response.content()).isEmpty();
    }
}

package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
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
import org.springframework.jdbc.core.JdbcTemplate;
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
 * Opt-in check of the property search's place filter of SCRUM-219 through the real JPA Criteria queries on
 * PostgreSQL + PostGIS: the picked outline is bound as a geometry parameter and matched against the parcels' interior
 * points. A schema of its own on a dedicated local test database whose name ends with _test, dropped afterwards; never
 * the application's database. The boundary tables come from migrations V61 to V63.
 * Fixture: ZIP 33139 inside Miami Beach; property 1 inside it, 2 on its edge with most of the parcel inside, 3 on its
 * edge with most of the parcel outside (still in Miami Beach); 4 in Miami and Little Havana; 5 in Broward; 6 without a
 * parcel.
 */
@EnabledIfEnvironmentVariable(named = "ENVIRONMENTAL_TEST_DB_URL", matches = ".+")
@DataJpaTest(showSql = false, properties = {"spring.jpa.hibernate.ddl-auto=none", "spring.flyway.enabled=false"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({PropertySearchServiceImpl.class, AmenityCoverageServiceImpl.class, JdbcAmenityCoverageReader.class,
    JdbcPlaceSearchReader.class})
class PropertySearchPlaceFilterDatabaseTest {

    private static final String SCHEMA = "place_filter_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final Path MIGRATIONS = Path.of("src/main/resources/db/migration");

    @Autowired
    private PropertySearchServiceImpl search;
    @Autowired
    private JdbcTemplate jdbc;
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
                CREATE TABLE addresses (id bigint PRIMARY KEY, property_id bigint, address varchar(255),
                    city varchar(255), zip varchar(255))""");
        db.execute("""
                CREATE TABLE parcels (fid bigint PRIMARY KEY, property_id bigint, folio varchar(255),
                    lot_size float8, geom geometry(MultiPolygon, 4326))""");
        db.execute("CREATE INDEX ON parcels USING GIST (geom)");
        for (String file : List.of("V61__add_place_boundaries.sql", "V62__add_zcta_boundaries.sql",
                "V63__add_neighborhood_boundaries.sql")) {
            db.execute(Files.readString(MIGRATIONS.resolve(file)));
        }
        db.execute("INSERT INTO states VALUES (1, 'FL', 'Florida')");
        db.execute("INSERT INTO counties VALUES (10, 'Miami-Dade', 1, '12086'), (11, 'Broward', 1, '12011')");
        db.execute("""
                INSERT INTO properties (id, folio, county_id, bedroom_count) VALUES
                    (1, 'F1', 10, 3), (2, 'F2', 10, 1), (3, 'F3', 10, 3), (4, 'F4', 10, 3), (5, 'F5', 11, 3),
                    (6, 'F6', 10, 3)""");
        db.execute("""
                INSERT INTO addresses VALUES (1, 1, '1 OCEAN DR', 'Miami Beach', '33139'), (2, 2, '2 OCEAN DR',
                    'Miami Beach', '33139'), (3, 3, '3 OCEAN DR', 'Miami Beach', '33140'), (4, 4, '4 SW 8 ST',
                    'Miami', '33130'), (5, 5, '5 LAS OLAS', 'Fort Lauderdale', '33301'), (6, 6, '6 NW 1 ST', 'Miami',
                    '33128')""");
        db.execute("""
                INSERT INTO parcels (fid, property_id, geom) VALUES
                    (1, 1, ST_Multi(ST_MakeEnvelope(-80.130, 25.780, -80.129, 25.781, 4326))),
                    (2, 2, ST_Multi(ST_MakeEnvelope(-80.121, 25.790, -80.113, 25.791, 4326))),
                    (3, 3, ST_Multi(ST_MakeEnvelope(-80.117, 25.790, -80.109, 25.791, 4326))),
                    (4, 4, ST_Multi(ST_MakeEnvelope(-80.215, 25.765, -80.214, 25.766, 4326))),
                    (5, 5, ST_Multi(ST_MakeEnvelope(-80.200, 26.100, -80.190, 26.110, 4326)))""");
        db.execute("""
                INSERT INTO zcta_boundaries (zcta, state_fips, state_code, county_fips5s, geom, source, source_url,
                    vintage, source_file)
                VALUES ('33139', '12', 'FL', '{12086}',
                    ST_Multi(ST_MakeEnvelope(-80.145, 25.765, -80.115, 25.80, 4326)), 'Census',
                    'https://www2.census.gov/', '2020', 'zcta.csv')""");
        db.execute("""
                INSERT INTO place_boundaries (geoid, state_fips, state_code, name, full_name, place_type, incorporated,
                    county_fips5s, geom, source, source_url, vintage, source_file)
                VALUES ('1245025', '12', 'FL', 'Miami Beach', 'Miami Beach city', 'CITY', true, '{12086}',
                        ST_Multi(ST_MakeEnvelope(-80.15, 25.76, -80.11, 25.87, 4326)), 'Census', 'https://x/', '2024',
                        'florida.csv'),
                       ('1245000', '12', 'FL', 'Miami', 'Miami city', 'CITY', true, '{12086}',
                        ST_Multi(ST_MakeEnvelope(-80.32, 25.71, -80.20, 25.86, 4326)), 'Census', 'https://x/', '2024',
                        'florida.csv')""");
        db.execute("""
                INSERT INTO neighborhood_boundaries (id, source_key, source_feature_id, name, state_fips, state_code,
                    county_fips5s, municipality, municipality_geoid, geom, source, source_url, vintage, source_file)
                VALUES (33, 'miami-city', '33', 'Little Havana', '12', 'FL', '{12086}', 'Miami', '1245000',
                    ST_Multi(ST_MakeEnvelope(-80.24, 25.76, -80.21, 25.78, 4326)), 'City of Miami GIS', 'https://x/',
                    '2024', 'miami.csv')""");
    }

    @BeforeEach
    void florida() {
        StateDTO florida = new StateDTO();
        florida.setId(1L);
        florida.setCode("FL");
        florida.setName("Florida");
        when(locationService.requireState("FL")).thenReturn(florida);
    }

    private static PropertySearchRequest place(String type, String id) {
        PropertySearchRequest request = new PropertySearchRequest();
        request.setPlaceType(type);
        request.setPlaceId(id);
        return request;
    }

    private List<Long> ids(PropertySearchRequest request) {
        PropertySearchResponse response = search.search(request);
        List<Long> ids = response.content().stream().map(PropertySearchItem::id).toList();
        assertThat(response.totalElements()).isEqualTo(ids.size());
        return ids;
    }

    @Test
    @DisplayName("A ZIP area keeps the properties whose parcel's interior point is inside: a parcel on its edge "
            + "belongs to it only when most of it lies inside")
    void zipArea() {
        assertThat(ids(place("ZIP", "33139"))).containsExactly(1L, 2L);
        assertThat(search.findMatchingIds(place("zip", "33139"), 0, 100)).containsExactly(1L, 2L);
    }

    @Test
    @DisplayName("A city and a neighborhood by their outline; a property without a parcel never matches an outline")
    void cityAndNeighborhood() {
        assertThat(ids(place("CITY", "1245025"))).containsExactly(1L, 2L, 3L);
        assertThat(ids(place("CITY", "1245000"))).containsExactly(4L);
        assertThat(ids(place("NEIGHBORHOOD", "33"))).containsExactly(4L);
    }

    @Test
    @DisplayName("A county and a state by the property's county, without parcels")
    void countyAndState() {
        assertThat(ids(place("COUNTY", "12086"))).containsExactly(1L, 2L, 3L, 4L, 6L);
        assertThat(ids(place("STATE", "fl"))).containsExactly(1L, 2L, 3L, 4L, 5L, 6L);
    }

    @Test
    @DisplayName("Combined with the other filters, paged; without a place nothing changes")
    void withOtherFilters() {
        PropertySearchRequest request = place("CITY", "1245025");
        request.setMinBedrooms(new BigDecimal("2"));
        assertThat(ids(request)).containsExactly(1L, 3L);

        request.setSize(1);
        request.setPage(1);
        PropertySearchResponse second = search.search(request);
        assertThat(second.totalElements()).isEqualTo(2);
        assertThat(second.content()).extracting(PropertySearchItem::id).containsExactly(3L);

        assertThat(ids(new PropertySearchRequest())).containsExactly(1L, 2L, 3L, 4L, 5L, 6L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM parcels", Integer.class)).isEqualTo(5);
    }
}

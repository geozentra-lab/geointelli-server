package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;

import com.geointelli.ai.property.service.entity.County;
import com.geointelli.ai.property.service.exception.AmbiguousFolioException;
import com.geointelli.ai.property.service.exception.ImportRowRejectedException;
import com.geointelli.ai.property.service.mapper.ParcelMapper;
import com.geointelli.ai.property.service.repository.CountySubdivisionRepository;
import com.geointelli.ai.property.service.repository.FolioTown;
import com.geointelli.ai.property.service.repository.ParcelRepository;
import com.geointelli.ai.property.service.repository.PropertyImportMappingRepository;
import com.geointelli.ai.property.service.repository.PropertyRepository;
import com.geointelli.ai.property.service.service.CountyService;
import com.geointelli.ai.property.service.service.LocationService;
import com.geointelli.ai.property.service.service.PropertyImageService;

import jakarta.persistence.EntityManager;

/**
 * Opt-in check of SCRUM-226 on PostgreSQL with the real migrations V68 and V69 (SCRUM-224): two Connecticut towns of
 * one planning region with the same parcel number, each found by its town, a 409 without the town, Florida unchanged,
 * and the import storing each property with its town. A schema of its own on a dedicated local test database whose
 * name ends with _test, dropped afterwards; never the application's database. PostgreSQL 15 or later (V69 uses NULLS
 * NOT DISTINCT) with PostGIS in {@code public} (the parcels' geometry column).
 * <p>
 * Fixture: the Capitol region (county 8) with the towns Hartford (42) and West Hartford (43), and Bristol (44), a
 * borough inside Hartford (a place, not a town). Folio 100-1 exists in Hartford (property 1) and West Hartford (2);
 * 200-5 only in Hartford (3). Miami-Dade (county 1, no towns): 30-1234 (property 4) with two parcels.
 */
@EnabledIfEnvironmentVariable(named = "ENVIRONMENTAL_TEST_DB_URL", matches = ".+")
@DataJpaTest(showSql = false, properties = {"spring.jpa.hibernate.ddl-auto=none", "spring.flyway.enabled=false"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
class TownFolioDatabaseTest {

    private static final String SCHEMA = "town_folio_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final Path MIGRATIONS = Path.of("src/main/resources/db/migration");
    private static final long REGION = 8L;
    private static final long MIAMI_DADE = 1L;
    private static final long HARTFORD = 42L;
    private static final long WEST_HARTFORD = 43L;

    @Autowired
    private PropertyRepository properties;
    @Autowired
    private ParcelRepository parcels;
    @Autowired
    private CountySubdivisionRepository towns;
    @Autowired
    private PropertyImportMappingRepository mappings;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbc;

    private ParcelServiceImpl parcelService;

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

    private static String url() {
        String url = System.getenv("ENVIRONMENTAL_TEST_DB_URL");
        if (!url.matches("jdbc:postgresql://(localhost|127\\.0\\.0\\.1):[0-9]+/[A-Za-z0-9_]+_test")) {
            throw new IllegalStateException("Only a dedicated local database whose name ends with _test is allowed");
        }
        return url;
    }

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(url(), System.getenv("DB_USER"), System.getenv("DB_PASSWORD"));
    }

    /** The tables as they were before V68, then V68 and V69 as they are applied on RDS, then the rows. */
    private static void fixture(Statement db) throws Exception {
        String audit = "created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP, "
                + "updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP";
        db.execute("CREATE TABLE states (id bigint PRIMARY KEY, code varchar(2) NOT NULL, name varchar(100) NOT NULL, "
                + audit + ")");
        db.execute("CREATE TABLE counties (id bigint PRIMARY KEY, name varchar(100) NOT NULL, "
                + "state_id bigint NOT NULL REFERENCES states(id), fips_code char(5), " + audit + ")");
        db.execute("""
                CREATE TABLE properties (id bigint PRIMARY KEY, folio varchar(255), county_id bigint REFERENCES counties(id),
                    parent_folio varchar(255), bathroom_count numeric, bedroom_count numeric, half_bathroom_count float8,
                    building_actual_area numeric, building_base_area numeric, building_effective_area numeric,
                    building_gross_area numeric, building_heated_area numeric, dor_code varchar(255),
                    dor_description varchar(255), neighborhood varchar(255), neighborhood_description varchar(255),
                    lot_size float8, floor_count numeric, unit_count integer, year_built varchar(255),
                    municipality varchar(255), subdivision varchar(255), primary_zone varchar(255),
                    primary_zone_description varchar(255), status varchar(255), show_current_values_flag varchar(255),
                    message varchar(255), parent_property_id bigint REFERENCES properties(id),
                    """ + audit + """
                    , CONSTRAINT uq_properties_county_folio UNIQUE (county_id, folio))""");
        // read with every property (one-to-one)
        db.execute("""
                CREATE TABLE addresses (id bigint PRIMARY KEY, property_id bigint REFERENCES properties(id),
                    address varchar(255), building_number integer NOT NULL DEFAULT 0, city varchar(255),
                    house_number_suffix varchar(255), message varchar(255), street_name varchar(255),
                    street_number integer NOT NULL DEFAULT 0, street_prefix varchar(255), street_suffix varchar(255),
                    street_suffix_direction varchar(255), unit varchar(255), zip varchar(255),
                    """ + audit + ")");
        // Hibernate's default generator for Property; starts above the fixture ids.
        db.execute("CREATE SEQUENCE properties_seq START WITH 1000 INCREMENT BY 50");
        db.execute("CREATE TABLE parcels (fid bigint PRIMARY KEY, property_id bigint REFERENCES properties(id), "
                + "folio varchar(255), lot_size float8, geom geometry(MultiPolygon, 4326), " + audit + ")");
        db.execute("""
                CREATE TABLE property_import_mapping (id bigserial PRIMARY KEY, source_county varchar(255) NOT NULL,
                    source_state varchar(255) NOT NULL, source_property_id bigint NOT NULL,
                    geozentra_property_id bigint NOT NULL REFERENCES properties(id),
                    """ + audit + """
                    , CONSTRAINT uq_property_import_mapping UNIQUE (source_county, source_state, source_property_id))""");
        for (String file : List.of("V68__add_county_subdivisions.sql", "V69__scope_property_folio_by_subdivision.sql")) {
            // One statement at a time and outside a transaction, as psql runs them (V69 creates its index
            // CONCURRENTLY). The comments hold semicolons, so they go first.
            String sql = Files.readString(MIGRATIONS.resolve(file)).replaceAll("(?m)^\\s*--.*$", "");
            for (String statement : sql.split(";")) {
                if (!statement.isBlank()) db.execute(statement);
            }
        }
        db.execute("INSERT INTO states (id, code, name) VALUES (9, 'CT', 'Connecticut'), (12, 'FL', 'Florida')");
        db.execute("INSERT INTO counties (id, name, state_id, fips_code) VALUES "
                + "(8, 'Capitol Planning Region', 9, '09110'), (1, 'Miami-Dade', 12, '12086')");
        db.execute("""
                INSERT INTO county_subdivisions (id, county_id, parent_subdivision_id, geoid, name, type) VALUES
                    (42, 8, NULL, '0911037070', 'Hartford', 'TOWN'),
                    (43, 8, NULL, '0911082660', 'West Hartford', 'TOWN'),
                    (44, 8, 42, '0908000', 'Bristol', 'BOROUGH')""");
        db.execute("""
                INSERT INTO properties (id, folio, county_id, subdivision_id) VALUES
                    (1, '100-1', 8, 42), (2, '100-1', 8, 43), (3, '200-5', 8, 42), (4, '30-1234', 1, NULL)""");
        db.execute("INSERT INTO parcels (fid, property_id, folio) VALUES "
                + "(1, 1, '100-1'), (2, 2, '100-1'), (3, 4, '30-1234'), (4, 4, '30-1234')");
    }

    @BeforeEach
    void services() {
        parcelService = new ParcelServiceImpl(parcels, mock(ParcelMapper.class), mock(LocationService.class));
    }

    @Test
    @DisplayName("V69: the same folio in two towns of a region is allowed, twice in one town or in Florida it is not")
    void uniqueRulePerTown() throws Exception {
        try (Connection connection = connect(); Statement db = connection.createStatement()) {
            db.execute("SET search_path = " + SCHEMA + ", public");
            db.execute("INSERT INTO properties (id, folio, county_id, subdivision_id) VALUES (7, '200-5', 8, 43)");
            db.execute("DELETE FROM properties WHERE id = 7");
            // the constraint name the CSV import recognises as DUPLICATE_FOLIO
            assertThatThrownBy(() -> db.execute(
                    "INSERT INTO properties (id, folio, county_id, subdivision_id) VALUES (5, '100-1', 8, 42)"))
                    .hasMessageContaining("uq_properties_county_folio");
            assertThatThrownBy(() -> db.execute(
                    "INSERT INTO properties (id, folio, county_id) VALUES (6, '30-1234', 1)"))
                    .hasMessageContaining("uq_properties_county_folio");
        }
    }

    @Test
    @DisplayName("Towns of a county: only towns, by Census code or by name without case; boroughs are left out")
    void townsOfTheRegion() {
        assertThat(towns.hasTowns(REGION)).isTrue();
        assertThat(towns.hasTowns(MIAMI_DADE)).isFalse();
        assertThat(towns.findTownByGeoid(REGION, "0911082660")).get()
                .satisfies(town -> assertThat(town.getId()).isEqualTo(WEST_HARTFORD));
        assertThat(towns.findTownByGeoid(MIAMI_DADE, "0911082660")).isEmpty();
        assertThat(towns.findTownsByName(REGION, "west HARTFORD")).extracting("id").containsExactly(WEST_HARTFORD);
        assertThat(towns.findTownsByName(REGION, "Bristol")).isEmpty();
        assertThat(towns.findTownByGeoid(REGION, "0908000")).isEmpty();
    }

    @Test
    @DisplayName("Property lookups: by town the right property; without it both towns are found and named")
    void propertyLookups() {
        assertThat(properties.findByFolioAndCounty_IdAndCountySubdivision_Id("100-1", REGION, HARTFORD))
                .get().satisfies(property -> assertThat(property.getId()).isEqualTo(1L));
        assertThat(properties.findByFolioAndCounty_IdAndCountySubdivision_Id("100-1", REGION, WEST_HARTFORD))
                .get().satisfies(property -> assertThat(property.getId()).isEqualTo(2L));
        assertThat(properties.findByFolioAndCounty_IdAndCountySubdivision_Id("200-5", REGION, WEST_HARTFORD)).isEmpty();

        assertThat(properties.findAllByFolioAndCounty_Id("100-1", REGION)).hasSize(2);
        assertThat(properties.findTownsOfFolio("100-1", REGION)).containsExactly(
                new FolioTown(HARTFORD, "Hartford"), new FolioTown(WEST_HARTFORD, "West Hartford"));
        assertThat(properties.findAllByFolioAndCounty_Id("200-5", REGION)).extracting("id").containsExactly(3L);
    }

    @Test
    @DisplayName("Florida: one property per folio as before, no town")
    void floridaUnchanged() {
        assertThat(properties.findAllByFolioAndCounty_Id("30-1234", MIAMI_DADE)).extracting("id").containsExactly(4L);
        assertThat(properties.findByFolioAndCounty_Id("30-1234", MIAMI_DADE)).isPresent();
        assertThat(properties.findTownsOfFolio("30-1234", MIAMI_DADE)).containsExactly(new FolioTown(null, null));
        assertThat(parcels.findTownsOfFolio("30-1234", MIAMI_DADE)).containsExactly(new FolioTown(null, null));
        // two parcels of one property: no town to choose, returned as before
        assertThat(parcelService.getByFolio("30-1234", MIAMI_DADE, null)).hasSize(2);
    }

    @Test
    @DisplayName("Parcel lookups: by town only that town's parcels; without it a 409 naming both towns")
    void parcelLookups() {
        assertThat(parcels.findByFolioAndProperty_County_IdAndProperty_CountySubdivision_Id("100-1", REGION, HARTFORD))
                .extracting("id").containsExactly(1L);
        assertThat(parcelService.getByFolio("100-1", REGION, WEST_HARTFORD)).hasSize(1);
        assertThat(parcels.findTownsOfFolio("100-1", REGION)).containsExactly(
                new FolioTown(HARTFORD, "Hartford"), new FolioTown(WEST_HARTFORD, "West Hartford"));
        assertThatThrownBy(() -> parcelService.getByFolio("100-1", REGION, null))
                .isInstanceOf(AmbiguousFolioException.class)
                .hasMessageContaining("Hartford (subdivisionId 42), West Hartford (subdivisionId 43)");
    }

    @Test
    @DisplayName("Import: the same folio in two towns is stored twice, each with its town; a row without town is "
            + "left out; Florida ignores the town columns")
    void importStoresTheTown() throws Exception {
        County region = entityManager.find(County.class, REGION);
        County miamiDade = entityManager.find(County.class, MIAMI_DADE);
        CountyService counties = mock(CountyService.class);
        when(counties.resolve("Capitol Planning Region", "CT")).thenReturn(region);
        when(counties.resolve("Miami-Dade", "FL")).thenReturn(miamiDade);
        CsvImportServiceImpl imports = new CsvImportServiceImpl(mappings, entityManager, transactionManager, counties,
                mock(PropertyImageService.class), towns);

        Consumer<CSVRecord> connecticut = imports.propertyRowImporter("Capitol Planning Region", "CT");
        connecticut.accept(row(Map.of("id", "501", "folio", "900-1", "town_geoid", "0911037070")));
        connecticut.accept(row(Map.of("id", "502", "folio", "900-1", "town", "west hartford")));
        CSVRecord withoutTown = row(Map.of("id", "503", "folio", "900-2"));
        assertThatThrownBy(() -> connecticut.accept(withoutTown))
                .isInstanceOfSatisfying(ImportRowRejectedException.class,
                        rejection -> assertThat(rejection.getReason()).isEqualTo("TOWN_REQUIRED"));
        imports.propertyRowImporter("Miami-Dade", "FL")
                .accept(row(Map.of("id", "601", "folio", "40-5678", "town", "Nowhere")));
        entityManager.flush();

        List<Map<String, Object>> stored = jdbc.queryForList("""
                SELECT p.folio, p.county_id, p.subdivision_id, m.source_property_id
                FROM properties p JOIN property_import_mapping m ON m.geozentra_property_id = p.id
                ORDER BY m.source_property_id""");
        assertThat(stored).extracting(row -> row.get("folio") + " " + row.get("county_id") + " "
                        + row.get("subdivision_id") + " " + row.get("source_property_id"))
                .containsExactly("900-1 8 42 501", "900-1 8 43 502", "40-5678 1 null 601");
        assertThat(properties.findAllByFolioAndCounty_Id("900-2", REGION)).isEmpty();
    }

    /** The columns properties.csv always has, then the two town columns. */
    private static final List<String> COLUMNS = List.of("id", "bathroom_count", "bedroom_count",
            "building_actual_area", "building_base_area", "building_effective_area", "building_gross_area",
            "building_heated_area", "dor_code", "dor_description", "floor_count", "folio", "half_bathroom_count",
            "lot_size", "message", "municipality", "neighborhood", "neighborhood_description", "parent_folio",
            "primary_zone", "primary_zone_description", "show_current_values_flag", "status", "subdivision",
            "unit_count", "year_built", "town_geoid", "town");

    /** A properties.csv row with only these values; the other columns are empty. */
    private static CSVRecord row(Map<String, String> values) throws Exception {
        String line = String.join(",", COLUMNS.stream().map(column -> values.getOrDefault(column, "")).toList());
        return CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).get()
                .parse(new StringReader(String.join(",", COLUMNS) + "\n" + line + "\n")).getRecords().get(0);
    }
}

package com.geointelli.ai.property.service.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.geointelli.ai.property.service.enums.IngestionDataset;
import com.geointelli.ai.property.service.service.ReferenceDataImportService.InvalidReferenceRowException;
import com.geointelli.ai.property.service.service.ReferenceDataImportService.LoadRequest;
import com.geointelli.ai.property.service.service.ReferenceDataImportService.LoadResult;

/**
 * Opt-in checks of migration V76 and the map overlay loads on a real PostgreSQL + PostGIS database (H2 has no
 * PostGIS). Same rules as ReferenceDataImportDatabaseTest: a schema of its own on a dedicated local test database
 * whose name ends with _test, dropped afterwards; never the application's database. The tables come from the real
 * migrations V42, V61 and V76; properties and parcels are reduced to the columns the permit load reads.
 */
@EnabledIfEnvironmentVariable(named = "ENVIRONMENTAL_TEST_DB_URL", matches = ".+")
class MapOverlayReferenceDataDatabaseTest {

    private static final String SCHEMA = "map_overlay_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final LocalDate DOWNLOADED = LocalDate.of(2026, 12, 25);
    private static final String FLORIDA = "12";

    private static PGSimpleDataSource dataSource;
    private static JdbcTemplate jdbc;
    private static TransactionTemplate transaction;
    private static ReferenceDataImportServiceImpl importer;

    @TempDir
    Path temp;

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
        try (Connection connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + SCHEMA);
        }
        // PostGIS lives in public.
        dataSource.setCurrentSchema(SCHEMA + ",public");
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE TABLE states (id bigint PRIMARY KEY, code varchar(2) NOT NULL, "
            + "name varchar(100) NOT NULL)");
        jdbc.execute("CREATE TABLE counties (id bigint PRIMARY KEY, state_id bigint NOT NULL REFERENCES states(id), "
            + "name varchar(100) NOT NULL)");
        jdbc.execute("INSERT INTO states VALUES (1, 'FL', 'Florida')");
        jdbc.execute("INSERT INTO counties VALUES (1, 1, 'Miami-Dade'), (2, 1, 'Broward'), (3, 1, 'Monroe')");
        jdbc.execute("CREATE TABLE properties (id bigint PRIMARY KEY, county_id bigint REFERENCES counties(id), "
            + "folio varchar(30) NOT NULL)");
        jdbc.execute("CREATE TABLE parcels (fid bigint PRIMARY KEY, property_id bigint REFERENCES properties(id), "
            + "geom geometry(MultiPolygon, 4326))");
        for (String migration : List.of("V42__add_environmental_reference_data.sql", "V61__add_place_boundaries.sql",
                "V76__add_map_overlay_reference_data.sql")) {
            jdbc.execute(Files.readString(Path.of("src/main/resources/db/migration", migration)));
        }
        // One Census place (Miami) for the crime and permit rows to link to.
        jdbc.execute("INSERT INTO place_boundaries (geoid, state_fips, state_code, name, full_name, place_type, "
            + "incorporated, county_fips5s, geom, source, source_url, vintage, source_file) VALUES ('1245000', '12', "
            + "'FL', 'Miami', 'Miami city', 'CITY', true, ARRAY['12086'], "
            + "ST_Multi(ST_MakeEnvelope(-80.32, 25.70, -80.13, 25.86, 4326)), 'test', 'test', '2024', 'test')");
        // Two Miami-Dade properties: one with a parcel, one without; and one Broward property with the same folio
        // as a Miami-Dade permit, which must not be linked.
        jdbc.execute("INSERT INTO properties VALUES (10, 1, '3050320100320'), (11, 1, '3059050230360'), "
            + "(12, 2, '0142000000000')");
        jdbc.execute("INSERT INTO parcels VALUES (100, 10, ST_Multi(ST_MakeEnvelope(-80.45, 25.60, -80.4498, 25.6002, "
            + "4326)))");
        transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        importer = new ReferenceDataImportServiceImpl(dataSource, new ObjectMapper());
    }

    @AfterAll
    static void cleanup() {
        // SCHEMA is generated here, never supplied by a caller; the database URL is checked above.
        if (jdbc != null) jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    private Path csv(String name, String... lines) {
        try {
            return Files.writeString(temp.resolve(name), String.join("\n", lines) + "\n");
        } catch (IOException unwritable) {
            throw new UncheckedIOException(unwritable);
        }
    }

    private static LoadResult load(IngestionDataset dataset, Path file) {
        return transaction.execute(status -> {
            try {
                return importer.load(new LoadRequest(dataset, file, file.getFileName().toString(), FLORIDA, DOWNLOADED,
                    null));
            } catch (IOException unreadable) {
                throw new UncheckedIOException(unreadable);
            }
        });
    }

    private static final String PLACES_HEADER = "geoid,state_fips,state_code,name,full_name,place_type,county_fips5s,"
        + "land_area_m2,water_area_m2,source_url,vintage,geom_wkt";
    private static final String MIAMI_PLACE = "1245000,12,FL,Miami,Miami city,CITY,12086,92000000,25000000,"
        + "https://www2.census.gov/geo/tiger/GENZ2024/shp,2024,"
        + "\"POLYGON((-80.32 25.70, -80.13 25.70, -80.13 25.86, -80.32 25.86, -80.32 25.70))\"";
    private static final String PERMITS_HEADER = "geography_level,geography_key,state_fips,county_fips5,place_geoid,"
        + "name,period_month,buildings_1_unit,units_1_unit,value_1_unit,buildings_2_units,units_2_units,value_2_units,"
        + "buildings_3_4_units,units_3_4_units,value_3_4_units,buildings_5_plus_units,units_5_plus_units,"
        + "value_5_plus_units,imputed,source_file";

    private static final String CRIME_HEADER = "place_geoid,state_code,data_year,agency_ori,agency_name,population,"
        + "months_reported,incident_count,person_offense_count,property_offense_count,society_offense_count,source_url";

    @Test
    @DisplayName("Crime per city: the rate per 1,000 residents is computed, a year is replaced, an unknown place is "
        + "refused")
    void crime() {
        load(IngestionDataset.PLACE_CRIME_RATES, csv("florida_2024.csv", CRIME_HEADER,
            "1245000,FL,2024,FL0130600,Miami,490000,12,20000,5000,14000,2000,https://cde.ucr.cjis.gov/#/x"));
        LoadResult result = load(IngestionDataset.PLACE_CRIME_RATES, csv("florida_2025.csv", CRIME_HEADER,
            "1245000,FL,2025,FL0130600,Miami,498000,12,21140,5000,15000,2500,https://cde.ucr.cjis.gov/#/x"));
        assertEquals(1, result.rowsLoaded());
        assertEquals(new java.math.BigDecimal("42.45"), jdbc.queryForObject(
            "SELECT incidents_per_1000 FROM place_crime_rates WHERE data_year = 2025", java.math.BigDecimal.class));

        // Reloading 2025 replaces 2025 only.
        load(IngestionDataset.PLACE_CRIME_RATES, csv("florida_2025b.csv", CRIME_HEADER,
            "1245000,FL,2025,FL0130600,Miami,498000,12,21000,5000,15000,2500,https://cde.ucr.cjis.gov/#/x"));
        assertEquals(List.of(2024, 2025), jdbc.queryForList(
            "SELECT data_year FROM place_crime_rates ORDER BY 1", Integer.class));
        assertEquals("florida_2025b.csv", jdbc.queryForObject(
            "SELECT source_file FROM place_crime_rates WHERE data_year = 2025", String.class));

        InvalidReferenceRowException unknown = assertThrows(InvalidReferenceRowException.class, () ->
            load(IngestionDataset.PLACE_CRIME_RATES, csv("florida_bad.csv", CRIME_HEADER,
                "1299999,FL,2025,FL0999900,Nowhere,1000,12,1,1,0,0,https://cde.ucr.cjis.gov/#/x")));
        assertTrue(unknown.getMessage().contains("1299999 is not in place_boundaries"), unknown.getMessage());
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM place_crime_rates", Integer.class),
            "a refused file changes nothing");
    }

    @Test
    @DisplayName("Building permits: county and place files of the same months replace only their own rows; totals are "
        + "generated")
    void buildingPermits() {
        String header = "geography_level,geography_key,state_fips,county_fips5,place_geoid,name,period_month,"
            + "buildings_1_unit,units_1_unit,value_1_unit,buildings_2_units,units_2_units,value_2_units,"
            + "buildings_3_4_units,units_3_4_units,value_3_4_units,buildings_5_plus_units,units_5_plus_units,"
            + "value_5_plus_units,imputed,source_file";
        load(IngestionDataset.BUILDING_PERMITS, csv("florida_county_month.csv", header,
            "COUNTY,12086,12,12086,,Miami-Dade County,2025-01-01,57,57,20000000,0,0,0,0,0,0,2,185,23593507,false,"
                + "co2501c.txt",
            "COUNTY,12086,12,12086,,Miami-Dade County,2025-02-01,40,40,15000000,1,2,500000,0,0,0,0,0,0,true,"
                + "co2502c.txt"));
        load(IngestionDataset.BUILDING_PERMITS, csv("florida_place_month.csv", header,
            "PLACE,126789,12,12086,1245000,Miami,2025-01-01,3,3,1000000,0,0,0,0,0,0,1,120,15000000,false,so2501c.txt",
            "PLACE,126790,12,12086,,Unincorporated Miami-Dade,2025-01-01,54,54,19000000,0,0,0,0,0,0,1,65,8593507,false,"
                + "so2501c.txt"));
        Map<String, Object> january = jdbc.queryForMap("SELECT units_total, value_total, source_file "
            + "FROM building_permit_counts WHERE geography_level = 'COUNTY' AND period_month = DATE '2025-01-01'");
        assertEquals(242, ((Number) january.get("units_total")).intValue());
        assertEquals(43_593_507L, ((Number) january.get("value_total")).longValue());
        assertEquals("co2501c.txt", january.get("source_file"), "the Census file of the row is kept");

        // Reloading January of the county file leaves February and the places alone.
        load(IngestionDataset.BUILDING_PERMITS, csv("florida_county_month.csv", header,
            "COUNTY,12086,12,12086,,Miami-Dade County,2025-01-01,58,58,20500000,0,0,0,0,0,0,2,185,23593507,false,"
                + "co2501c.txt"));
        assertEquals(4, jdbc.queryForObject("SELECT count(*) FROM building_permit_counts", Integer.class));
        assertEquals(58, jdbc.queryForObject("SELECT units_1_unit FROM building_permit_counts "
            + "WHERE geography_level = 'COUNTY' AND period_month = DATE '2025-01-01'", Integer.class));
    }

    @Test
    @DisplayName("A places reload that drops a city removes the city's crime rows and unlinks its building permit rows")
    void placesReloadThatDropsACity() {
        jdbc.execute("INSERT INTO place_boundaries (geoid, state_fips, state_code, name, full_name, place_type, "
            + "incorporated, county_fips5s, geom, source, source_url, vintage, source_file) VALUES ('1230000', '12', "
            + "'FL', 'Hialeah', 'Hialeah city', 'CITY', true, ARRAY['12086'], "
            + "ST_Multi(ST_MakeEnvelope(-80.33, 25.84, -80.25, 25.89, 4326)), 'test', 'test', '2024', 'test')");
        try {
            load(IngestionDataset.PLACE_CRIME_RATES, csv("florida_2023.csv", CRIME_HEADER,
                "1230000,FL,2023,FL0130500,Hialeah,220000,12,5000,1000,3500,500,https://cde.ucr.cjis.gov/#/x"));
            load(IngestionDataset.BUILDING_PERMITS, csv("florida_place_2306.csv", PERMITS_HEADER,
                "PLACE,126500,12,12086,1230000,Hialeah,2023-06-01,2,2,600000,0,0,0,0,0,0,0,0,0,false,so2306c.txt"));

            // The new places file no longer has Hialeah.
            LoadResult places = load(IngestionDataset.PLACES, csv("places_12.csv", PLACES_HEADER, MIAMI_PLACE));
            assertEquals(1, places.rowsRead());
            assertEquals(List.of("1245000"), jdbc.queryForList("SELECT geoid FROM place_boundaries", String.class));
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM place_crime_rates WHERE place_geoid = '1230000'",
                Integer.class), "the city's crime rows go with it");
            Map<String, Object> permit = jdbc.queryForMap("SELECT place_geoid, units_total FROM building_permit_counts "
                + "WHERE geography_key = '126500'");
            assertNull(permit.get("place_geoid"), "unlinked, like an unincorporated area");
            assertEquals(2, ((Number) permit.get("units_total")).intValue(), "the survey figures stay");
        } finally {
            jdbc.update("DELETE FROM building_permit_counts WHERE geography_key = '126500'");
            jdbc.update("DELETE FROM place_crime_rates WHERE agency_ori = 'FL0130500'");
            jdbc.update("DELETE FROM place_boundaries WHERE geoid = '1230000'");
        }
    }

    @Test
    @DisplayName("Development permits: linked to the property of their folio in their county and placed on its parcel")
    void developmentPermits() {
        String header = "source_key,permit_number,county_fips5,folio,issued_on,applied_on,permit_type,application_type,"
            + "is_new_construction,residential_commercial,proposed_use_code,proposed_use,work_description,"
            + "estimated_value,square_feet,units,floors,address,city,completed_on,source_url";
        LoadResult result = load(IngestionDataset.DEVELOPMENT_PERMITS, csv("miami_dade_permits.csv", header,
            "MIAMI_DADE_COUNTY,2020020472,12086,3050320100320,2020-01-03,2020-01-03,PLUM,NEW,true,R,320,DUPLEX,"
                + "\"NEW DUPLEX, 2 STORIES\",300000,3670,2,2,10385 SW 173 TER,MIAMI,,"
                + "https://gis-mdc.opendata.arcgis.com/x",
            "MIAMI_DADE_COUNTY,2021000001,12086,3059050230360,2021-05-01,,BLDG,NEW,true,C,600,HOSPITAL,,25000000,,,,,,"
                + "2023-06-30,https://gis-mdc.opendata.arcgis.com/x",
            "MIAMI_DADE_COUNTY,2022000002,12086,0142000000000,2022-02-02,,BLDG,NEW,true,R,110,SINGLE FAMILY,,,,,,,,,"
                + "https://gis-mdc.opendata.arcgis.com/x"));
        assertEquals(3, result.rowsLoaded());
        assertEquals(2, result.rowsWithoutGeometry(), "only the permit whose property has a parcel is on the map");

        Map<String, Object> placed = jdbc.queryForMap("SELECT property_id, ST_Intersects(geom, "
            + "(SELECT geom FROM parcels WHERE fid = 100)) AS on_parcel, work_description FROM development_permits "
            + "WHERE permit_number = '2020020472'");
        assertEquals(10L, ((Number) placed.get("property_id")).longValue());
        assertEquals(true, placed.get("on_parcel"));
        assertEquals("NEW DUPLEX, 2 STORIES", placed.get("work_description"));
        assertEquals(11L, jdbc.queryForObject("SELECT property_id FROM development_permits "
            + "WHERE permit_number = '2021000001'", Long.class), "linked even without a parcel");
        assertNull(jdbc.queryForObject("SELECT property_id FROM development_permits WHERE permit_number = '2022000002'",
            Long.class), "a folio of another county is not linked");

        // The same permit twice in one file is refused before anything is written.
        InvalidReferenceRowException duplicate = assertThrows(InvalidReferenceRowException.class, () ->
            load(IngestionDataset.DEVELOPMENT_PERMITS, csv("twice.csv", header,
                "MIAMI_DADE_COUNTY,1,12086,,2020-01-03,,,NEW,true,R,,,,,,,,,,,https://x",
                "MIAMI_DADE_COUNTY,1,12086,,2020-01-04,,,NEW,true,R,,,,,,,,,,,https://x")));
        assertTrue(duplicate.getMessage().contains("MIAMI_DADE_COUNTY 1 appears more than once"),
            duplicate.getMessage());
        assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM development_permits", Integer.class));
    }

    @Test
    @DisplayName("Transit: stops become points and routes multi-lines; reloading a source replaces only that source")
    void transit() {
        String stops = "source_key,mode,source_stop_id,name,county_fips5,municipality,zip,is_active,"
            + "wheelchair_accessible,shelters,benches,longitude,latitude,source_url";
        load(IngestionDataset.TRANSIT_STOPS, csv("other_stops.csv", stops,
            "BROWARD_COUNTY_TRANSIT,BUS,1,Broward Blvd @ US 1,12011,,,true,,,,-80.14,26.12,https://x"));
        load(IngestionDataset.TRANSIT_STOPS, csv("transit_stops.csv", stops,
            "MIAMI_DADE_DTPW,BUS,1119,SW 13 ST @ BRICKELL AV,12086,,,true,true,1,0,-80.193520,25.761680,https://x",
            "MIAMI_DADE_DTPW,BUS,1119-2,SE 13 ST @ BRICKELL AV,12086,,,true,,,,-80.192450,25.761740,https://x",
            "MIAMI_DADE_DTPW,METRORAIL,BRICKELL,Brickell,12086,,,true,,,,-80.195260,25.762660,https://x",
            "MIAMI_DADE_DTPW,BUS,500,Overseas Hwy @ MM 99,12087,,,false,,,,-80.43,25.14,https://x"));
        load(IngestionDataset.TRANSIT_STOPS, csv("transit_stops.csv", stops,
            "MIAMI_DADE_DTPW,BUS,1119,SW 13 ST @ BRICKELL AV,12086,,,true,true,1,0,-80.193520,25.761680,https://x"));
        assertEquals(List.of("BROWARD_COUNTY_TRANSIT", "MIAMI_DADE_DTPW"), jdbc.queryForList(
            "SELECT source_key FROM transit_stops ORDER BY 1", String.class));

        String routes = "source_key,mode,source_route_id,short_name,name,county_fips5,geom_wkt,source_url";
        load(IngestionDataset.TRANSIT_ROUTES, csv("transit_routes.csv", routes,
            "MIAMI_DADE_DTPW,BUS,100,100,Downtown-Aventura,12086,\"MULTILINESTRING ((-80.19 25.77, -80.14 25.95))\","
                + "https://x",
            "MIAMI_DADE_DTPW,COMMUTER_RAIL,TRI-RAIL,,Tri-Rail,12086,\"LINESTRING (-80.25 25.79, -80.20 25.95)\","
                + "https://x"));
        assertEquals(List.of("MULTILINESTRING", "MULTILINESTRING"), jdbc.queryForList(
            "SELECT upper(replace(GeometryType(geom), 'ST_', '')) FROM transit_routes ORDER BY id", String.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM transit_stops t JOIN transit_routes r "
            + "ON r.source_route_id = '100' AND ST_DWithin(t.geom::geography, r.geom::geography, 2000)",
            Integer.class));
        assertEquals(4, jdbc.queryForObject("SELECT count(*) FROM reference_dataset_loads "
            + "WHERE dataset IN ('TRANSIT_STOPS', 'TRANSIT_ROUTES')", Integer.class), "every load is logged");
    }
}

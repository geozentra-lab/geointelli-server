package com.geointelli.ai.property.service.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.geointelli.ai.property.service.dto.MapFeatureDTO;
import com.geointelli.ai.property.service.dto.MapLayerDTO;
import com.geointelli.ai.property.service.dto.MapLayerFeaturesDTO;
import com.geointelli.ai.property.service.mapper.GeometryMapper;
import com.geointelli.ai.property.service.repository.JdbcBoundaryLayerReader;
import com.geointelli.ai.property.service.repository.JdbcMapOverlayLayerReader;
import com.geointelli.ai.property.service.repository.ParcelRepository;
import com.geointelli.ai.property.service.repository.ReferenceLayerReader;
import com.geointelli.ai.property.service.service.LocationService;

/**
 * Opt-in checks of the map overlay layers on a real PostgreSQL + PostGIS database, with the same rules as
 * ReferenceLayerDatabaseTest: a schema of its own on a dedicated local test database whose name ends with _test,
 * dropped afterwards; never the application's database. The tables come from the real migrations V42, V54, V61 and
 * V76; fixture rows are small rectangles and points in Miami-Dade (with a county outline) and Orange (without).
 */
@EnabledIfEnvironmentVariable(named = "ENVIRONMENTAL_TEST_DB_URL", matches = ".+")
class MapOverlayLayerDatabaseTest {

    private static final String SCHEMA = "map_overlay_layer_test_" + UUID.randomUUID().toString().replace("-", "");
    /** Miami-Dade from Kendall to downtown Miami. */
    private static final String MIAMI = "-80.45,25.60,-80.10,25.90";
    private static final String ATLANTA = "-84.50,33.60,-84.20,33.90";

    private static JdbcTemplate jdbc;
    private static MapLayerServiceImpl service;

    private static String box(double minLng, double minLat, double maxLng, double maxLat) {
        return "ST_Multi(ST_MakeEnvelope(" + minLng + ", " + minLat + ", " + maxLng + ", " + maxLat + ", 4326))";
    }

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
        jdbc.execute("CREATE TABLE states (id bigint PRIMARY KEY, code varchar(2) NOT NULL, "
            + "name varchar(100) NOT NULL)");
        jdbc.execute("CREATE TABLE counties (id bigint PRIMARY KEY, state_id bigint NOT NULL REFERENCES states(id), "
            + "name varchar(100) NOT NULL, boundary geometry(MultiPolygon, 4326))");
        jdbc.execute("INSERT INTO states VALUES (1, 'FL', 'Florida'), (2, 'GA', 'Georgia')");
        jdbc.execute("INSERT INTO counties VALUES (1, 1, 'Miami-Dade', " + box(-80.90, 25.10, -80.10, 25.98) + "), "
            + "(2, 1, 'Orange', NULL), (3, 2, 'Fulton', " + box(-84.60, 33.50, -84.10, 34.00) + ")");
        jdbc.execute("CREATE TABLE properties (id bigint PRIMARY KEY, county_id bigint, folio varchar(30))");
        for (String migration : List.of("V42__add_environmental_reference_data.sql", "V54__add_county_crime_scores.sql",
                "V61__add_place_boundaries.sql", "V76__add_map_overlay_reference_data.sql")) {
            jdbc.execute(Files.readString(Path.of("src/main/resources/db/migration", migration)));
        }
        // V42 gives the Florida counties their FIPS code only.
        jdbc.execute("UPDATE counties SET fips_code = '13121' WHERE id = 3");
        jdbc.execute("INSERT INTO place_boundaries (geoid, state_fips, state_code, name, full_name, place_type, "
            + "incorporated, county_fips5s, geom, source, source_url, vintage, source_file) VALUES "
            + "('1245000', '12', 'FL', 'Miami', 'Miami city', 'CITY', true, ARRAY['12086'], "
            + box(-80.32, 25.70, -80.13, 25.86) + ", 'test', 'test', '2024', 'test'), "
            + "('1253000', '12', 'FL', 'Orlando', 'Orlando city', 'CITY', true, ARRAY['12095'], "
            + box(-81.45, 28.45, -81.25, 28.62) + ", 'test', 'test', '2024', 'test')");

        // Crime: two years of the county score (the newest is shown), Miami with a full 2024 and a partial 2025
        // (the full year is shown).
        String score = "INSERT INTO county_crime_scores (county_id, method_version, score, source_value, source_scale, "
            + "rating_label, source_name, source_url, data_year, collected_on) VALUES ";
        jdbc.execute(score + "(1, 'old-v0', 50, 3000, 'crimes per 100,000 residents', 'Moderate', 'FDLE', "
            + "'https://www.fdle.state.fl.us', 2019, DATE '2026-01-01')");
        jdbc.execute(score + "(1, 'fdle-rate-percentile-v1', 72.5, 3419.2, 'crimes per 100,000 residents', 'High', "
            + "'FDLE', 'https://www.fdle.state.fl.us', 2020, DATE '2026-11-01')");
        String rate = "INSERT INTO place_crime_rates (place_geoid, state_code, data_year, agency_ori, agency_name, "
            + "population, months_reported, incident_count, person_offense_count, property_offense_count, "
            + "society_offense_count, source, source_url, source_file) VALUES ";
        jdbc.execute(rate + "('1245000', 'FL', 2024, 'FL0130600', 'Miami', 490000, 12, 20000, 1, 1, 1, 'FBI', "
            + "'https://cde.ucr.cjis.gov', 'florida_2024.csv')");
        jdbc.execute(rate + "('1245000', 'FL', 2025, 'FL0130600', 'Miami', 498000, 6, 9000, 1, 1, 1, 'FBI', "
            + "'https://cde.ucr.cjis.gov', 'florida_2025.csv')");

        // Building permits: 13 months of Miami-Dade (only the newest 12 are summed) and 2 months of Miami.
        for (int month = 1; month <= 13; month++) {
            String day = String.format("DATE '%d-%02d-01'", month <= 12 ? 2024 : 2025, month <= 12 ? month : 1);
            jdbc.execute(permits("COUNTY", "12086", "NULL", "'Miami-Dade County'", day, 10, month == 13));
        }
        jdbc.execute(permits("PLACE", "'126789'".replace("'", ""), "'1245000'", "'Miami'", "DATE '2024-12-01'", 3,
            false));
        jdbc.execute(permits("PLACE", "126789", "'1245000'", "'Miami'", "DATE '2025-01-01'", 4, false));
        // Georgia, loaded only up to June 2024: its own newest 12 months count, not Florida's.
        for (int month = 0; month < 12; month++) {
            String day = String.format("DATE '%d-%02d-01'", month < 6 ? 2023 : 2024, (month + 6) % 12 + 1);
            jdbc.execute(permits("13", "13121", "COUNTY", "13121", "NULL", "'Fulton County'", day, 5, false));
        }

        // Development permits: two on the map (the newest first), one without a parcel point.
        String permit = "INSERT INTO development_permits (source_key, permit_number, county_fips5, issued_on, "
            + "application_type, is_new_construction, residential_commercial, proposed_use, units, geom, source_url, "
            + "source_file) VALUES ";
        jdbc.execute(permit + "('MIAMI_DADE_COUNTY', 'P1', '12086', DATE '2024-03-01', 'NEW', true, 'R', 'DUPLEX', 2, "
            + "ST_SetSRID(ST_MakePoint(-80.30, 25.75), 4326), 'https://x', 'p.csv')");
        jdbc.execute(permit + "('MIAMI_DADE_COUNTY', 'P2', '12086', DATE '2026-05-01', 'NEW', true, 'C', "
            + "'HOSPITAL', NULL, ST_SetSRID(ST_MakePoint(-80.20, 25.78), 4326), 'https://x', 'p.csv')");
        jdbc.execute(permit + "('MIAMI_DADE_COUNTY', 'P3', '12086', DATE '2026-06-01', 'NEW', true, 'R', "
            + "'SINGLE FAMILY', 1, NULL, 'https://x', 'p.csv')");

        // Transit: a bus stop, an inactive bus stop and a Metrorail station; a bus route and the Metrorail line.
        String stop = "INSERT INTO transit_stops (source_key, mode, source_stop_id, name, county_fips5, is_active, "
            + "geom, source_url, source_file) VALUES ";
        jdbc.execute(stop + "('MIAMI_DADE_DTPW', 'BUS', '1119', 'SW 13 ST @ BRICKELL AV', '12086', true, "
            + "ST_SetSRID(ST_MakePoint(-80.1935, 25.7617), 4326), 'https://x', 's.csv')");
        jdbc.execute(stop + "('MIAMI_DADE_DTPW', 'BUS', '9606', 'NW 46 ST @ NW 22 AV', '12086', false, "
            + "ST_SetSRID(ST_MakePoint(-80.2331, 25.8169), 4326), 'https://x', 's.csv')");
        jdbc.execute(stop + "('MIAMI_DADE_DTPW', 'METRORAIL', 'BRICKELL', 'Brickell', '12086', true, "
            + "ST_SetSRID(ST_MakePoint(-80.1953, 25.7627), 4326), 'https://x', 's.csv')");
        String route = "INSERT INTO transit_routes (source_key, mode, source_route_id, short_name, name, county_fips5, "
            + "geom, source_url, source_file) VALUES ";
        jdbc.execute(route + "('MIAMI_DADE_DTPW', 'BUS', '100', '100', 'Downtown-Aventura', '12086', "
            + "ST_GeomFromText('MULTILINESTRING((-80.19 25.77, -80.14 25.95))', 4326), 'https://x', 'r.csv')");
        jdbc.execute(route + "('MIAMI_DADE_DTPW', 'METRORAIL', 'METRORAIL', NULL, 'Metrorail', '12086', "
            + "ST_GeomFromText('MULTILINESTRING((-80.32 25.69, -80.19 25.77))', 4326), 'https://x', 'r.csv')");

        ObjectMapper mapper = new ObjectMapper();
        service = new MapLayerServiceImpl(mock(ParcelRepository.class), mock(GeometryMapper.class),
            mock(LocationService.class), new JdbcBoundaryLayerReader(jdbc, mapper), mock(ReferenceLayerReader.class),
            new JdbcMapOverlayLayerReader(jdbc, mapper));
    }

    private static String permits(String level, String key, String place, String name, String month, int units,
                                  boolean imputed) {
        return permits("12", "12086", level, key, place, name, month, units, imputed);
    }

    private static String permits(String state, String county, String level, String key, String place, String name,
                                  String month, int units, boolean imputed) {
        return "INSERT INTO building_permit_counts (geography_level, geography_key, state_fips, county_fips5, "
            + "place_geoid, name, period_month, buildings_1_unit, units_1_unit, value_1_unit, buildings_2_units, "
            + "units_2_units, value_2_units, buildings_3_4_units, units_3_4_units, value_3_4_units, "
            + "buildings_5_plus_units, units_5_plus_units, value_5_plus_units, imputed, source, source_file) VALUES ('"
            + level + "', '" + key + "', '" + state + "', '" + county + "', " + place + ", " + name + ", " + month
            + ", " + units + ", "
            + units + ", " + (units * 100_000) + ", 0, 0, 0, 0, 0, 0, 1, 20, 3000000, " + imputed
            + ", 'Census', 'x.txt')";
    }

    @AfterAll
    static void cleanup() {
        // SCHEMA is generated here, never supplied by a caller; the database URL is checked above.
        if (jdbc != null) jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    private static MapLayerFeaturesDTO features(String layer, String bbox, String county) {
        return service.getLayerFeatures(layer, bbox, null, county, null);
    }

    @Test
    @DisplayName("The five overlays are listed once loaded, with their counties and feature counts")
    void catalogue() {
        List<MapLayerDTO> layers = service.getAvailableLayers();
        Map<String, MapLayerDTO> byId = new java.util.HashMap<>();
        layers.forEach(layer -> byId.put(layer.id(), layer));
        assertEquals(List.of("Miami-Dade, FL"), byId.get("crime").coverage());
        assertEquals(2L, byId.get("crime").featureCount(), "the county score and Miami");
        assertEquals(3L, byId.get("building-permits").featureCount(), "Miami-Dade, Miami and Fulton");
        assertEquals(2L, byId.get("development-permits").featureCount(), "only the permits on the map");
        assertEquals(2L, byId.get("transit-stops").featureCount(), "only the active stops");
        assertEquals("line", byId.get("transit-routes").type());
    }

    @Test
    @DisplayName("Crime: the county's newest score first, then the city's newest full year, each with its source")
    void crime() {
        MapLayerFeaturesDTO result = features("crime", MIAMI, null);
        assertEquals(2, result.count());
        Map<String, Object> county = result.features().get(0).properties();
        assertEquals("COUNTY", county.get("level"));
        assertEquals(new BigDecimal("72.50"), county.get("score"));
        assertEquals(2020, county.get("year"));
        assertEquals(12086L, result.features().get(0).id());

        MapFeatureDTO miami = result.features().get(1);
        assertEquals(1245000L, miami.id());
        assertEquals("CITY", miami.properties().get("level"));
        assertEquals(2024, miami.properties().get("year"), "the full year, not the 6 months of 2025");
        assertEquals(new BigDecimal("40.82"), miami.properties().get("incidentsPer1000"));
        assertEquals(12, miami.properties().get("monthsReported"));
        assertEquals(List.of("Miami-Dade, FL"), result.coverage());
    }

    @Test
    @DisplayName("Building permits: the newest 12 months of each level, with the estimated months counted")
    void buildingPermits() {
        MapLayerFeaturesDTO result = features("building-permits", MIAMI, "12086");
        Map<String, Object> county = result.features().get(0).properties();
        assertEquals("2024-02-01", county.get("periodStart"));
        assertEquals("2025-01-01", county.get("periodEnd"));
        assertEquals(12, county.get("months"));
        assertEquals(12L * (10 + 20), county.get("unitsAuthorized"));
        assertEquals(1, county.get("estimatedMonths"));
        Map<String, Object> miami = result.features().get(1).properties();
        assertEquals("CITY", miami.get("level"));
        assertEquals(3L + 4 + 20 + 20, miami.get("unitsAuthorized"));
    }

    @Test
    @DisplayName("Building permits: each state has its own newest 12 months, so a state loaded up to an older month "
        + "still shows its full year")
    void buildingPermitsOfAStateLoadedUpToAnOlderMonth() {
        MapLayerFeaturesDTO result = features("building-permits", ATLANTA, "13121");
        assertEquals(1, result.count());
        Map<String, Object> fulton = result.features().get(0).properties();
        assertEquals("COUNTY", fulton.get("level"));
        assertEquals("2023-07-01", fulton.get("periodStart"));
        assertEquals("2024-06-01", fulton.get("periodEnd"));
        assertEquals(12, fulton.get("months"));
        assertEquals(12L * (5 + 20), fulton.get("unitsAuthorized"));
    }

    @Test
    @DisplayName("Permits newest first; stops active only, rail first; routes rail first; outside the data a message")
    void pointsAndLines() {
        List<MapFeatureDTO> permits = features("development-permits", MIAMI, null).features();
        assertEquals(List.of("P2", "P1"), permits.stream().map(f -> f.properties().get("permitNumber")).toList());
        assertEquals("2026-05-01", permits.get(0).properties().get("issuedOn"));
        assertEquals("Point", permits.get(0).geometry().getType());

        List<MapFeatureDTO> stops = features("transit-stops", MIAMI, null).features();
        assertEquals(List.of("METRORAIL", "BUS"), stops.stream().map(f -> f.properties().get("mode")).toList());

        List<MapFeatureDTO> routes = features("transit-routes", MIAMI, null).features();
        assertEquals(List.of("METRORAIL", "BUS"), routes.stream().map(f -> f.properties().get("mode")).toList());
        assertEquals("MultiLineString", routes.get(0).geometry().getType());

        MapLayerFeaturesDTO atlanta = features("transit-stops", ATLANTA, null);
        assertTrue(atlanta.features().isEmpty());
        assertTrue(atlanta.coverage().isEmpty());
        assertEquals("No transit-stops data for this area; the layer covers Miami-Dade, FL", atlanta.message());
        assertTrue(features("crime", MIAMI, "12095").features().isEmpty(), "another county's filter");
    }

    @Test
    @DisplayName("Like the hazard layers: state and incorporated are refused, a malformed county too")
    void filters() {
        assertThrows(IllegalArgumentException.class, () -> service.getLayerFeatures("crime", MIAMI, "FL", null, null));
        assertThrows(IllegalArgumentException.class, () -> service.getLayerFeatures("crime", MIAMI, null, null, true));
        assertThrows(IllegalArgumentException.class, () -> features("transit-stops", MIAMI, "1208"));
        assertFalse(features("transit-routes", MIAMI, "12086").truncated());
        assertNull(features("transit-routes", MIAMI, "12086").message());
    }
}

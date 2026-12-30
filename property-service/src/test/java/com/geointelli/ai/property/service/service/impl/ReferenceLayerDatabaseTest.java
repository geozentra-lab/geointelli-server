package com.geointelli.ai.property.service.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Timestamp;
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
import com.geointelli.ai.property.service.dto.MapLayerDTO;
import com.geointelli.ai.property.service.dto.MapLayerFeaturesDTO;
import com.geointelli.ai.property.service.enums.MapLayer;
import com.geointelli.ai.property.service.mapper.GeometryMapper;
import com.geointelli.ai.property.service.repository.BoundaryLayerReader.BoundaryRow;
import com.geointelli.ai.property.service.repository.BoundaryLayerReader.LayerSummary;
import com.geointelli.ai.property.service.repository.JdbcBoundaryLayerReader;
import com.geointelli.ai.property.service.repository.JdbcReferenceLayerReader;
import com.geointelli.ai.property.service.repository.ParcelRepository;
import com.geointelli.ai.property.service.service.LocationService;

/**
 * Opt-in checks of the hazard and school map layers (SCRUM-216) on a real PostgreSQL + PostGIS database, with the same
 * rules as BoundaryLayerDatabaseTest: a schema of its own on a dedicated local test database whose name ends with
 * _test, dropped afterwards; never the application's database. The tables come from the real migrations V42 and V44;
 * the fixture rows are written by the test as small rectangles and points in Miami-Dade (whose county outline is
 * stored, as V58 adds it), Orange (without outline) and Broward (a county missing from {@code counties}).
 */
@EnabledIfEnvironmentVariable(named = "ENVIRONMENTAL_TEST_DB_URL", matches = ".+")
class ReferenceLayerDatabaseTest {

    private static final String SCHEMA = "reference_layer_test_" + UUID.randomUUID().toString().replace("-", "");

    /** Miami-Dade from Kendall to downtown Miami. */
    private static final double[] MIAMI = {-80.45, 25.60, -80.10, 25.90};
    /** Florida, Miami to Orlando. */
    private static final double[] FLORIDA = {-82.0, 25.0, -80.0, 29.0};
    private static final double[] ATLANTA = {-84.50, 33.60, -84.20, 33.90};

    private static PGSimpleDataSource dataSource;
    private static JdbcTemplate jdbc;
    private static JdbcReferenceLayerReader reader;
    private static MapLayerServiceImpl service;

    private static PGSimpleDataSource dataSource(String schema) {
        PGSimpleDataSource source = new PGSimpleDataSource();
        source.setUrl(System.getenv("ENVIRONMENTAL_TEST_DB_URL"));
        source.setUser(System.getenv("DB_USER"));
        source.setPassword(System.getenv("DB_PASSWORD"));
        // PostGIS lives in public.
        source.setCurrentSchema(schema + ",public");
        return source;
    }

    private static MapLayerServiceImpl service(JdbcTemplate template) {
        ObjectMapper mapper = new ObjectMapper();
        return new MapLayerServiceImpl(mock(ParcelRepository.class), mock(GeometryMapper.class),
                mock(LocationService.class), new JdbcBoundaryLayerReader(template, mapper),
                new JdbcReferenceLayerReader(template, mapper),
                mock(com.geointelli.ai.property.service.repository.MapOverlayLayerReader.class));
    }

    private static String box(double minLng, double minLat, double maxLng, double maxLat) {
        return "ST_Multi(ST_MakeEnvelope(" + minLng + ", " + minLat + ", " + maxLng + ", " + maxLat + ", 4326))";
    }

    @BeforeAll
    static void prepare() throws Exception {
        String url = System.getenv("ENVIRONMENTAL_TEST_DB_URL");
        if (!url.matches("jdbc:postgresql://(localhost|127\\.0\\.0\\.1):[0-9]+/[A-Za-z0-9_]+_test")) {
            throw new IllegalStateException("Only a dedicated local database whose name ends with _test is allowed");
        }
        dataSource = dataSource(SCHEMA);
        try (Connection connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + SCHEMA);
        }
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE TABLE states (id bigint PRIMARY KEY, code varchar(2) NOT NULL, name varchar(100) NOT NULL)");
        jdbc.execute("CREATE TABLE counties (id bigint PRIMARY KEY, state_id bigint NOT NULL REFERENCES states(id), "
            + "name varchar(100) NOT NULL, boundary geometry(MultiPolygon, 4326))");
        jdbc.execute("INSERT INTO states VALUES (1, 'FL', 'Florida')");
        // Miami-Dade with its outline (a rectangle here), Orange without one: coverage then reads Orange's own rows.
        jdbc.execute("INSERT INTO counties VALUES (1, 1, 'Miami-Dade', " + box(-80.90, 25.10, -80.10, 25.98) + "), "
            + "(2, 1, 'Orange', NULL)");
        // V42 sets the county FIPS codes (12086, 12095) and creates the flood, tract and risk tables; V44 the schools.
        jdbc.execute(Files.readString(Path.of("src/main/resources/db/migration/V42__add_environmental_reference_data.sql")));
        jdbc.execute(Files.readString(Path.of("src/main/resources/db/migration/V44__add_school_reference_data.sql")));
        reader = new JdbcReferenceLayerReader(jdbc, new ObjectMapper());
        service = service(jdbc);

        // Flood zones: in Miami a small high-risk AE, a larger high-risk VE, a still larger minimal-risk X, and a part
        // without geometry; one zone in Orange and one in Broward (12011, not in counties).
        String flood = "INSERT INTO flood_zones (source_file, source_row, fips5, fld_zone, zone_subty, sfha, static_bfe, "
            + "depth, geom) VALUES ";
        jdbc.execute(flood + "('12086.zip', 1, '12086', 'AE', NULL, true, 8.00, NULL, " + box(-80.30, 25.70, -80.29, 25.71) + ")");
        jdbc.execute(flood + "('12086.zip', 2, '12086', 'VE', 'COASTAL FLOODPLAIN', true, 11.00, NULL, "
            + box(-80.20, 25.70, -80.17, 25.73) + ")");
        jdbc.execute(flood + "('12086.zip', 3, '12086', 'X', 'AREA OF MINIMAL FLOOD HAZARD', false, NULL, NULL, "
            + box(-80.40, 25.62, -80.30, 25.69) + ")");
        jdbc.execute(flood + "('12086.zip', 4, '12086', 'A', NULL, true, NULL, NULL, NULL)");
        jdbc.execute(flood + "('12095.zip', 1, '12095', 'AE', NULL, true, 90.00, NULL, " + box(-81.40, 28.50, -81.39, 28.51) + ")");
        jdbc.execute(flood + "('12011.zip', 1, '12011', 'AH', NULL, true, NULL, 1.00, " + box(-80.20, 26.10, -80.19, 26.11) + ")");
        // Import log: two loads of Miami-Dade and an older one of Orange; Broward was loaded without a log row.
        String load = "INSERT INTO reference_dataset_loads (dataset, source, downloaded_on, file, fips5, rows_read, "
            + "rows_loaded, loaded_at) VALUES ";
        jdbc.execute(load + "('FLOOD_ZONES', 'FEMA NFHL', DATE '2026-11-01', '12086.zip', '12086', 4, 4, "
            + "TIMESTAMPTZ '2026-11-01 09:00:00+00')");
        jdbc.execute(load + "('FLOOD_ZONES', 'FEMA NFHL', DATE '2026-11-19', '12086.zip', '12086', 4, 4, "
            + "TIMESTAMPTZ '2026-11-19 09:48:27+00')");
        jdbc.execute(load + "('FLOOD_ZONES', 'FEMA NFHL', DATE '2026-10-01', '12095.zip', '12095', 1, 1, "
            + "TIMESTAMPTZ '2026-10-01 08:00:00+00')");
        jdbc.execute(load + "('CENSUS_TRACTS', 'TIGER', DATE '2026-12-01', 'tracts.zip', NULL, 3, 3, "
            + "TIMESTAMPTZ '2026-12-01 08:00:00+00')");

        // Tracts: two in Miami (the smaller without a National Risk Index row), one in Orange.
        String tract = "INSERT INTO census_tracts (tract_fips, fips5, name, land_area_m2, water_area_m2, geom) VALUES ";
        jdbc.execute(tract + "('12086000100', '12086', '1', 5000000, 0, " + box(-80.25, 25.75, -80.20, 25.80) + ")");
        jdbc.execute(tract + "('12086000200', '12086', '2', 1000000, 0, " + box(-80.20, 25.75, -80.19, 25.76) + ")");
        jdbc.execute(tract + "('12095000100', '12095', '1', 3000000, 0, " + box(-81.40, 28.50, -81.38, 28.52) + ")");
        String risk = "INSERT INTO nri_tract_risk (tract_fips, fips5, nri_version, risk_score, risk_rating, wfir_score, "
            + "wfir_rating, cfld_score, cfld_rating, ifld_score, ifld_rating, hrcn_score, hrcn_rating, raw) VALUES ";
        jdbc.execute(risk + "('12086000100', '12086', 'NRI 1.20', 85.5, 'Relatively High', 12.3, 'Very Low', 99.1, "
            + "'Very High', NULL, NULL, 97.2, 'Very High', '{}')");
        jdbc.execute(risk + "('12095000100', '12095', 'NRI 1.20', 40.0, 'Relatively Moderate', 30.0, 'Relatively Low', "
            + "NULL, NULL, 55.0, 'Relatively Moderate', 60.0, 'Relatively Moderate', '{}')");

        // Schools: in Miami a graded one, a smaller one graded I (no letter), one never graded, and a closed one; one
        // in Orange.
        String school = "INSERT INTO schools (school_key, state_school_id, fips5, name, sector, level, school_type, "
            + "lowest_grade, highest_grade, is_active, enrollment, geom, source_file, source_row) VALUES ";
        jdbc.execute(school + "('13-0001', '13-0001', '12086', 'Coral Way K-8', 'PUBLIC', 'COMBINATION', 'REGULAR', "
            + "0, 8, true, 1200, ST_SetSRID(ST_MakePoint(-80.2600, 25.7500), 4326), 'schools.csv', 1)");
        jdbc.execute(school + "('13-0002', '13-0002', '12086', 'Little River Elementary', 'PUBLIC', 'ELEMENTARY', "
            + "'REGULAR', -1, 5, true, 400, ST_SetSRID(ST_MakePoint(-80.2000, 25.8400), 4326), 'schools.csv', 2)");
        jdbc.execute(school + "('nces-NEW', NULL, '12086', 'New Charter Academy', 'CHARTER', 'MIDDLE', 'REGULAR', "
            + "6, 8, true, NULL, ST_SetSRID(ST_MakePoint(-80.3000, 25.7000), 4326), 'schools.csv', 3)");
        jdbc.execute(school + "('13-0003', '13-0003', '12086', 'Closed Elementary', 'PUBLIC', 'ELEMENTARY', 'REGULAR', "
            + "0, 5, false, 5000, ST_SetSRID(ST_MakePoint(-80.2100, 25.7600), 4326), 'schools.csv', 4)");
        jdbc.execute(school + "('48-0001', '48-0001', '12095', 'Orlando High', 'PUBLIC', 'HIGH', 'REGULAR', "
            + "9, 12, true, 2500, ST_SetSRID(ST_MakePoint(-81.3800, 28.5400), 4326), 'schools.csv', 5)");
        String grade = "INSERT INTO school_grades (state_school_id, school_year, district_number, school_number, "
            + "letter_grade, fldoe_grade, is_baseline, source_file, source_row) VALUES ";
        jdbc.execute(grade + "('13-0001', 2025, 13, 1, 'B', 'B', false, 'grades.xlsx', 1)");
        jdbc.execute(grade + "('13-0001', 2026, 13, 1, 'A', 'A', false, 'grades.xlsx', 2)");
        jdbc.execute(grade + "('13-0002', 2026, 13, 2, NULL, 'I', false, 'grades.xlsx', 3)");
    }

    @AfterAll
    static void cleanup() {
        // SCHEMA is generated here, never supplied by a caller; the database URL is checked above.
        if (jdbc != null) jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    private static List<BoundaryRow> find(MapLayer layer, double[] box, String county, double tolerance, int limit) {
        return reader.findWithinBoundingBox(layer, box[0], box[1], box[2], box[3], county, tolerance, limit);
    }

    private static List<Object> property(List<BoundaryRow> rows, String name) {
        return rows.stream().map(row -> row.properties().get(name)).toList();
    }

    @Test
    @DisplayName("Before V42 and V44, the layer list still answers and a hazard or school layer is empty, without "
        + "querying the missing tables")
    void whenMigrationsMissing_thenLayersStillAnswer() {
        String bare = SCHEMA + "_bare";
        jdbc.execute("CREATE SCHEMA " + bare);
        try {
            JdbcTemplate bareJdbc = new JdbcTemplate(dataSource(bare));
            bareJdbc.execute("CREATE TABLE states (id bigint PRIMARY KEY, code varchar(2) NOT NULL, name varchar(100) NOT NULL)");
            JdbcReferenceLayerReader bareReader = new JdbcReferenceLayerReader(bareJdbc, new ObjectMapper());
            for (MapLayer layer : MapLayer.REFERENCE_LAYERS) {
                assertFalse(bareReader.hasTable(layer), layer.getId());
            }
            MapLayerServiceImpl bareService = service(bareJdbc);
            assertEquals(List.of("parcels"), bareService.getAvailableLayers().stream().map(MapLayerDTO::id).toList());

            MapLayerFeaturesDTO flood = bareService.getLayerFeatures("flood-zones", "-80.3,25.7,-80.1,25.9", null, null, null);
            assertEquals(0, flood.count());
            assertEquals(List.of(), flood.coverage());
            assertEquals("No flood-zones data is loaded yet", flood.message());
        } finally {
            jdbc.execute("DROP SCHEMA " + bare + " CASCADE");
        }
    }

    @Test
    @DisplayName("Each layer is listed with its loaded counties (the FIPS code for a county missing from counties), "
        + "its feature count and its load time; flood zones count the parts with an outline and take the newest flood "
        + "load of the import log, hazard risk counts the tracts with an index row, schools the open ones")
    void whenLoaded_thenListedWithSummary() {
        for (MapLayer layer : MapLayer.REFERENCE_LAYERS) {
            assertTrue(reader.hasTable(layer), layer.getId());
        }
        LayerSummary flood = reader.summary(MapLayer.FLOOD_ZONES);
        assertEquals(List.of("12011", "Miami-Dade, FL", "Orange, FL"), flood.coverage());
        assertEquals(5, flood.featureCount());
        Timestamp newestFloodLoad = jdbc.queryForObject("SELECT loaded_at FROM reference_dataset_loads "
            + "WHERE loaded_at = TIMESTAMPTZ '2026-11-19 09:48:27+00'", Timestamp.class);
        assertEquals(newestFloodLoad.toLocalDateTime(), flood.lastLoaded());
        LayerSummary risk = reader.summary(MapLayer.HAZARD_RISK);
        assertEquals(List.of("Miami-Dade, FL", "Orange, FL"), risk.coverage());
        assertEquals(2, risk.featureCount());
        assertEquals(4, reader.summary(MapLayer.SCHOOLS).featureCount());

        List<MapLayerDTO> layers = service.getAvailableLayers();
        assertEquals(List.of("parcels", "flood-zones", "hazard-risk", "schools"),
            layers.stream().map(MapLayerDTO::id).toList());
        assertEquals("point", layers.get(3).type());
    }

    @Test
    @DisplayName("Flood zones: high-risk zones first, the larger first, with FEMA's values; parts without geometry are "
        + "left out; county and limit filter them, and a tolerance still returns MultiPolygons")
    void whenFloodZones_thenHighRiskFirst() {
        List<BoundaryRow> miami = find(MapLayer.FLOOD_ZONES, MIAMI, null, 0, 10);
        assertEquals(List.of("VE", "AE", "X"), property(miami, "zone"));
        Map<String, Object> ve = miami.get(0).properties();
        assertEquals("COASTAL FLOODPLAIN", ve.get("zoneSubtype"));
        assertEquals(true, ve.get("sfha"));
        assertEquals(0, new BigDecimal("11.00").compareTo((BigDecimal) ve.get("staticBfe")));
        assertNull(ve.get("depth"));
        assertEquals("12086", ve.get("county"));
        assertEquals("MultiPolygon", miami.get(0).geometry().getType());
        assertEquals(false, miami.get(2).properties().get("sfha"));

        assertEquals(List.of("VE"), property(find(MapLayer.FLOOD_ZONES, MIAMI, null, 0, 1), "zone"));
        assertEquals(List.of("12095"), property(find(MapLayer.FLOOD_ZONES, FLORIDA, "12095", 0, 10), "county"));
        assertEquals(5, find(MapLayer.FLOOD_ZONES, FLORIDA, null, 0.002, 10).size());
        assertTrue(find(MapLayer.FLOOD_ZONES, FLORIDA, null, 0.002, 10).stream()
            .allMatch(row -> row.geometry().getType().equals("MultiPolygon")));
        assertTrue(find(MapLayer.FLOOD_ZONES, ATLANTA, null, 0, 10).isEmpty());
    }

    @Test
    @DisplayName("Hazard risk: tracts the largest first with their index scores and ratings; a tract without an index "
        + "row keeps null scores, never 0")
    void whenHazardRisk_thenScoresOrNull() {
        List<BoundaryRow> tracts = find(MapLayer.HAZARD_RISK, MIAMI, null, 0, 10);
        assertEquals(List.of("12086000100", "12086000200"), property(tracts, "tractFips"));
        assertEquals(12086000100L, tracts.get(0).id());
        Map<String, Object> scored = tracts.get(0).properties();
        assertEquals(0, new BigDecimal("85.5").compareTo((BigDecimal) scored.get("riskScore")));
        assertEquals("Relatively High", scored.get("riskRating"));
        assertEquals("Very Low", scored.get("wildfireRating"));
        assertEquals("Very High", scored.get("coastalFloodingRating"));
        assertNull(scored.get("riverineFloodingScore"));
        assertNull(scored.get("riverineFloodingRating"));
        assertEquals(0, new BigDecimal("97.2").compareTo((BigDecimal) scored.get("hurricaneScore")));
        assertEquals("NRI 1.20", scored.get("nriVersion"));
        assertEquals("12086", scored.get("county"));
        Map<String, Object> unscored = tracts.get(1).properties();
        assertNull(unscored.get("riskScore"));
        assertNull(unscored.get("riskRating"));
        assertNull(unscored.get("nriVersion"));
        assertEquals("MultiPolygon", tracts.get(0).geometry().getType());

        assertEquals(List.of("12095000100"), property(find(MapLayer.HAZARD_RISK, FLORIDA, "12095", 0, 10), "tractFips"));
    }

    @Test
    @DisplayName("Schools: open ones only, the largest enrollment first, as points with their newest grade; a school "
        + "graded I has no letter, a school never graded has null grade fields")
    void whenSchools_thenOpenWithNewestGrade() {
        List<BoundaryRow> schools = find(MapLayer.SCHOOLS, MIAMI, null, 0, 10);
        assertEquals(List.of("Coral Way K-8", "Little River Elementary", "New Charter Academy"),
            property(schools, "name"));
        Map<String, Object> coralWay = schools.get(0).properties();
        assertEquals("COMBINATION", coralWay.get("level"));
        assertEquals("PUBLIC", coralWay.get("sector"));
        assertEquals("REGULAR", coralWay.get("schoolType"));
        assertEquals(0, coralWay.get("lowestGrade"));
        assertEquals(8, coralWay.get("highestGrade"));
        assertEquals(1200, coralWay.get("enrollment"));
        assertEquals("A", coralWay.get("letterGrade"));
        assertEquals("A", coralWay.get("fldoeGrade"));
        assertEquals(2026, coralWay.get("schoolYear"));
        assertEquals("Point", schools.get(0).geometry().getType());
        assertEquals(List.of(-80.26, 25.75), schools.get(0).geometry().getCoordinates());

        Map<String, Object> littleRiver = schools.get(1).properties();
        assertEquals(-1, littleRiver.get("lowestGrade"));
        assertNull(littleRiver.get("letterGrade"));
        assertEquals("I", littleRiver.get("fldoeGrade"));
        Map<String, Object> charter = schools.get(2).properties();
        assertNull(charter.get("enrollment"));
        assertNull(charter.get("fldoeGrade"));
        assertNull(charter.get("schoolYear"));

        assertEquals(List.of("Orlando High"), property(find(MapLayer.SCHOOLS, FLORIDA, "12095", 0, 10), "name"));
    }

    @Test
    @DisplayName("Coverage is the loaded counties the box reaches, by their outline or else their rows; a box outside "
        + "them gets a message naming them, a box too wide for flood zones a message asking to zoom in, and an unknown "
        + "county is refused")
    void whenBoxOutsideData_thenNoCoverageWithMessage() {
        assertEquals(List.of("Miami-Dade, FL"), reader.coverageIn(MapLayer.FLOOD_ZONES, MIAMI[0], MIAMI[1], MIAMI[2], MIAMI[3]));
        assertEquals(List.of("12011", "Miami-Dade, FL", "Orange, FL"),
            reader.coverageIn(MapLayer.FLOOD_ZONES, FLORIDA[0], FLORIDA[1], FLORIDA[2], FLORIDA[3]));
        assertEquals(List.of("Miami-Dade, FL"), reader.coverageIn(MapLayer.HAZARD_RISK, MIAMI[0], MIAMI[1], MIAMI[2], MIAMI[3]));
        assertEquals(List.of(), reader.coverageIn(MapLayer.SCHOOLS, ATLANTA[0], ATLANTA[1], ATLANTA[2], ATLANTA[3]));
        // Inside Miami-Dade's outline but away from its zones: the county is loaded there, so it is covered.
        assertEquals(List.of("Miami-Dade, FL"), reader.coverageIn(MapLayer.FLOOD_ZONES, -80.8, 25.2, -80.7, 25.3));
        // Orange has no outline: covered only where its own rows are.
        assertEquals(List.of(), reader.coverageIn(MapLayer.SCHOOLS, -81.6, 28.3, -81.5, 28.4));
        assertEquals(List.of("Orange, FL"), reader.coverageIn(MapLayer.SCHOOLS, -81.4, 28.5, -81.3, 28.6));

        MapLayerFeaturesDTO atlanta = service.getLayerFeatures("schools", "-84.5,33.6,-84.2,33.9", null, null, null);
        assertEquals(0, atlanta.count());
        assertEquals(List.of(), atlanta.coverage());
        assertEquals("No schools data for this area; the layer covers Miami-Dade, FL; Orange, FL", atlanta.message());

        MapLayerFeaturesDTO miami = service.getLayerFeatures("flood-zones", "-80.40,25.62,-80.16,25.86", null, "12086",
            null);
        assertEquals(3, miami.count());
        assertEquals(List.of("VE", "AE", "X"), miami.features().stream().map(f -> f.properties().get("zone")).toList());
        assertEquals(List.of("Miami-Dade, FL"), miami.coverage());
        assertNull(miami.message());

        MapLayerFeaturesDTO wide = service.getLayerFeatures("flood-zones", "-80.45,25.6,-80.1,25.9", null, null, null);
        assertEquals(0, wide.count());
        assertEquals(List.of("Miami-Dade, FL"), wide.coverage());
        assertEquals("Zoom in to see flood zones: they are drawn in boxes up to 0.25 degrees wide", wide.message());
        assertEquals("Unknown county: 12011", org.junit.jupiter.api.Assertions.assertThrows(
            IllegalArgumentException.class,
            () -> service.getLayerFeatures("flood-zones", "-80.45,25.6,-80.1,25.9", null, "12011", null)).getMessage());
    }
}

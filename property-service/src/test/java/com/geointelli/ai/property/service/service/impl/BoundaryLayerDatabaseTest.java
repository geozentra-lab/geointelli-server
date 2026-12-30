package com.geointelli.ai.property.service.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
import com.geointelli.ai.property.service.dto.MapLayerDTO;
import com.geointelli.ai.property.service.dto.MapLayerFeaturesDTO;
import com.geointelli.ai.property.service.enums.IngestionDataset;
import com.geointelli.ai.property.service.enums.MapLayer;
import com.geointelli.ai.property.service.mapper.GeometryMapper;
import com.geointelli.ai.property.service.repository.BoundaryLayerReader.BoundaryRow;
import com.geointelli.ai.property.service.repository.BoundaryLayerReader.LayerSummary;
import com.geointelli.ai.property.service.repository.JdbcBoundaryLayerReader;
import com.geointelli.ai.property.service.repository.ParcelRepository;
import com.geointelli.ai.property.service.repository.ReferenceLayerReader;
import com.geointelli.ai.property.service.service.LocationService;
import com.geointelli.ai.property.service.service.ReferenceDataImportService.LoadRequest;
import com.geointelli.ai.property.service.service.ReferenceDataImportService.LoadResult;

/**
 * Opt-in checks of migrations V61 to V63 (SCRUM-209), their COPY imports and the boundary layer reader on a real
 * PostgreSQL + PostGIS database, with the same rules as ReferenceDataImportDatabaseTest: a schema of its own on a
 * dedicated local test database whose name ends with _test, dropped afterwards; never the application's database.
 * Fixture: two Census places of Miami-Dade (Miami city, Kendall CDP), two ZCTAs and two City of Miami neighborhoods,
 * written by the test as small rectangles.
 */
@EnabledIfEnvironmentVariable(named = "ENVIRONMENTAL_TEST_DB_URL", matches = ".+")
class BoundaryLayerDatabaseTest {

    private static final String SCHEMA = "boundary_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final LocalDate DOWNLOADED = LocalDate.of(2026, 12, 2);
    private static final String CENSUS = "https://www2.census.gov/geo/tiger/";
    private static final String MIAMI_GIS = "https://gis.miami.gov/gis/rest/services/Maps/Neighborhoods/MapServer/0";

    private static final String PLACES_HEADER = "geoid,state_fips,state_code,name,full_name,place_type,county_fips5s,"
        + "land_area_m2,water_area_m2,source_url,vintage,geom_wkt";
    private static final String MIAMI_PLACE = "1245000,12,FL,Miami,Miami city,CITY,12086,92000000,25000000," + CENSUS
        + ",2024,\"POLYGON((-80.32 25.70, -80.13 25.70, -80.13 25.86, -80.32 25.86, -80.32 25.70))\"";
    private static final String KENDALL_PLACE = "1236100,12,FL,Kendall,Kendall CDP,CDP,12086,40000000,0," + CENSUS
        + ",2024,\"POLYGON((-80.40 25.64, -80.30 25.64, -80.30 25.69, -80.40 25.69, -80.40 25.64))\"";
    private static final String ZCTA_HEADER = "zcta,state_fips,state_code,county_fips5s,land_area_m2,water_area_m2,"
        + "source_url,vintage,geom_wkt";
    private static final String NEIGHBORHOODS_HEADER = "source_key,source_feature_id,name,state_fips,state_code,"
        + "county_fips5s,municipality,municipality_geoid,source_name,source_url,vintage,geom_wkt";

    /** Miami-Dade from Kendall to downtown Miami. */
    private static final double[] MIAMI_DADE = {-80.45, 25.60, -80.10, 25.90};
    /** Hialeah: inside the Miami place's rectangle, outside every City of Miami neighborhood. */
    private static final double[] HIALEAH = {-80.33, 25.84, -80.25, 25.89};
    private static final double[] ATLANTA = {-84.50, 33.60, -84.20, 33.90};

    private static PGSimpleDataSource dataSource;
    private static JdbcTemplate jdbc;
    private static TransactionTemplate transaction;
    private static ReferenceDataImportServiceImpl importer;
    private static JdbcBoundaryLayerReader reader;
    private static MapLayerServiceImpl service;

    @TempDir
    static Path temp;

    private static PGSimpleDataSource dataSource(String schema) {
        PGSimpleDataSource source = new PGSimpleDataSource();
        source.setUrl(System.getenv("ENVIRONMENTAL_TEST_DB_URL"));
        source.setUser(System.getenv("DB_USER"));
        source.setPassword(System.getenv("DB_PASSWORD"));
        // PostGIS lives in public.
        source.setCurrentSchema(schema + ",public");
        return source;
    }

    private static MapLayerServiceImpl service(JdbcBoundaryLayerReader boundaries) {
        return new MapLayerServiceImpl(mock(ParcelRepository.class), mock(GeometryMapper.class),
                mock(LocationService.class), boundaries, mock(ReferenceLayerReader.class),
                mock(com.geointelli.ai.property.service.repository.MapOverlayLayerReader.class));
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
            + "name varchar(100) NOT NULL)");
        jdbc.execute("INSERT INTO states VALUES (1, 'FL', 'Florida'), (2, 'AZ', 'Arizona')");
        jdbc.execute("INSERT INTO counties VALUES (1, 1, 'Miami-Dade'), (2, 1, 'Orange')");
        jdbc.execute(Files.readString(Path.of("src/main/resources/db/migration/V42__add_environmental_reference_data.sql")));
        for (String migration : List.of("V61__add_place_boundaries.sql", "V62__add_zcta_boundaries.sql",
                "V63__add_neighborhood_boundaries.sql")) {
            jdbc.execute(Files.readString(Path.of("src/main/resources/db/migration/" + migration)));
        }
        transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        importer = new ReferenceDataImportServiceImpl(dataSource, new ObjectMapper());
        reader = new JdbcBoundaryLayerReader(jdbc, new ObjectMapper());
        service = service(reader);

        load(IngestionDataset.PLACES, "places_12.csv", PLACES_HEADER, MIAMI_PLACE, KENDALL_PLACE);
        load(IngestionDataset.ZCTA, "zcta_12.csv", ZCTA_HEADER,
            "33130,12,FL,12086,2900000,100000," + CENSUS + ",2020,"
                + "\"POLYGON((-80.21 25.76, -80.19 25.76, -80.19 25.78, -80.21 25.78, -80.21 25.76))\"",
            "33156,12,FL,12086,30000000,500000," + CENSUS + ",2020,"
                + "\"POLYGON((-80.33 25.64, -80.28 25.64, -80.28 25.68, -80.33 25.68, -80.33 25.64))\"");
        load(IngestionDataset.NEIGHBORHOODS, "neighborhoods_miami.csv", NEIGHBORHOODS_HEADER,
            "miami-city,33,East Little Havana,12,FL,12086,Miami,1245000,City of Miami GIS," + MIAMI_GIS + ",2024,"
                + "\"POLYGON((-80.215 25.765, -80.200 25.765, -80.200 25.778, -80.215 25.778, -80.215 25.765))\"",
            "miami-city,1,Brickell,12,FL,12086,Miami,1245000,City of Miami GIS," + MIAMI_GIS + ",2024,"
                + "\"POLYGON((-80.200 25.750, -80.185 25.750, -80.185 25.770, -80.200 25.770, -80.200 25.750))\"");
    }

    @AfterAll
    static void cleanup() {
        // SCHEMA is generated here, never supplied by a caller; the database URL is checked above.
        if (jdbc != null) jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    /** Writes a CSV file and loads it for Florida (state FIPS 12) in one transaction, as the import job does. */
    private static LoadResult load(IngestionDataset dataset, String name, String header, String... rows) {
        Path file = temp.resolve(name);
        try {
            Files.writeString(file, header + "\n" + String.join("\n", rows) + "\n", StandardCharsets.UTF_8);
        } catch (IOException unwritable) {
            throw new UncheckedIOException(unwritable);
        }
        return transaction.execute(status -> {
            try {
                return importer.load(new LoadRequest(dataset, file, name, "12", DOWNLOADED, null));
            } catch (IOException unreadable) {
                throw new UncheckedIOException(unreadable);
            }
        });
    }

    private static List<BoundaryRow> find(MapLayer layer, double[] box, String state, String county,
                                          Boolean incorporated, double tolerance, int limit) {
        return reader.findWithinBoundingBox(layer, box[0], box[1], box[2], box[3], state, county, incorporated,
            tolerance, limit);
    }

    private static List<Object> names(List<BoundaryRow> rows) {
        return rows.stream().map(row -> row.properties().get("name")).toList();
    }

    @Test
    @DisplayName("Before V61 to V63, the layer list still answers (parcels only) and a boundary layer is empty, "
        + "without querying the missing tables")
    void whenMigrationsMissing_thenLayersStillAnswer() throws Exception {
        String bare = SCHEMA + "_bare";
        jdbc.execute("CREATE SCHEMA " + bare);
        try {
            JdbcTemplate bareJdbc = new JdbcTemplate(dataSource(bare));
            bareJdbc.execute("CREATE TABLE states (id bigint PRIMARY KEY, code varchar(2) NOT NULL, name varchar(100) NOT NULL)");
            JdbcBoundaryLayerReader bareReader = new JdbcBoundaryLayerReader(bareJdbc, new ObjectMapper());
            for (MapLayer layer : MapLayer.BOUNDARY_LAYERS) {
                assertFalse(bareReader.hasTable(layer), layer.getId());
            }
            MapLayerServiceImpl bareService = service(bareReader);

            List<MapLayerDTO> layers = bareService.getAvailableLayers();
            assertEquals(List.of("parcels"), layers.stream().map(MapLayerDTO::id).toList());

            MapLayerFeaturesDTO cities = bareService.getLayerFeatures("cities", "-80.3,25.7,-80.1,25.9", null, null, null);
            assertEquals(0, cities.count());
            assertEquals(List.of(), cities.coverage());
            assertEquals("No cities data is loaded yet", cities.message());
        } finally {
            jdbc.execute("DROP SCHEMA " + bare + " CASCADE");
        }
    }

    @Test
    @DisplayName("After the imports, each layer is listed with its coverage (states, or cities for neighborhoods), "
        + "its feature count and its load time")
    void whenLoaded_thenListedWithSummary() {
        for (MapLayer layer : MapLayer.BOUNDARY_LAYERS) {
            assertTrue(reader.hasTable(layer), layer.getId());
        }
        LayerSummary cities = reader.summary(MapLayer.CITIES);
        assertEquals(List.of("FL"), cities.coverage());
        assertEquals(2, cities.featureCount());
        assertNotNull(cities.lastLoaded());
        assertEquals(List.of("City of Miami, FL"), reader.summary(MapLayer.NEIGHBORHOODS).coverage());

        List<MapLayerDTO> layers = service.getAvailableLayers();
        assertEquals(List.of("parcels", "cities", "zips", "neighborhoods"), layers.stream().map(MapLayerDTO::id).toList());
        assertEquals(2L, layers.get(3).featureCount());
    }

    @Test
    @DisplayName("The import stores places with their kind (a CDP is not incorporated), Census coordinates in WGS 84, "
        + "valid MultiPolygons and the counties as an array")
    void whenImported_thenStoredAsPublished() {
        Map<String, Object> kendall = jdbc.queryForMap("SELECT place_type, incorporated, county_fips5s::text AS counties, "
            + "ST_SRID(geom) AS srid, GeometryType(geom) AS type, ST_IsValid(geom) AS valid, source_file "
            + "FROM place_boundaries WHERE geoid = '1236100'");
        assertEquals("CDP", kendall.get("place_type"));
        assertEquals(false, kendall.get("incorporated"));
        assertEquals("{12086}", kendall.get("counties"));
        assertEquals(4326, kendall.get("srid"));
        assertEquals("MULTIPOLYGON", kendall.get("type"));
        assertEquals(true, kendall.get("valid"));
        assertEquals("places_12.csv", kendall.get("source_file"));
        // Neighborhood area is computed from the geometry (the source gives none)
        Long area = jdbc.queryForObject("SELECT land_area_m2 FROM neighborhood_boundaries WHERE source_feature_id = '1'",
            Long.class);
        assertTrue(area > 2_000_000 && area < 4_000_000, "Brickell rectangle area " + area);
    }

    @Test
    @DisplayName("Features in a box come largest first with their properties; incorporated, county, state and limit "
        + "filter them, and a tolerance still returns MultiPolygons")
    void whenBox_thenFilteredFeatures() {
        List<BoundaryRow> all = find(MapLayer.CITIES, MIAMI_DADE, null, null, null, 0, 10);
        assertEquals(List.of("Miami", "Kendall"), names(all));
        Map<String, Object> miami = all.get(0).properties();
        assertEquals("1245000", miami.get("geoid"));
        assertEquals("CITY", miami.get("type"));
        assertEquals(true, miami.get("incorporated"));
        assertEquals("FL", miami.get("state"));
        assertEquals(List.of("12086"), miami.get("counties"));
        assertEquals("MultiPolygon", all.get(0).geometry().getType());

        assertEquals(List.of("Miami"), names(find(MapLayer.CITIES, MIAMI_DADE, null, null, true, 0, 10)));
        assertEquals(List.of("Kendall"), names(find(MapLayer.CITIES, MIAMI_DADE, null, null, false, 0, 10)));
        assertEquals(2, find(MapLayer.CITIES, MIAMI_DADE, "FL", "12086", null, 0, 10).size());
        assertTrue(find(MapLayer.CITIES, MIAMI_DADE, "AZ", null, null, 0, 10).isEmpty());
        assertTrue(find(MapLayer.CITIES, MIAMI_DADE, null, "12095", null, 0, 10).isEmpty());
        assertEquals(List.of("Miami"), names(find(MapLayer.CITIES, MIAMI_DADE, null, null, null, 0, 1)));
        assertEquals("MultiPolygon", find(MapLayer.CITIES, MIAMI_DADE, null, null, null, 0.01, 10).get(0).geometry().getType());

        Map<String, Object> zip = find(MapLayer.ZIPS, MIAMI_DADE, null, null, null, 0, 10).get(0).properties();
        assertEquals("33156", zip.get("zcta"));
        assertEquals("Census ZCTA (area approximation of the USPS ZIP code)", zip.get("kind"));

        List<BoundaryRow> neighborhoods = find(MapLayer.NEIGHBORHOODS, MIAMI_DADE, null, null, null, 0, 10);
        assertEquals(2, neighborhoods.size());
        assertEquals("miami-city", neighborhoods.get(0).properties().get("sourceKey"));
        assertEquals(MIAMI_GIS, neighborhoods.get(0).properties().get("sourceUrl"));
    }

    @Test
    @DisplayName("Coverage is the loaded states the box reaches, or the cities with a neighborhood in it; a box next "
        + "to Miami but outside its neighborhoods gets a message naming what the layer covers")
    void whenBoxOutsideData_thenNoCoverageWithMessage() {
        assertEquals(List.of("FL"), reader.coverageIn(MapLayer.CITIES, -80.3, 25.7, -80.1, 25.9));
        assertEquals(List.of(), reader.coverageIn(MapLayer.CITIES, ATLANTA[0], ATLANTA[1], ATLANTA[2], ATLANTA[3]));
        assertEquals(List.of("City of Miami, FL"),
            reader.coverageIn(MapLayer.NEIGHBORHOODS, -80.3, 25.7, -80.1, 25.9));

        MapLayerFeaturesDTO hialeah = service.getLayerFeatures("neighborhoods", "-80.33,25.84,-80.25,25.89",
            null, null, null);
        assertEquals(0, hialeah.count());
        assertEquals(List.of(), hialeah.coverage());
        assertEquals("No neighborhoods data for this area; the layer covers City of Miami, FL", hialeah.message());
        assertEquals(1, find(MapLayer.CITIES, HIALEAH, null, null, null, 0, 10).size());
    }

    @Test
    @DisplayName("A state is found by code or name in any case, a county by its FIPS code; unknown ones are empty")
    void whenStateOrCounty_thenResolved() {
        assertEquals(Optional.of("FL"), reader.stateCode("florida"));
        assertEquals(Optional.of("AZ"), reader.stateCode("az"));
        assertEquals(Optional.empty(), reader.stateCode("Atlantis"));
        assertEquals(Optional.of("FL"), reader.stateOfCounty("12086"));
        assertEquals(Optional.empty(), reader.stateOfCounty("99999"));
    }

    @Test
    @DisplayName("Importing a state again keeps each place's id, deletes the places no longer in the file and never "
        + "touches the neighborhoods of another source")
    void whenImportedAgain_thenUpsertedAndPruned() {
        long miamiId = jdbc.queryForObject("SELECT id FROM place_boundaries WHERE geoid = '1245000'", Long.class);
        try {
            LoadResult result = load(IngestionDataset.PLACES, "places_12_again.csv", PLACES_HEADER, MIAMI_PLACE);
            assertEquals(1, result.rowsRead());
            assertEquals(List.of("1245000"), jdbc.queryForList("SELECT geoid FROM place_boundaries", String.class));
            assertEquals(miamiId, jdbc.queryForObject("SELECT id FROM place_boundaries WHERE geoid = '1245000'", Long.class));

            load(IngestionDataset.NEIGHBORHOODS, "neighborhoods_orlando.csv", NEIGHBORHOODS_HEADER,
                "orlando-city,7,College Park,12,FL,12095,Orlando,1253000,City of Orlando Open Data,"
                    + "https://services5.arcgis.com/x/arcgis/rest/services/OrlandoPoliticalNeighborhoods/FeatureServer/0,"
                    + "2026-11-29,\"POLYGON((-81.40 28.56, -81.38 28.56, -81.38 28.58, -81.40 28.58, -81.40 28.56))\"");
            assertEquals(List.of("City of Miami, FL", "City of Orlando, FL"),
                reader.summary(MapLayer.NEIGHBORHOODS).coverage());
            assertEquals(3L, reader.summary(MapLayer.NEIGHBORHOODS).featureCount());
        } finally {
            load(IngestionDataset.PLACES, "places_12.csv", PLACES_HEADER, MIAMI_PLACE, KENDALL_PLACE);
            jdbc.update("DELETE FROM neighborhood_boundaries WHERE source_key = 'orlando-city'");
        }
    }
}

package com.geointelli.ai.property.service.repository;

import static org.assertj.core.api.Assertions.assertThat;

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
import org.locationtech.jts.geom.Geometry;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

import com.geointelli.ai.property.service.dto.SearchSuggestionsDTO;
import com.geointelli.ai.property.service.dto.SearchSuggestionsDTO.AddressSuggestionDTO;
import com.geointelli.ai.property.service.dto.SearchSuggestionsDTO.PlaceSuggestionDTO;
import com.geointelli.ai.property.service.enums.PlaceType;
import com.geointelli.ai.property.service.service.PlaceSearchIndexService.RefreshResult;
import com.geointelli.ai.property.service.service.impl.PlaceSearchIndexServiceImpl;
import com.geointelli.ai.property.service.service.impl.SearchSuggestionServiceImpl;

/**
 * Opt-in checks of the unified map search of SCRUM-219 ({@link JdbcPlaceSearchReader}, migration V64) on a real
 * PostgreSQL + PostGIS database, through the real index and suggestion services. Same rules as
 * BoundaryLayerDatabaseTest: schemas of its own on a dedicated local test database whose name ends with _test,
 * dropped afterwards; never the application's database. pg_trgm (V26) is created in a third schema of its own when the
 * database has none, and dropped with it.
 * Fixture: Florida (with properties), California, Louisiana and Virginia; two Orange counties, a parish and Virginia's
 * independent cities; Miami, Miami Beach, Miami Shores (no property), Kendall (a census designated place), Florida City
 * and Orange City; seven ZIP areas (in Miami, in Miami Beach, in no place, in a county without outline, and three whose
 * interior point lies in no place: around Florida City, over the edge of Miami, touching Kendall by a corner); Little
 * Havana; four addresses.
 */
@EnabledIfEnvironmentVariable(named = "ENVIRONMENTAL_TEST_DB_URL", matches = ".+")
class PlaceSearchDatabaseTest {

    private static final String SCHEMA = "place_search_test_" + UUID.randomUUID().toString().replace("-", "");
    /** A second schema without the boundary tables of V61 to V63, and first without V64 itself. */
    private static final String BARE_SCHEMA = SCHEMA + "_bare";
    /** Where pg_trgm goes when the database has none, visible from both schemas. */
    private static final String EXTENSION_SCHEMA = SCHEMA + "_ext";
    private static final Path MIGRATIONS = Path.of("src/main/resources/db/migration");

    private static JdbcTemplate jdbc;
    private static JdbcTemplate bare;
    private static JdbcPlaceSearchReader reader;
    private static PlaceSearchIndexServiceImpl index;
    private static SearchSuggestionServiceImpl search;
    private static RefreshResult firstBuild;

    @BeforeAll
    static void prepare() throws Exception {
        String url = System.getenv("ENVIRONMENTAL_TEST_DB_URL");
        if (!url.matches("jdbc:postgresql://(localhost|127\\.0\\.0\\.1):[0-9]+/[A-Za-z0-9_]+_test")) {
            throw new IllegalStateException("Only a dedicated local database whose name ends with _test is allowed");
        }
        jdbc = schema(url, SCHEMA);
        bare = schema(url, BARE_SCHEMA);
        jdbc.execute("CREATE SCHEMA " + EXTENSION_SCHEMA);
        // V26, in a schema of its own so the test leaves nothing behind
        jdbc.execute("CREATE EXTENSION IF NOT EXISTS pg_trgm SCHEMA " + EXTENSION_SCHEMA);
        for (JdbcTemplate db : List.of(jdbc, bare)) {
            baseTables(db);
            migrate(db, "V56__add_state_boundaries.sql", "V58__add_county_boundaries.sql");
            boundaries(db);
        }
        migrate(jdbc, "V61__add_place_boundaries.sql", "V62__add_zcta_boundaries.sql",
                "V63__add_neighborhood_boundaries.sql", "V64__add_place_search_index.sql");
        migrate(jdbc, "V64__add_place_search_index.sql");    // applying it again changes nothing

        reader = new JdbcPlaceSearchReader(jdbc);
        index = new PlaceSearchIndexServiceImpl(reader, new DataSourceTransactionManager(jdbc.getDataSource()));
        search = new SearchSuggestionServiceImpl(reader);

        place("1245000", "Miami", "Miami city", "CITY", -80.32, 25.71, -80.20, 25.86);
        place("1245025", "Miami Beach", "Miami Beach city", "CITY", -80.15, 25.76, -80.11, 25.87);
        place("1245100", "Miami Shores", "Miami Shores village", "VILLAGE", -80.60, 25.86, -80.30, 25.95);
        place("1236100", "Kendall", "Kendall CDP", "CDP", -80.45, 25.62, -80.33, 25.71);
        place("1222660", "Florida City", "Florida City city", "CITY", -80.50, 25.43, -80.46, 25.46);
        place("1252025", "Orange City", "Orange City city", "CITY", -81.32, 28.92, -81.27, 28.96);
        zip("33139", -80.145, 25.765, -80.115, 25.80);
        zip("33130", -80.22, 25.76, -80.20, 25.78);
        zip("33187", -80.60, 25.55, -80.50, 25.62);
        zip("33301", -80.20, 26.10, -80.10, 26.15);    // in Broward, which has no outline
        // interior points in no place: around Florida City (1 % of the ZIP, all of the city), a third of it over the
        // edge of Miami, a corner touching Kendall (under 1 % of both)
        zip("33034", -80.90, 25.20, -80.45, 25.47);
        zip("33054", -80.44, 25.80, -80.26, 25.85);
        zip("33056", -80.60, 25.70, -80.44, 25.80);
        jdbc.update("""
                INSERT INTO neighborhood_boundaries (source_key, source_feature_id, name, state_fips, state_code,
                    county_fips5s, municipality, municipality_geoid, land_area_m2, geom, source, source_url, vintage,
                    source_file)
                VALUES ('miami-city', '33', 'Little Havana', '12', 'FL', '{12086}', 'Miami', '1245000', 1000,
                    ST_Multi(ST_MakeEnvelope(-80.24, 25.76, -80.21, 25.78, 4326)), 'City of Miami GIS',
                    'https://gis.miami.gov/', '2024', 'miami.csv')""");

        firstBuild = index.refresh();
    }

    @AfterAll
    static void cleanup() {
        // the schemas are generated here, never supplied by a caller; the database URL is checked above.
        if (jdbc != null) jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
        if (bare != null) bare.execute("DROP SCHEMA " + BARE_SCHEMA + " CASCADE");
        if (jdbc != null) jdbc.execute("DROP SCHEMA IF EXISTS " + EXTENSION_SCHEMA + " CASCADE");
    }

    private static JdbcTemplate schema(String url, String schema) throws Exception {
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setUrl(url);
        dataSource.setUser(System.getenv("DB_USER"));
        dataSource.setPassword(System.getenv("DB_PASSWORD"));
        try (Connection connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + schema);
        }
        // PostGIS lives in public.
        dataSource.setCurrentSchema(schema + "," + EXTENSION_SCHEMA + ",public");
        return new JdbcTemplate(dataSource);
    }

    private static void migrate(JdbcTemplate db, String... files) throws Exception {
        for (String file : files) db.execute(Files.readString(MIGRATIONS.resolve(file)));
    }

    /** states and counties as V10 and V42 leave them, our properties, their parcels and addresses. */
    private static void baseTables(JdbcTemplate db) {
        db.execute("CREATE TABLE states (id bigint PRIMARY KEY, code varchar(2) NOT NULL, name varchar(100) NOT NULL)");
        db.execute("""
                CREATE TABLE counties (id bigint PRIMARY KEY, state_id bigint NOT NULL REFERENCES states(id),
                    name varchar(100) NOT NULL, fips_code char(5))""");
        db.execute("CREATE TABLE properties (id bigint PRIMARY KEY, county_id bigint)");
        db.execute("""
                CREATE TABLE parcels (id bigint PRIMARY KEY, property_id bigint,
                    geom geometry(MultiPolygon, 4326))""");
        db.execute("""
                CREATE TABLE addresses (id bigint PRIMARY KEY, property_id bigint, address varchar(255),
                    street_number integer NOT NULL, city varchar(255), zip varchar(255))""");
        db.execute("INSERT INTO states VALUES (1, 'FL', 'Florida'), (2, 'CA', 'California'), (3, 'LA', 'Louisiana'),"
                + " (4, 'VA', 'Virginia')");
        db.execute("""
                INSERT INTO counties VALUES (10, 1, 'Miami-Dade', '12086'), (11, 1, 'Orange', '12095'),
                    (12, 2, 'Orange', '06059'), (13, 3, 'St. Bernard', '22087'), (14, 4, 'Richmond city', '51760'),
                    (15, 4, 'Richmond County', '51159'), (16, 4, 'Alexandria', '51510'),
                    (17, 1, 'Broward', '12011')""");
        db.execute("INSERT INTO properties VALUES (1, 10), (2, 10), (3, 10), (4, 11)");
        db.execute("""
                INSERT INTO parcels VALUES
                    (1, 1, ST_Multi(ST_MakeEnvelope(-80.215, 25.765, -80.214, 25.766, 4326))),
                    (2, 2, ST_Multi(ST_MakeEnvelope(-80.130, 25.780, -80.129, 25.781, 4326))),
                    (3, 3, ST_Multi(ST_MakeEnvelope(-80.480, 25.440, -80.479, 25.441, 4326))),
                    (4, 4, ST_Multi(ST_MakeEnvelope(-81.300, 28.940, -81.299, 28.941, 4326)))""");
        db.execute("""
                INSERT INTO addresses VALUES
                    (1, 1, '1421 BRICKELL AVE, Miami, FL 33131-0000', 1421, 'Miami', '33131-0000'),
                    (2, 2, '1421 BARACOA AVE, Coral Gables, FL 33146-0000', 1421, 'Coral Gables', '33146-0000'),
                    (3, 3, '1395 BRICKELL AVE, Miami, FL 33131-0000', 1395, 'Miami', '33131-0000'),
                    (4, 4, '1421 ALTON RD, Miami Beach, FL 33139-0000', 1421, 'Miami Beach', '33139-0000')""");
    }

    /** Applied after V56 and V58: the outlines. Broward keeps none. */
    private static void boundaries(JdbcTemplate db) {
        db.execute("""
                UPDATE states s SET boundary = ST_Multi(ST_MakeEnvelope(v.x1, v.y1, v.x2, v.y2, 4326))
                FROM (VALUES ('FL', -87.6, 24.5, -80.0, 31.0), ('CA', -124.4, 32.5, -114.1, 42.0),
                             ('LA', -94.0, 28.9, -88.8, 33.0), ('VA', -83.7, 36.5, -75.2, 39.5))
                    AS v(code, x1, y1, x2, y2)
                WHERE s.code = v.code""");
        db.execute("""
                UPDATE counties c SET boundary = ST_Multi(ST_MakeEnvelope(v.x1, v.y1, v.x2, v.y2, 4326))
                FROM (VALUES ('12086', -80.9, 25.1, -80.1, 25.98), ('12095', -81.66, 28.35, -80.86, 28.79),
                             ('06059', -118.12, 33.38, -117.41, 33.95), ('22087', -89.9, 29.6, -89.2, 30.1),
                             ('51760', -77.6, 37.45, -77.38, 37.6), ('51159', -76.95, 37.8, -76.5, 38.1),
                             ('51510', -77.15, 38.78, -77.03, 38.85)) AS v(fips, x1, y1, x2, y2)
                WHERE c.fips_code = v.fips""");
    }

    private static void place(String geoid, String name, String fullName, String type, double minLng, double minLat,
                              double maxLng, double maxLat) {
        jdbc.update("""
                INSERT INTO place_boundaries (geoid, state_fips, state_code, name, full_name, place_type, incorporated,
                    county_fips5s, land_area_m2, water_area_m2, geom, source, source_url, vintage, source_file)
                VALUES (?, '12', 'FL', ?, ?, ?, ?, '{12086}', 1000, 0, ST_Multi(ST_MakeEnvelope(?, ?, ?, ?, 4326)),
                    'Census', 'https://www2.census.gov/', '2024', 'florida.csv')""",
                geoid, name, fullName, type, !type.equals("CDP"), minLng, minLat, maxLng, maxLat);
    }

    private static void zip(String zcta, double minLng, double minLat, double maxLng, double maxLat) {
        jdbc.update("""
                INSERT INTO zcta_boundaries (zcta, state_fips, state_code, county_fips5s, land_area_m2, water_area_m2,
                    geom, source, source_url, vintage, source_file)
                VALUES (?, '12', 'FL', '{12086}', 1000, 0, ST_Multi(ST_MakeEnvelope(?, ?, ?, ?, 4326)), 'Census',
                    'https://www2.census.gov/', '2020', 'zcta.csv')""", zcta, minLng, minLat, maxLng, maxLat);
    }

    private static List<String> ids(SearchSuggestionsDTO result) {
        return result.getPlaces().stream().map(PlaceSuggestionDTO::getId).toList();
    }

    private static PlaceSuggestionDTO first(String query) {
        return search.suggest(query).getPlaces().get(0);
    }

    private static Map<String, Object> row(String type, String id) {
        return jdbc.queryForMap("SELECT * FROM place_search_index WHERE place_type = ? AND place_id = ?", type, id);
    }

    @Test
    @DisplayName("Rebuild: every state, county with a FIPS code, place, ZIP area and neighborhood once; a second "
            + "rebuild gives the same rows")
    void rebuild() {
        Map<PlaceType, Integer> expected = Map.of(PlaceType.STATE, 4, PlaceType.COUNTY, 8, PlaceType.CITY, 6,
                PlaceType.ZIP, 7, PlaceType.NEIGHBORHOOD, 1);
        assertThat(firstBuild.rebuilt()).isTrue();
        assertThat(firstBuild.rows()).isEqualTo(expected);
        assertThat(index.refresh().rows()).isEqualTo(expected);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM place_search_index", Integer.class)).isEqualTo(26);
        // a bulk rebuild must not leave its entries in the GIN pending list, which every search would read
        for (String index : List.of("idx_place_search_index_name_trgm", "idx_place_search_index_alt_trgm")) {
            assertThat(jdbc.queryForObject(
                    "SELECT array_to_string(reloptions, ',') FROM pg_class WHERE oid = to_regclass(?)", String.class,
                    index)).isEqualTo("fastupdate=off");
        }
    }

    @Test
    @DisplayName("Labels: the county's Census kind, communities for census designated places, a ZIP's place or "
            + "county, a neighborhood's city")
    void labels() {
        assertThat(row("COUNTY", "12086")).containsEntry("label", "Miami-Dade County, FL")
                .containsEntry("search_name", "miami dade").containsEntry("search_alt", "miami dade county");
        assertThat(row("COUNTY", "22087")).containsEntry("label", "St. Bernard Parish, LA")
                .containsEntry("search_name", "saint bernard");
        assertThat(row("COUNTY", "51760").get("label")).isEqualTo("Richmond city, VA");
        assertThat(row("COUNTY", "51159").get("label")).isEqualTo("Richmond County, VA");
        assertThat(row("COUNTY", "51510").get("label")).isEqualTo("Alexandria city, VA");
        assertThat(row("STATE", "FL")).containsEntry("label", "Florida").containsEntry("search_alt", "fl");
        assertThat(row("CITY", "1236100").get("label")).isEqualTo("Kendall (community), FL");
        assertThat(row("CITY", "1245100").get("label")).isEqualTo("Miami Shores, FL");
        assertThat(row("ZIP", "33139").get("label")).isEqualTo("33139 (Miami Beach, FL)");
        assertThat(row("ZIP", "33130").get("label")).isEqualTo("33130 (Miami, FL)");
        assertThat(row("ZIP", "33187").get("label")).isEqualTo("33187 (Miami-Dade County, FL)");
        assertThat(row("ZIP", "33301").get("label")).isEqualTo("ZIP 33301, FL");
        // interior point in no place: the town that is a real part of the ZIP, never a sliver of a neighbour
        assertThat(row("ZIP", "33034").get("label")).isEqualTo("33034 (Florida City, FL)");
        assertThat(row("ZIP", "33054").get("label")).isEqualTo("33054 (Miami, FL)");
        assertThat(row("ZIP", "33056").get("label")).isEqualTo("33056 (Miami-Dade County, FL)");
        assertThat(row("NEIGHBORHOOD", jdbc.queryForObject("SELECT CAST(id AS text) FROM neighborhood_boundaries",
                String.class)).get("label")).isEqualTo("Little Havana, Miami, FL");
    }

    @Test
    @DisplayName("Has data: a county or state with properties; any other place holding a parcel's interior point")
    void hasData() {
        assertThat(row("STATE", "FL")).containsEntry("has_data", true).containsEntry("state_has_data", true);
        assertThat(row("STATE", "CA")).containsEntry("has_data", false);
        assertThat(row("COUNTY", "12095")).containsEntry("has_data", true);
        assertThat(row("COUNTY", "06059")).containsEntry("has_data", false).containsEntry("state_has_data", false);
        assertThat(row("CITY", "1245000")).containsEntry("has_data", true);
        assertThat(row("CITY", "1245100")).containsEntry("has_data", false).containsEntry("state_has_data", true);
        assertThat(row("CITY", "1236100")).containsEntry("has_data", false);
        assertThat(row("ZIP", "33139")).containsEntry("has_data", true);
        assertThat(row("ZIP", "33187")).containsEntry("has_data", false);
        // no outline: no box, and searchable all the same
        assertThat(row("COUNTY", "12011")).containsEntry("min_lng", null).containsEntry("area_km2", null);
        assertThat(first("broward").getBbox()).isNull();
    }

    @Test
    @DisplayName("Five digits put that ZIP first; two letters that state; a name finds the state before its cities")
    void shapeOfTheInput() {
        PlaceSuggestionDTO zip = first("33139");
        assertThat(zip.getType()).isEqualTo("ZIP");
        assertThat(zip.getId()).isEqualTo("33139");
        assertThat(zip.getBbox()).containsExactly(-80.145, 25.765, -80.115, 25.8);
        assertThat(zip.isHasData()).isTrue();
        assertThat(ids(search.suggest("331"))).containsExactlyInAnyOrder("33139", "33130", "33187");

        assertThat(first("fl").getId()).isEqualTo("FL");
        assertThat(first("FL").getType()).isEqualTo("STATE");
        assertThat(ids(search.suggest("Florida"))).startsWith("FL", "1222660");
        assertThat(first("ca").getLabel()).isEqualTo("California");
    }

    @Test
    @DisplayName("A leading house number puts addresses first: the address starting with the input first, then "
            + "similar ones of the same number")
    void addresses() {
        SearchSuggestionsDTO result = search.suggest("1421 bri");

        assertThat(result.getFirstGroup()).isEqualTo(SearchSuggestionsDTO.ADDRESSES);
        assertThat(result.getAddresses().get(0)).isEqualTo(
                new AddressSuggestionDTO(1L, "1421 BRICKELL AVE, Miami, FL 33131"));
        assertThat(result.getAddresses()).extracting(AddressSuggestionDTO::getPropertyId).doesNotContain(3L);
        assertThat(result.getPlaces()).isEmpty();
        assertThat(search.suggest("1395 brickell ave").getAddresses())
                .containsExactly(new AddressSuggestionDTO(3L, "1395 BRICKELL AVE, Miami, FL 33131"));
        // a name alone never searches the addresses
        assertThat(search.suggest("brickell").getAddresses()).isEmpty();
        assertThat(search.suggest("brickell").getFirstGroup()).isEqualTo(SearchSuggestionsDTO.PLACES);
    }

    @Test
    @DisplayName("orange: both Orange counties, each with its state; the one in a state with data first")
    void sameNameInTwoStates() {
        SearchSuggestionsDTO orange = search.suggest("orange");
        assertThat(ids(orange)).containsExactly("12095", "1252025", "06059");
        assertThat(orange.getPlaces()).extracting(PlaceSuggestionDTO::getLabel)
                .containsExactly("Orange County, FL", "Orange City, FL", "Orange County, CA");
        assertThat(orange.getPlaces().get(0).getCounties()).containsExactly("12095");
        // the counties' names with their kind start with it; Orange City may only resemble it, so it comes after
        assertThat(ids(search.suggest("Orange County"))).startsWith("12095", "06059");
        assertThat(ids(search.suggest("orange co"))).startsWith("12095", "06059");
    }

    @Test
    @DisplayName("Prefix before word, places with data before larger ones, typos and abbreviations")
    void ranking() {
        // Miami Shores is larger than Miami Beach but has no property
        assertThat(ids(search.suggest("mia"))).containsExactly("12086", "1245000", "1245025", "1245100");
        assertThat(ids(search.suggest("miami"))).startsWith("1245000");
        assertThat(ids(search.suggest("dade"))).containsExactly("12086");
        assertThat(ids(search.suggest("beach"))).containsExactly("1245025");
        assertThat(ids(search.suggest("miama"))).contains("1245000");
        assertThat(ids(search.suggest("miami-dade"))).startsWith("12086");
        assertThat(first("St Bernard").getLabel()).isEqualTo("St. Bernard Parish, LA");
        assertThat(first("saint bernard").getId()).isEqualTo("22087");
        assertThat(ids(search.suggest("richmond"))).containsExactlyInAnyOrder("51760", "51159");
        assertThat(first("kendall").getLabel()).isEqualTo("Kendall (community), FL");
        PlaceSuggestionDTO havana = first("little hav");
        assertThat(havana.getType()).isEqualTo("NEIGHBORHOOD");
        assertThat(havana.getLabel()).isEqualTo("Little Havana, Miami, FL");
        assertThat(havana.isHasData()).isTrue();
        assertThat(search.suggest("zzzz").getPlaces()).isEmpty();
    }

    @Test
    @DisplayName("Outlines and county ids for the property search's place filter")
    void outlines() {
        Geometry zip = reader.outline(PlaceType.ZIP, "33139").orElseThrow();
        assertThat(zip.getGeometryType()).isEqualTo("MultiPolygon");
        assertThat(zip.getSRID()).isEqualTo(4326);
        assertThat(zip.getEnvelopeInternal().getMinX()).isEqualTo(-80.145);
        assertThat(reader.outline(PlaceType.CITY, "1245000")).isPresent();
        String havana = jdbc.queryForObject("SELECT CAST(id AS text) FROM neighborhood_boundaries", String.class);
        assertThat(reader.outline(PlaceType.NEIGHBORHOOD, havana)).isPresent();
        assertThat(reader.outline(PlaceType.CITY, "1299999")).isEmpty();
        assertThat(reader.countyId("12086")).contains(10L);
        assertThat(reader.countyId("99999")).isEmpty();
        assertThat(reader.countyIdsOfState(1)).containsExactly(10L, 11L, 17L);
        assertThat(reader.countyIdsOfState(99)).isEmpty();
    }

    @Test
    @DisplayName("Without V64 nothing is rebuilt and only addresses are searched; without V61 to V63 the index has "
            + "states and counties only")
    void missingTables() throws Exception {
        JdbcPlaceSearchReader bareReader = new JdbcPlaceSearchReader(bare);
        PlaceSearchIndexServiceImpl bareIndex = new PlaceSearchIndexServiceImpl(bareReader,
                new DataSourceTransactionManager(bare.getDataSource()));
        SearchSuggestionServiceImpl bareSearch = new SearchSuggestionServiceImpl(bareReader);

        assertThat(bareIndex.refresh().rebuilt()).isFalse();
        assertThat(bareSearch.suggest("orange").getPlaces()).isEmpty();
        assertThat(bareSearch.suggest("1421 bri").getAddresses()).isNotEmpty();

        migrate(bare, "V64__add_place_search_index.sql");
        assertThat(bareIndex.refresh().rows()).isEqualTo(Map.of(PlaceType.STATE, 4, PlaceType.COUNTY, 8));
        assertThat(ids(bareSearch.suggest("orange"))).containsExactly("12095", "06059");
    }
}

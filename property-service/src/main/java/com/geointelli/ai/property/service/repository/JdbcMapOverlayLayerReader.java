package com.geointelli.ai.property.service.repository;

import java.math.BigDecimal;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.geointelli.ai.property.service.dto.GeometryDTO;
import com.geointelli.ai.property.service.enums.MapLayer;
import com.geointelli.ai.property.service.repository.BoundaryLayerReader.BoundaryRow;
import com.geointelli.ai.property.service.repository.BoundaryLayerReader.LayerSummary;

import lombok.RequiredArgsConstructor;

/**
 * JdbcTemplate implementation of {@link MapOverlayLayerReader} over the V76 tables and the county crime
 * scores of V54. Same conventions as {@link JdbcReferenceLayerReader}: the box uses the GiST index ({@code &&}) then
 * {@code ST_Intersects}; outlines and lines are simplified in SQL when a tolerance is given; GeoJSON has 5 decimals;
 * coverage is the loaded counties the box reaches. Table and column names are constants; every value is a bind
 * parameter.
 * <p>
 * The two-level layers ({@code crime}, {@code building-permits}) return the counties first and then the cities, so a
 * map drawing them in order shows the city figures on top of their county. A county feature's id is its five-digit
 * FIPS code and a city's its seven-digit Census GEOID, so the two never collide.
 */
@Repository
@RequiredArgsConstructor
public class JdbcMapOverlayLayerReader implements MapOverlayLayerReader {

    private static final int DECIMALS = 5;

    /** The bounding box, first parameters of every feature query. */
    private static final String BOX = "box AS (SELECT ST_MakeEnvelope(?, ?, ?, ?, 4326) AS g)";

    /** Outline or line as GeoJSON, simplified when the two tolerance parameters are positive. */
    private static final String SIMPLIFIED = "ST_AsGeoJSON(ST_Multi(CASE WHEN CAST(? AS double precision) > 0 "
            + "THEN ST_SimplifyPreserveTopology(%1$s, ?) ELSE %1$s END), " + DECIMALS + ")";

    /** Optional county filter (two parameters). */
    private static final String COUNTY_FILTER = "(CAST(? AS varchar) IS NULL OR %s = ?)";

    /**
     * Crime. Counties: the newest crime score of each county with an outline. Cities: the newest year of each city
     * reported for all 12 months, or its newest year when none is complete (monthsReported says so). Parameters: box,
     * tolerance x2, county x2, tolerance x2, county x2, limit.
     */
    private static final String CRIME = """
            WITH %1$s
            SELECT * FROM (
                SELECT 0 AS lvl, CAST(c.fips_code AS bigint) AS fid, 'COUNTY' AS level, c.fips_code AS county,
                       c.name AS name, CAST(NULL AS varchar) AS place_geoid,
                       s.score, s.rating_label, s.source_value, s.source_scale, s.method_version,
                       CAST(NULL AS numeric) AS incidents_per_1000, CAST(NULL AS integer) AS incident_count,
                       CAST(NULL AS integer) AS population, CAST(NULL AS integer) AS months_reported,
                       s.data_year, s.source_name AS source, s.source_url, %2$s AS geojson, ST_Area(c.boundary) AS area
                FROM box
                CROSS JOIN counties c
                JOIN LATERAL (SELECT * FROM county_crime_scores x WHERE x.county_id = c.id
                              ORDER BY x.data_year DESC, x.collected_on DESC, x.id DESC LIMIT 1) s ON true
                WHERE c.fips_code IS NOT NULL AND c.boundary && box.g AND ST_Intersects(c.boundary, box.g)
                  AND %3$s
                UNION ALL
                SELECT 1, CAST(p.geoid AS bigint), 'CITY', p.county_fips5s[1], p.name, p.geoid,
                       NULL, NULL, NULL, NULL, NULL,
                       r.incidents_per_1000, r.incident_count, r.population, r.months_reported,
                       r.data_year, r.source, r.source_url, %4$s, ST_Area(p.geom)
                FROM box
                CROSS JOIN place_boundaries p
                JOIN LATERAL (SELECT * FROM place_crime_rates x WHERE x.place_geoid = p.geoid
                              ORDER BY (x.months_reported = 12) DESC, x.data_year DESC LIMIT 1) r ON true
                WHERE p.geom && box.g AND ST_Intersects(p.geom, box.g)
                  AND (CAST(? AS varchar) IS NULL OR CAST(? AS varchar) = ANY (p.county_fips5s))
            ) f
            ORDER BY lvl, area DESC, fid
            LIMIT ?
            """.formatted(BOX, SIMPLIFIED.formatted("c.boundary"), COUNTY_FILTER.formatted("c.fips_code"),
                SIMPLIFIED.formatted("p.geom"));

    /**
     * New housing authorized in the newest 12 months of each state and level: each state is loaded on its own, and
     * the county file and the place file separately, so each has its own newest month (one newest month over every
     * state would leave out a state loaded up to an older month). Cities are the survey places linked to a Census
     * place. Parameters: box, tolerance x2, county x2, tolerance x2, county x2, limit.
     */
    private static final String BUILDING_PERMITS = """
            WITH %1$s,
            newest AS (SELECT state_fips, geography_level, max(period_month) AS last FROM building_permit_counts
                       GROUP BY state_fips, geography_level),
            sums AS (
                SELECT b.geography_level,
                       CASE WHEN b.geography_level = 'COUNTY' THEN b.county_fips5 ELSE b.place_geoid END AS area_key,
                       sum(b.units_total) AS units, sum(b.units_1_unit) AS single_family_units,
                       sum(b.units_2_units + b.units_3_4_units) AS small_multifamily_units,
                       sum(b.units_5_plus_units) AS large_multifamily_units, sum(b.value_total) AS construction_value,
                       count(DISTINCT b.period_month) AS months, count(*) FILTER (WHERE b.imputed) AS imputed_rows,
                       min(b.period_month) AS period_start, max(b.period_month) AS period_end
                FROM building_permit_counts b
                JOIN newest n ON n.state_fips = b.state_fips AND n.geography_level = b.geography_level
                WHERE b.period_month > n.last - INTERVAL '12 months'
                  AND (b.geography_level = 'COUNTY' OR b.place_geoid IS NOT NULL)
                GROUP BY 1, 2)
            SELECT * FROM (
                SELECT 0 AS lvl, CAST(c.fips_code AS bigint) AS fid, 'COUNTY' AS level, c.fips_code AS county,
                       c.name AS name, CAST(NULL AS varchar) AS place_geoid, s.*, %2$s AS geojson,
                       ST_Area(c.boundary) AS area
                FROM box
                CROSS JOIN counties c
                JOIN sums s ON s.geography_level = 'COUNTY' AND s.area_key = c.fips_code
                WHERE c.boundary && box.g AND ST_Intersects(c.boundary, box.g) AND %3$s
                UNION ALL
                SELECT 1, CAST(p.geoid AS bigint), 'CITY', p.county_fips5s[1], p.name, p.geoid, s.*, %4$s,
                       ST_Area(p.geom)
                FROM box
                CROSS JOIN place_boundaries p
                JOIN sums s ON s.geography_level = 'PLACE' AND s.area_key = p.geoid
                WHERE p.geom && box.g AND ST_Intersects(p.geom, box.g)
                  AND (CAST(? AS varchar) IS NULL OR CAST(? AS varchar) = ANY (p.county_fips5s))
            ) f
            ORDER BY lvl, area DESC, fid
            LIMIT ?
            """.formatted(BOX, SIMPLIFIED.formatted("c.boundary"), COUNTY_FILTER.formatted("c.fips_code"),
                SIMPLIFIED.formatted("p.geom"));

    /** New-construction permits placed on their parcel, newest first. Parameters: box, county x2, limit. */
    private static final String DEVELOPMENT_PERMITS = """
            WITH %1$s
            SELECT d.id, d.county_fips5, d.source_key, d.permit_number, d.issued_on, d.residential_commercial,
                   d.proposed_use, d.work_description, d.estimated_value, d.square_feet, d.units, d.floors, d.address,
                   d.city, d.completed_on, d.property_id, ST_AsGeoJSON(d.geom, %2$d) AS geojson
            FROM box
            CROSS JOIN development_permits d
            WHERE d.is_new_construction AND d.geom && box.g AND ST_Intersects(d.geom, box.g) AND %3$s
            ORDER BY d.issued_on DESC, d.id
            LIMIT ?
            """.formatted(BOX, DECIMALS, COUNTY_FILTER.formatted("d.county_fips5"));

    /** Rail stations first, then bus stops. */
    private static final String MODE_ORDER = "CASE %s WHEN 'METRORAIL' THEN 0 WHEN 'COMMUTER_RAIL' THEN 1 "
            + "WHEN 'METROMOVER' THEN 2 ELSE 3 END";

    /** Active stops and stations. Parameters: box, county x2, limit. */
    private static final String TRANSIT_STOPS = """
            WITH %1$s
            SELECT t.id, t.county_fips5, t.source_key, t.mode, t.source_stop_id, t.name, t.municipality,
                   t.wheelchair_accessible, t.shelters, t.benches, ST_AsGeoJSON(t.geom, %2$d) AS geojson
            FROM box
            CROSS JOIN transit_stops t
            WHERE t.is_active AND t.geom && box.g AND ST_Intersects(t.geom, box.g) AND %3$s
            ORDER BY %4$s, t.name, t.id
            LIMIT ?
            """.formatted(BOX, DECIMALS, COUNTY_FILTER.formatted("t.county_fips5"), MODE_ORDER.formatted("t.mode"));

    /** Routes and rail lines, rail first, then the longest. Parameters: box, tolerance x2, county x2, limit. */
    private static final String TRANSIT_ROUTES = """
            WITH %1$s
            SELECT t.id, t.county_fips5, t.source_key, t.mode, t.source_route_id, t.short_name, t.name,
                   %2$s AS geojson
            FROM box
            CROSS JOIN transit_routes t
            WHERE t.geom && box.g AND ST_Intersects(t.geom, box.g) AND %3$s
            ORDER BY %4$s, ST_Length(t.geom) DESC, t.id
            LIMIT ?
            """.formatted(BOX, SIMPLIFIED.formatted("t.geom"), COUNTY_FILTER.formatted("t.county_fips5"),
                MODE_ORDER.formatted("t.mode"));

    /** Label of a county, as for the hazard and school layers. */
    private static final String COUNTY_LABEL = "COALESCE(c.name || ', ' || st.code, l.fips5)";

    private static final String COUNTY_NAMES = """
            LEFT JOIN counties c ON c.fips_code = l.fips5
            LEFT JOIN states st ON st.id = c.state_id
            """;

    /** Per county: features and newest load. Crime: the county's score plus its cities with a rate. */
    private static final String CRIME_SUMMARY = """
            SELECT fips5, sum(n) AS features, max(t) AS last_loaded FROM (
                SELECT c.fips_code AS fips5, 1 AS n, CAST(max(s.updated_at) AS timestamptz) AS t
                FROM county_crime_scores s JOIN counties c ON c.id = s.county_id
                WHERE c.fips_code IS NOT NULL AND c.boundary IS NOT NULL
                GROUP BY c.fips_code
                UNION ALL
                SELECT p.county_fips5s[1], count(DISTINCT p.geoid), max(r.loaded_at)
                FROM place_crime_rates r JOIN place_boundaries p ON p.geoid = r.place_geoid
                GROUP BY 1) x
            GROUP BY fips5
            """;

    /** Building permits: the county row plus the linked cities of the county. */
    private static final String PERMIT_COUNT_SUMMARY = """
            SELECT county_fips5 AS fips5,
                   count(DISTINCT CASE WHEN geography_level = 'COUNTY' THEN county_fips5 ELSE place_geoid END)
                       AS features,
                   max(loaded_at) AS last_loaded
            FROM building_permit_counts
            WHERE geography_level = 'COUNTY' OR place_geoid IS NOT NULL
            GROUP BY county_fips5
            """;

    private static final String DEVELOPMENT_SUMMARY = "SELECT county_fips5 AS fips5, count(*) AS features, "
            + "max(loaded_at) AS last_loaded FROM development_permits WHERE is_new_construction AND geom IS NOT NULL "
            + "GROUP BY county_fips5";

    private static final String STOP_SUMMARY = "SELECT county_fips5 AS fips5, count(*) AS features, "
            + "max(loaded_at) AS last_loaded FROM transit_stops WHERE is_active GROUP BY county_fips5";

    private static final String ROUTE_SUMMARY = "SELECT county_fips5 AS fips5, count(*) AS features, "
            + "max(loaded_at) AS last_loaded FROM transit_routes GROUP BY county_fips5";

    private static final String SUMMARY = "SELECT COALESCE(array_agg(" + COUNTY_LABEL + " ORDER BY " + COUNTY_LABEL
            + "), ARRAY[]::text[]) AS areas, COALESCE(sum(l.features), 0) AS features, "
            + "max(l.last_loaded) AS last_loaded FROM (%s) l " + COUNTY_NAMES;

    /**
     * The loaded counties (list {@code l}) the box reaches: through the county outline when there is one, otherwise
     * through the layer's own rows ({@code %2$s}, columns fips5 and geom). Parameters: box x3.
     */
    private static final String COVERAGE = """
            SELECT %3$s AS area FROM (%1$s) l
            %4$s
            WHERE CASE WHEN c.boundary IS NOT NULL
                       THEN c.boundary && ST_MakeEnvelope(?, ?, ?, ?, 4326)
                            AND ST_Intersects(c.boundary, ST_MakeEnvelope(?, ?, ?, ?, 4326))
                       ELSE EXISTS (SELECT 1 FROM %2$s x WHERE x.fips5 = l.fips5
                                    AND x.geom && ST_MakeEnvelope(?, ?, ?, ?, 4326)) END
            ORDER BY area
            """;

    private static final String TABLE_EXISTS = "SELECT to_regclass(?) IS NOT NULL";

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    @Override
    public List<BoundaryRow> findWithinBoundingBox(MapLayer layer, double minLng, double minLat, double maxLng,
                                                   double maxLat, String countyFips5, double toleranceDegrees,
                                                   int limit) {
        List<Object> args = new ArrayList<>(List.of(minLng, minLat, maxLng, maxLat));
        switch (layer) {
            case CRIME, BUILDING_PERMITS -> {
                for (int level = 0; level < 2; level++) {
                    args.addAll(List.of(toleranceDegrees, toleranceDegrees));
                    args.addAll(Arrays.asList(countyFips5, countyFips5));
                }
            }
            case TRANSIT_ROUTES -> {
                args.addAll(List.of(toleranceDegrees, toleranceDegrees));
                args.addAll(Arrays.asList(countyFips5, countyFips5));
            }
            case DEVELOPMENT_PERMITS, TRANSIT_STOPS -> args.addAll(Arrays.asList(countyFips5, countyFips5));
            default -> throw notOverlayLayer(layer);
        }
        args.add(limit);
        Object[] values = args.toArray();
        return switch (layer) {
            case CRIME -> jdbc.query(CRIME, (rs, row) -> new BoundaryRow(rs.getLong("fid"), crimeProperties(rs),
                    geometry(rs.getString("geojson"))), values);
            case BUILDING_PERMITS -> jdbc.query(BUILDING_PERMITS, (rs, row) -> new BoundaryRow(rs.getLong("fid"),
                    permitCountProperties(rs), geometry(rs.getString("geojson"))), values);
            case DEVELOPMENT_PERMITS -> jdbc.query(DEVELOPMENT_PERMITS, (rs, row) -> new BoundaryRow(rs.getLong("id"),
                    developmentProperties(rs), geometry(rs.getString("geojson"))), values);
            case TRANSIT_STOPS -> jdbc.query(TRANSIT_STOPS, (rs, row) -> new BoundaryRow(rs.getLong("id"),
                    stopProperties(rs), geometry(rs.getString("geojson"))), values);
            case TRANSIT_ROUTES -> jdbc.query(TRANSIT_ROUTES, (rs, row) -> new BoundaryRow(rs.getLong("id"),
                    routeProperties(rs), geometry(rs.getString("geojson"))), values);
            default -> throw notOverlayLayer(layer);
        };
    }

    @Override
    public List<String> coverageIn(MapLayer layer, double minLng, double minLat, double maxLng, double maxLat) {
        String counties = "(SELECT fips_code AS fips5, boundary AS geom FROM counties)";
        String sql = switch (layer) {
            case CRIME -> coverage("SELECT DISTINCT fips5 FROM (" + CRIME_SUMMARY + ") s", counties);
            case BUILDING_PERMITS -> coverage("SELECT DISTINCT county_fips5 AS fips5 FROM building_permit_counts",
                    counties);
            case DEVELOPMENT_PERMITS -> coverage("SELECT DISTINCT county_fips5 AS fips5 FROM development_permits "
                    + "WHERE is_new_construction AND geom IS NOT NULL",
                    "(SELECT county_fips5 AS fips5, geom FROM development_permits)");
            case TRANSIT_STOPS -> coverage("SELECT DISTINCT county_fips5 AS fips5 FROM transit_stops WHERE is_active",
                    "(SELECT county_fips5 AS fips5, geom FROM transit_stops)");
            case TRANSIT_ROUTES -> coverage("SELECT DISTINCT county_fips5 AS fips5 FROM transit_routes",
                    "(SELECT county_fips5 AS fips5, geom FROM transit_routes)");
            default -> throw notOverlayLayer(layer);
        };
        return jdbc.queryForList(sql, String.class, minLng, minLat, maxLng, maxLat, minLng, minLat, maxLng, maxLat,
                minLng, minLat, maxLng, maxLat);
    }

    private static String coverage(String loadedCounties, String rows) {
        return COVERAGE.formatted(loadedCounties, rows, COUNTY_LABEL, COUNTY_NAMES);
    }

    @Override
    public LayerSummary summary(MapLayer layer) {
        String perCounty = switch (layer) {
            case CRIME -> CRIME_SUMMARY;
            case BUILDING_PERMITS -> PERMIT_COUNT_SUMMARY;
            case DEVELOPMENT_PERMITS -> DEVELOPMENT_SUMMARY;
            case TRANSIT_STOPS -> STOP_SUMMARY;
            case TRANSIT_ROUTES -> ROUTE_SUMMARY;
            default -> throw notOverlayLayer(layer);
        };
        return jdbc.queryForObject(SUMMARY.formatted(perCounty), (rs, row) -> {
            Timestamp last = rs.getTimestamp("last_loaded");
            return new LayerSummary(strings(rs.getArray("areas")), rs.getLong("features"),
                    last == null ? null : last.toLocalDateTime());
        });
    }

    @Override
    public boolean hasTable(MapLayer layer) {
        for (String table : tables(layer)) {
            if (!Boolean.TRUE.equals(jdbc.queryForObject(TABLE_EXISTS, Boolean.class, table))) return false;
        }
        return true;
    }

    private static List<String> tables(MapLayer layer) {
        return switch (layer) {
            case CRIME -> List.of("county_crime_scores", "place_crime_rates", "place_boundaries");
            case BUILDING_PERMITS -> List.of("building_permit_counts", "place_boundaries");
            case DEVELOPMENT_PERMITS -> List.of("development_permits");
            case TRANSIT_STOPS -> List.of("transit_stops");
            case TRANSIT_ROUTES -> List.of("transit_routes");
            default -> throw notOverlayLayer(layer);
        };
    }

    private static IllegalArgumentException notOverlayLayer(MapLayer layer) {
        return new IllegalArgumentException("Not a map overlay layer: " + layer);
    }

    /**
     * Crime properties. Both levels: level ({@code COUNTY} or {@code CITY}), name, county FIPS code, data year, source
     * and source URL. County: crime score (0-100, higher = more crime), its rating, the source value and scale it was
     * computed from (e.g. reported crimes per 100,000 residents) and the method version. City: Census GEOID, FBI
     * incidents per 1,000 residents, incidents, residents and months reported (fewer than 12 = part of the year).
     * The two levels use different measures and are not to be compared with each other.
     */
    private static Map<String, Object> crimeProperties(ResultSet rs) throws SQLException {
        Map<String, Object> properties = new LinkedHashMap<>();
        String level = rs.getString("level");
        properties.put("level", level);
        properties.put("name", rs.getString("name"));
        properties.put("county", trim(rs.getString("county")));
        if (level.equals("COUNTY")) {
            properties.put("score", rs.getBigDecimal("score"));
            properties.put("rating", rs.getString("rating_label"));
            properties.put("sourceValue", rs.getBigDecimal("source_value"));
            properties.put("sourceScale", rs.getString("source_scale"));
            properties.put("method", rs.getString("method_version"));
        } else {
            properties.put("placeGeoid", trim(rs.getString("place_geoid")));
            properties.put("incidentsPer1000", rs.getBigDecimal("incidents_per_1000"));
            properties.put("incidents", rs.getObject("incident_count"));
            properties.put("population", rs.getObject("population"));
            properties.put("monthsReported", rs.getObject("months_reported"));
        }
        properties.put("year", rs.getObject("data_year"));
        properties.put("source", rs.getString("source"));
        properties.put("sourceUrl", rs.getString("source_url"));
        return properties;
    }

    /**
     * Building permit properties: level, name, county, Census GEOID (cities), housing units authorized in the period,
     * split into single-family, 2 to 4 units and 5 or more units, their construction value in dollars, the period
     * (first and last month) and how many monthly figures the Census estimated because no report was sent.
     */
    private static Map<String, Object> permitCountProperties(ResultSet rs) throws SQLException {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("level", rs.getString("level"));
        properties.put("name", rs.getString("name"));
        properties.put("county", trim(rs.getString("county")));
        properties.put("placeGeoid", trim(rs.getString("place_geoid")));
        properties.put("unitsAuthorized", rs.getLong("units"));
        properties.put("singleFamilyUnits", rs.getLong("single_family_units"));
        properties.put("twoToFourUnits", rs.getLong("small_multifamily_units"));
        properties.put("fivePlusUnits", rs.getLong("large_multifamily_units"));
        properties.put("constructionValue", rs.getLong("construction_value"));
        properties.put("periodStart", rs.getString("period_start"));
        properties.put("periodEnd", rs.getString("period_end"));
        properties.put("months", rs.getInt("months"));
        properties.put("estimatedMonths", rs.getInt("imputed_rows"));
        properties.put("source", "US Census Bureau Building Permits Survey");
        return properties;
    }

    /**
     * Development permit properties: issuing source, permit number, issue date, R residential / C commercial and other,
     * proposed use, work description, estimated value in dollars, square feet, units, floors, address, city,
     * completion date (certificate of occupancy) when issued, the linked property id and county. No people's names
     * are stored.
     */
    private static Map<String, Object> developmentProperties(ResultSet rs) throws SQLException {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("source", rs.getString("source_key"));
        properties.put("permitNumber", rs.getString("permit_number"));
        properties.put("issuedOn", rs.getString("issued_on"));
        properties.put("residentialCommercial", rs.getString("residential_commercial"));
        properties.put("proposedUse", rs.getString("proposed_use"));
        properties.put("description", rs.getString("work_description"));
        BigDecimal value = rs.getBigDecimal("estimated_value");
        properties.put("estimatedValue", value);
        properties.put("squareFeet", rs.getObject("square_feet"));
        properties.put("units", rs.getObject("units"));
        properties.put("floors", rs.getObject("floors"));
        properties.put("address", rs.getString("address"));
        properties.put("city", rs.getString("city"));
        properties.put("completedOn", rs.getString("completed_on"));
        properties.put("propertyId", rs.getObject("property_id"));
        properties.put("county", trim(rs.getString("county_fips5")));
        return properties;
    }

    /** Stop properties: mode, name, the source's stop id, municipality, accessibility, shelters, benches, county. */
    private static Map<String, Object> stopProperties(ResultSet rs) throws SQLException {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("mode", rs.getString("mode"));
        properties.put("name", rs.getString("name"));
        properties.put("stopId", rs.getString("source_stop_id"));
        properties.put("municipality", rs.getString("municipality"));
        properties.put("wheelchairAccessible", rs.getObject("wheelchair_accessible"));
        properties.put("shelters", rs.getObject("shelters"));
        properties.put("benches", rs.getObject("benches"));
        properties.put("source", rs.getString("source_key"));
        properties.put("county", trim(rs.getString("county_fips5")));
        return properties;
    }

    /** Route properties: mode, route id and short name (bus number), name, source and county. */
    private static Map<String, Object> routeProperties(ResultSet rs) throws SQLException {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("mode", rs.getString("mode"));
        properties.put("routeId", rs.getString("source_route_id"));
        properties.put("shortName", rs.getString("short_name"));
        properties.put("name", rs.getString("name"));
        properties.put("source", rs.getString("source_key"));
        properties.put("county", trim(rs.getString("county_fips5")));
        return properties;
    }

    private static String trim(String value) {
        return value == null ? null : value.trim();
    }

    private static List<String> strings(Array array) throws SQLException {
        if (array == null) return List.of();
        return Arrays.stream((Object[]) array.getArray()).map(String::valueOf).map(String::trim).toList();
    }

    private GeometryDTO geometry(String geoJson) {
        try {
            JsonNode node = objectMapper.readTree(geoJson);
            return new GeometryDTO(node.get("type").asText(),
                    objectMapper.treeToValue(node.get("coordinates"), Object.class));
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("A stored map overlay geometry could not be written as GeoJSON", error);
        }
    }
}

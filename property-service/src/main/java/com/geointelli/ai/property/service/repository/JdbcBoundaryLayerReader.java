package com.geointelli.ai.property.service.repository;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.geointelli.ai.property.service.dto.GeometryDTO;
import com.geointelli.ai.property.service.enums.MapLayer;

import lombok.RequiredArgsConstructor;

/**
 * JdbcTemplate implementation of {@link BoundaryLayerReader} over {@code place_boundaries} (V61),
 * {@code zcta_boundaries} (V62) and {@code neighborhood_boundaries} (V63). The bounding box uses the GiST index ({@code &&}) and then {@code ST_Intersects};
 * the county filter uses the GIN index on {@code county_fips5s}. Geometries are simplified in SQL when a tolerance
 * is given ({@code ST_SimplifyPreserveTopology}, which keeps every polygon valid) and written as GeoJSON with
 * 5 decimals ({@code ST_AsGeoJSON}), which becomes the feature geometry as is. Table and column names are constants
 * of this class; every value is a bind parameter.
 */
@Repository
@RequiredArgsConstructor
public class JdbcBoundaryLayerReader implements BoundaryLayerReader {

    private static final String ENVELOPE = "ST_MakeEnvelope(?, ?, ?, ?, 4326)";

    /** Returned coordinates have 5 decimals (about 1 m), as the state boundaries. */
    private static final int DECIMALS = 5;

    /** Columns read for each layer, before the geometry. */
    private static final String PLACE_COLUMNS =
            "id, geoid, name, full_name, place_type, incorporated, state_code, county_fips5s, source, vintage";
    private static final String ZCTA_COLUMNS = "id, zcta, state_code, county_fips5s, source, vintage";
    private static final String NEIGHBORHOOD_COLUMNS = "id, source_key, source_feature_id, name, municipality, "
            + "municipality_geoid, state_code, county_fips5s, source, source_url, vintage";

    /** Coverage area of a neighborhood row: the city publishing it. */
    private static final String CITY_LABEL = "'City of ' || municipality || ', ' || state_code";

    private static final String WITHIN = """
            SELECT %2$s,
                   ST_AsGeoJSON(ST_Multi(
                       CASE WHEN CAST(? AS double precision) > 0 THEN ST_SimplifyPreserveTopology(geom, ?) ELSE geom END),
                       %4$d) AS geojson
            FROM %3$s
            WHERE geom && %1$s AND ST_Intersects(geom, %1$s)
              AND (CAST(? AS varchar) IS NULL OR state_code = ?)
              AND (CAST(? AS varchar) IS NULL OR county_fips5s @> ARRAY[CAST(? AS varchar(5))])
              %5$s
            ORDER BY land_area_m2 DESC NULLS LAST, id
            LIMIT ?
            """;

    private static final String COVERING_STATES = """
            SELECT state_code FROM (
                SELECT state_code, ST_SetSRID(ST_Extent(geom), 4326) AS extent FROM %s GROUP BY state_code
            ) s
            WHERE s.extent && %s
            ORDER BY state_code
            """;

    private static final String COVERING_CITIES = """
            SELECT DISTINCT %1$s AS area FROM neighborhood_boundaries
            WHERE geom && %2$s AND ST_Intersects(geom, %2$s)
            ORDER BY area
            """.formatted(CITY_LABEL, ENVELOPE);

    private static final String SUMMARY = """
            SELECT COALESCE(array_agg(DISTINCT %s), ARRAY[]::text[]) AS areas, count(*) AS features,
                   max(loaded_at) AS last_loaded
            FROM %s
            """;

    /** Resolved on the search path, like the unqualified table names of the queries. */
    private static final String TABLE_EXISTS = "SELECT to_regclass(?) IS NOT NULL";

    private static final String STATE_CODE =
            "SELECT code FROM states WHERE upper(code) = upper(?) OR lower(name) = lower(?) ORDER BY id LIMIT 1";

    private static final String STATE_OF_COUNTY = """
            SELECT s.code FROM counties c JOIN states s ON s.id = c.state_id WHERE c.fips_code = ? LIMIT 1
            """;

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    @Override
    public List<BoundaryRow> findWithinBoundingBox(MapLayer layer, double minLng, double minLat, double maxLng,
                                                   double maxLat, String stateCode, String countyFips5,
                                                   Boolean incorporated, double toleranceDegrees, int limit) {
        boolean cities = layer == MapLayer.CITIES;
        String columns = switch (layer) {
            case CITIES -> PLACE_COLUMNS;
            case ZIPS -> ZCTA_COLUMNS;
            default -> NEIGHBORHOOD_COLUMNS;
        };
        String sql = WITHIN.formatted(ENVELOPE, columns, table(layer), DECIMALS,
                cities ? "AND (CAST(? AS boolean) IS NULL OR incorporated = ?)" : "");
        List<Object> args = new ArrayList<>(List.of(toleranceDegrees, toleranceDegrees,
                minLng, minLat, maxLng, maxLat, minLng, minLat, maxLng, maxLat));
        args.addAll(Arrays.asList(stateCode, stateCode, countyFips5, countyFips5));
        if (cities) args.addAll(Arrays.asList(incorporated, incorporated));
        args.add(limit);
        return jdbc.query(sql, (rs, row) -> new BoundaryRow(rs.getLong("id"), switch (layer) {
            case CITIES -> placeProperties(rs);
            case ZIPS -> zctaProperties(rs);
            default -> neighborhoodProperties(rs);
        }, geometry(rs.getString("geojson"))), args.toArray());
    }

    @Override
    public List<String> coverageIn(MapLayer layer, double minLng, double minLat, double maxLng, double maxLat) {
        if (layer == MapLayer.NEIGHBORHOODS) {
            return jdbc.queryForList(COVERING_CITIES, String.class,
                    minLng, minLat, maxLng, maxLat, minLng, minLat, maxLng, maxLat);
        }
        return jdbc.queryForList(COVERING_STATES.formatted(table(layer), ENVELOPE), String.class,
                minLng, minLat, maxLng, maxLat);
    }

    @Override
    public LayerSummary summary(MapLayer layer) {
        String area = layer == MapLayer.NEIGHBORHOODS ? CITY_LABEL : "state_code";
        return jdbc.queryForObject(SUMMARY.formatted(area, table(layer)), (rs, row) -> {
            List<String> states = new ArrayList<>(strings(rs.getArray("areas")));
            states.sort(null);
            Timestamp last = rs.getTimestamp("last_loaded");
            return new LayerSummary(List.copyOf(states), rs.getLong("features"),
                    last == null ? null : last.toLocalDateTime());
        });
    }

    @Override
    public boolean hasTable(MapLayer layer) {
        return Boolean.TRUE.equals(jdbc.queryForObject(TABLE_EXISTS, Boolean.class, table(layer)));
    }

    @Override
    public Optional<String> stateCode(String state) {
        return jdbc.queryForList(STATE_CODE, String.class, state, state).stream().findFirst();
    }

    @Override
    public Optional<String> stateOfCounty(String countyFips5) {
        return jdbc.queryForList(STATE_OF_COUNTY, String.class, countyFips5).stream().findFirst();
    }

    private static String table(MapLayer layer) {
        return switch (layer) {
            case CITIES -> "place_boundaries";
            case ZIPS -> "zcta_boundaries";
            case NEIGHBORHOODS -> "neighborhood_boundaries";
            default -> throw new IllegalArgumentException("Not a boundary layer: " + layer);
        };
    }

    /** City properties: GEOID, names, type, whether incorporated, state, counties, source, vintage. */
    private static Map<String, Object> placeProperties(ResultSet rs) throws SQLException {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("geoid", rs.getString("geoid"));
        properties.put("name", rs.getString("name"));
        properties.put("fullName", rs.getString("full_name"));
        properties.put("type", rs.getString("place_type"));
        properties.put("incorporated", rs.getBoolean("incorporated"));
        properties.put("state", rs.getString("state_code"));
        properties.put("counties", strings(rs.getArray("county_fips5s")));
        properties.put("source", rs.getString("source"));
        properties.put("vintage", rs.getString("vintage"));
        return properties;
    }

    /**
     * ZIP properties: the ZCTA code (also the label), its kind (a Census area approximating the USPS ZIP code, not a
     * USPS boundary), primary state, counties, source, vintage.
     */
    private static Map<String, Object> zctaProperties(ResultSet rs) throws SQLException {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("zcta", rs.getString("zcta"));
        properties.put("name", rs.getString("zcta"));
        properties.put("kind", "Census ZCTA (area approximation of the USPS ZIP code)");
        properties.put("state", rs.getString("state_code"));
        properties.put("counties", strings(rs.getArray("county_fips5s")));
        properties.put("source", rs.getString("source"));
        properties.put("vintage", rs.getString("vintage"));
        return properties;
    }

    /**
     * Neighborhood properties: the source's id and name as published, the city, state and counties, the source key
     * (which city publishes it), source, URL and vintage.
     */
    private static Map<String, Object> neighborhoodProperties(ResultSet rs) throws SQLException {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("sourceId", rs.getString("source_feature_id"));
        properties.put("name", rs.getString("name"));
        properties.put("municipality", rs.getString("municipality"));
        properties.put("municipalityGeoid", rs.getString("municipality_geoid"));
        properties.put("state", rs.getString("state_code"));
        properties.put("counties", strings(rs.getArray("county_fips5s")));
        properties.put("sourceKey", rs.getString("source_key"));
        properties.put("source", rs.getString("source"));
        properties.put("sourceUrl", rs.getString("source_url"));
        properties.put("vintage", rs.getString("vintage"));
        return properties;
    }

    private static List<String> strings(Array array) throws SQLException {
        if (array == null) return List.of();
        return Arrays.stream((Object[]) array.getArray()).map(String::valueOf).map(String::trim).toList();
    }

    private GeometryDTO geometry(String geoJson) {
        try {
            JsonNode node = objectMapper.readTree(geoJson);
            return new GeometryDTO(node.get("type").asText(), objectMapper.treeToValue(node.get("coordinates"), Object.class));
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("A stored boundary could not be written as GeoJSON", error);
        }
    }
}

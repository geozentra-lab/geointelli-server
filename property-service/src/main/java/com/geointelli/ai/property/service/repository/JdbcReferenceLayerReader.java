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

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.geointelli.ai.property.service.dto.GeometryDTO;
import com.geointelli.ai.property.service.enums.IngestionDataset;
import com.geointelli.ai.property.service.enums.MapLayer;
import com.geointelli.ai.property.service.repository.BoundaryLayerReader.BoundaryRow;
import com.geointelli.ai.property.service.repository.BoundaryLayerReader.LayerSummary;

import lombok.RequiredArgsConstructor;

/**
 * JdbcTemplate implementation of {@link ReferenceLayerReader} (SCRUM-216) over {@code flood_zones},
 * {@code census_tracts} and {@code nri_tract_risk} (V42), and {@code schools} and {@code school_grades} (V44). As in
 * {@link JdbcBoundaryLayerReader}, the bounding box uses the GiST index ({@code &&}) and then {@code ST_Intersects};
 * polygons are simplified in SQL when a tolerance is given ({@code ST_SimplifyPreserveTopology}, which keeps every
 * polygon valid) and written as GeoJSON with 5 decimals. Counties are labelled from {@code counties} and
 * {@code states}. Table and column names are constants of this class; every value is a bind parameter.
 * <p>
 * {@code flood_zones} holds every part of every FEMA polygon of the loaded counties (61,000 parts for Miami-Dade
 * alone), so the catalogue and coverage never read the parts themselves: the parts are counted on the county index
 * (index-only) less those without outline (found on the spatial index), the loaded counties come from a skip scan of
 * the county index (one index probe per county), the load time from the import log ({@code reference_dataset_loads})
 * and coverage tests the loaded counties' outlines ({@code counties.boundary}, V58) against the box.
 */
@Repository
@RequiredArgsConstructor
public class JdbcReferenceLayerReader implements ReferenceLayerReader {

    private static final String ENVELOPE = "ST_MakeEnvelope(?, ?, ?, ?, 4326)";

    /** Returned coordinates have 5 decimals (about 1 m), as the boundary layers. */
    private static final int DECIMALS = 5;

    /** Polygon written as a GeoJSON MultiPolygon, simplified when the first two parameters are positive. */
    private static final String SIMPLIFIED = "ST_AsGeoJSON(ST_Multi(CASE WHEN CAST(? AS double precision) > 0 "
            + "THEN ST_SimplifyPreserveTopology(%1$s, ?) ELSE %1$s END), " + DECIMALS + ") AS geojson";

    /** Optional county filter on a five-digit FIPS column. */
    private static final String COUNTY_FILTER = "(CAST(? AS varchar) IS NULL OR %s = ?)";

    /** FEMA zone parts; the high-risk zones (Special Flood Hazard Area) first, then the largest. */
    private static final String FLOOD_ZONES = """
            SELECT id, fips5, fld_zone, zone_subty, sfha, static_bfe, depth, %2$s
            FROM flood_zones
            WHERE geom && %1$s AND ST_Intersects(geom, %1$s)
              AND %3$s
            ORDER BY sfha DESC NULLS LAST, ST_Area(geom) DESC, id
            LIMIT ?
            """.formatted(ENVELOPE, SIMPLIFIED.formatted("geom"), COUNTY_FILTER.formatted("fips5"));

    /** Census tracts with their National Risk Index row; a tract without one keeps null scores (unknown). */
    private static final String TRACT_RISK = """
            SELECT t.tract_fips, t.fips5, r.nri_version, r.risk_score, r.risk_rating, r.wfir_score, r.wfir_rating,
                   r.cfld_score, r.cfld_rating, r.ifld_score, r.ifld_rating, r.hrcn_score, r.hrcn_rating, %2$s
            FROM census_tracts t
            LEFT JOIN nri_tract_risk r ON r.tract_fips = t.tract_fips
            WHERE t.geom && %1$s AND ST_Intersects(t.geom, %1$s)
              AND %3$s
            ORDER BY t.land_area_m2 DESC NULLS LAST, t.tract_fips
            LIMIT ?
            """.formatted(ENVELOPE, SIMPLIFIED.formatted("t.geom"), COUNTY_FILTER.formatted("t.fips5"));

    /** Open schools with their newest graded year (primary key of school_grades: state_school_id, school_year). */
    private static final String SCHOOLS = """
            SELECT s.id, s.fips5, s.name, s.level, s.sector, s.school_type, s.lowest_grade, s.highest_grade,
                   s.enrollment, g.letter_grade, g.fldoe_grade, g.school_year,
                   ST_AsGeoJSON(s.geom, %2$d) AS geojson
            FROM schools s
            LEFT JOIN LATERAL (
                SELECT letter_grade, fldoe_grade, school_year FROM school_grades
                WHERE state_school_id = s.state_school_id
                ORDER BY school_year DESC LIMIT 1) g ON true
            WHERE s.is_active AND s.geom && %1$s AND ST_Intersects(s.geom, %1$s)
              AND %3$s
            ORDER BY s.enrollment DESC NULLS LAST, s.id
            LIMIT ?
            """.formatted(ENVELOPE, DECIMALS, COUNTY_FILTER.formatted("s.fips5"));

    /** Label of a county: {@code Miami-Dade, FL}, or its FIPS code when {@code counties} does not hold it. */
    private static final String COUNTY_LABEL = "COALESCE(c.name || ', ' || st.code, l.fips5)";

    /** Joins a per-county list {@code l} (column fips5) to the county and state names. */
    private static final String COUNTY_NAMES = """
            LEFT JOIN counties c ON c.fips_code = l.fips5
            LEFT JOIN states st ON st.id = c.state_id
            """;

    /**
     * The counties holding flood zones, by a skip scan of {@code idx_flood_zones_fips5}: each step finds the next
     * county code with one index probe instead of reading the county's parts.
     */
    private static final String FLOOD_COUNTIES = """
            WITH RECURSIVE loaded AS (
                (SELECT fips5 FROM flood_zones ORDER BY fips5 LIMIT 1)
                UNION ALL
                SELECT (SELECT f.fips5 FROM flood_zones f WHERE f.fips5 > loaded.fips5 ORDER BY f.fips5 LIMIT 1)
                FROM loaded WHERE loaded.fips5 IS NOT NULL)
            SELECT fips5 FROM loaded WHERE fips5 IS NOT NULL
            """;

    /**
     * Per county: the parts with an outline (the features served) and the newest import of the county in the import
     * log; a county loaded without a log row (by hand) has no load time. The parts are counted on
     * {@code idx_flood_zones_fips5} without reading the table, and those without outline on the spatial index (which
     * holds the nulls); reading the parts instead takes seconds per county.
     */
    private static final String FLOOD_SUMMARY = """
            SELECT p.fips5, p.parts - COALESCE(n.missing, 0) AS features,
                   (SELECT max(d.loaded_at) FROM reference_dataset_loads d
                    WHERE d.dataset = ? AND d.fips5 = p.fips5) AS last_loaded
            FROM (SELECT fips5, count(*) AS parts FROM flood_zones GROUP BY fips5) p
            LEFT JOIN (SELECT fips5, count(*) AS missing FROM flood_zones WHERE geom IS NULL GROUP BY fips5) n
                ON n.fips5 = p.fips5
            WHERE p.parts > COALESCE(n.missing, 0)
            """;

    /** Census tracts with a National Risk Index row (about 5,000 per state, read whole). */
    private static final String RISK_TRACTS = "FROM census_tracts t JOIN nri_tract_risk r ON r.tract_fips = t.tract_fips";

    private static final String RISK_SUMMARY = "SELECT t.fips5, count(*) AS features, "
            + "max(GREATEST(t.loaded_at, r.loaded_at)) AS last_loaded " + RISK_TRACTS + " GROUP BY t.fips5";

    private static final String SCHOOL_SUMMARY = "SELECT fips5, count(*) AS features, max(loaded_at) AS last_loaded "
            + "FROM schools WHERE is_active GROUP BY fips5";

    /**
     * The loaded counties (list {@code l}) the box reaches: through the county outline when there is one, otherwise
     * (a county missing from {@code counties} or without outline) through the layer's own rows ({@code %2$s}).
     */
    private static final String COVERAGE = """
            SELECT %3$s AS area FROM (%1$s) l
            %4$s
            WHERE CASE WHEN c.boundary IS NOT NULL
                       THEN c.boundary && %5$s AND ST_Intersects(c.boundary, %5$s)
                       ELSE EXISTS (SELECT 1 FROM %2$s x WHERE x.fips5 = l.fips5 AND x.geom && %5$s) END
            ORDER BY area
            """;

    private static final String SUMMARY = "SELECT COALESCE(array_agg(" + COUNTY_LABEL + " ORDER BY " + COUNTY_LABEL
            + "), ARRAY[]::text[]) AS areas, COALESCE(sum(l.features), 0) AS features, max(l.last_loaded) AS last_loaded "
            + "FROM (%s) l " + COUNTY_NAMES;

    /** Import log name of the flood zones ({@code reference_dataset_loads.dataset}). */
    private static final String FLOOD_DATASET = IngestionDataset.FLOOD_ZONES.name();

    /** Resolved on the search path, like the unqualified table names of the queries. */
    private static final String TABLE_EXISTS = "SELECT to_regclass(?) IS NOT NULL";

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    @Override
    public List<BoundaryRow> findWithinBoundingBox(MapLayer layer, double minLng, double minLat, double maxLng,
                                                   double maxLat, String countyFips5, double toleranceDegrees,
                                                   int limit) {
        List<Object> args = new ArrayList<>();
        if (layer != MapLayer.SCHOOLS) args.addAll(List.of(toleranceDegrees, toleranceDegrees));
        args.addAll(List.of(minLng, minLat, maxLng, maxLat, minLng, minLat, maxLng, maxLat));
        args.addAll(Arrays.asList(countyFips5, countyFips5));
        args.add(limit);
        return switch (layer) {
            case FLOOD_ZONES -> jdbc.query(FLOOD_ZONES, (rs, row) -> new BoundaryRow(rs.getLong("id"),
                    floodZoneProperties(rs), geometry(rs.getString("geojson"))), args.toArray());
            case HAZARD_RISK -> jdbc.query(TRACT_RISK, (rs, row) -> new BoundaryRow(
                    Long.parseLong(rs.getString("tract_fips").trim()), tractRiskProperties(rs),
                    geometry(rs.getString("geojson"))), args.toArray());
            case SCHOOLS -> jdbc.query(SCHOOLS, (rs, row) -> new BoundaryRow(rs.getLong("id"), schoolProperties(rs),
                    geometry(rs.getString("geojson"))), args.toArray());
            default -> throw notReferenceLayer(layer);
        };
    }

    @Override
    public List<String> coverageIn(MapLayer layer, double minLng, double minLat, double maxLng, double maxLat) {
        String sql = switch (layer) {
            case FLOOD_ZONES -> coverage(FLOOD_COUNTIES, "flood_zones");
            case HAZARD_RISK -> coverage("SELECT DISTINCT t.fips5 AS fips5 " + RISK_TRACTS, "census_tracts");
            case SCHOOLS -> coverage("SELECT DISTINCT fips5 FROM schools WHERE is_active", "schools");
            default -> throw notReferenceLayer(layer);
        };
        return jdbc.queryForList(sql, String.class, minLng, minLat, maxLng, maxLat, minLng, minLat, maxLng, maxLat,
                minLng, minLat, maxLng, maxLat);
    }

    private static String coverage(String loadedCounties, String rows) {
        return COVERAGE.formatted(loadedCounties, rows, COUNTY_LABEL, COUNTY_NAMES, ENVELOPE);
    }

    @Override
    public LayerSummary summary(MapLayer layer) {
        Object[] args = layer == MapLayer.FLOOD_ZONES ? new Object[] {FLOOD_DATASET} : new Object[0];
        String perCounty = switch (layer) {
            case FLOOD_ZONES -> FLOOD_SUMMARY;
            case HAZARD_RISK -> RISK_SUMMARY;
            case SCHOOLS -> SCHOOL_SUMMARY;
            default -> throw notReferenceLayer(layer);
        };
        return jdbc.queryForObject(SUMMARY.formatted(perCounty), (rs, row) -> {
            Timestamp last = rs.getTimestamp("last_loaded");
            return new LayerSummary(strings(rs.getArray("areas")), rs.getLong("features"),
                    last == null ? null : last.toLocalDateTime());
        }, args);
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
            case FLOOD_ZONES -> List.of("flood_zones", "reference_dataset_loads");
            case HAZARD_RISK -> List.of("census_tracts", "nri_tract_risk");
            case SCHOOLS -> List.of("schools", "school_grades");
            default -> throw notReferenceLayer(layer);
        };
    }

    private static IllegalArgumentException notReferenceLayer(MapLayer layer) {
        return new IllegalArgumentException("Not a hazard or school layer: " + layer);
    }

    /**
     * Flood zone properties: FEMA zone ({@code A}, {@code AE}, {@code VE}, {@code X}...), zone subtype, whether it is
     * in the Special Flood Hazard Area (the high-risk zones), static base flood elevation and depth in feet as FEMA
     * gives them (null when FEMA gives none), and the county FIPS code.
     */
    private static Map<String, Object> floodZoneProperties(ResultSet rs) throws SQLException {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("zone", rs.getString("fld_zone"));
        properties.put("zoneSubtype", rs.getString("zone_subty"));
        properties.put("sfha", rs.getObject("sfha"));
        properties.put("staticBfe", rs.getBigDecimal("static_bfe"));
        properties.put("depth", rs.getBigDecimal("depth"));
        properties.put("county", rs.getString("fips5"));
        return properties;
    }

    /**
     * Census tract properties: the tract and county FIPS codes and the FEMA National Risk Index scores (0-100
     * percentiles) and ratings ({@code Very Low} to {@code Very High}): overall, wildfire, coastal flooding, riverine
     * flooding and hurricane, with the index version. Null when FEMA gives none or the tract has no index row.
     */
    private static Map<String, Object> tractRiskProperties(ResultSet rs) throws SQLException {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("tractFips", rs.getString("tract_fips"));
        properties.put("county", rs.getString("fips5"));
        properties.put("riskScore", rs.getBigDecimal("risk_score"));
        properties.put("riskRating", rs.getString("risk_rating"));
        properties.put("wildfireScore", rs.getBigDecimal("wfir_score"));
        properties.put("wildfireRating", rs.getString("wfir_rating"));
        properties.put("coastalFloodingScore", rs.getBigDecimal("cfld_score"));
        properties.put("coastalFloodingRating", rs.getString("cfld_rating"));
        properties.put("riverineFloodingScore", rs.getBigDecimal("ifld_score"));
        properties.put("riverineFloodingRating", rs.getString("ifld_rating"));
        properties.put("hurricaneScore", rs.getBigDecimal("hrcn_score"));
        properties.put("hurricaneRating", rs.getString("hrcn_rating"));
        properties.put("nriVersion", rs.getString("nri_version"));
        return properties;
    }

    /**
     * School properties: name, level ({@code ELEMENTARY}, {@code MIDDLE}, {@code HIGH}...), sector ({@code PUBLIC},
     * {@code CHARTER}), school type, grades served (-1 = Pre-K, 0 = kindergarten), enrollment, county FIPS code, and
     * the newest FLDOE grade: letter ({@code A}-{@code F}, null without a letter), FLDOE's own code ({@code I} =
     * incomplete...) and its school year. The three grade fields are null when FLDOE has no grade for the school.
     */
    private static Map<String, Object> schoolProperties(ResultSet rs) throws SQLException {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("name", rs.getString("name"));
        properties.put("level", rs.getString("level"));
        properties.put("sector", rs.getString("sector"));
        properties.put("schoolType", rs.getString("school_type"));
        properties.put("lowestGrade", rs.getObject("lowest_grade"));
        properties.put("highestGrade", rs.getObject("highest_grade"));
        properties.put("enrollment", rs.getObject("enrollment"));
        properties.put("county", rs.getString("fips5"));
        properties.put("letterGrade", rs.getString("letter_grade"));
        properties.put("fldoeGrade", rs.getString("fldoe_grade"));
        properties.put("schoolYear", rs.getObject("school_year"));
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
            throw new IllegalStateException("A stored hazard or school geometry could not be written as GeoJSON", error);
        }
    }
}

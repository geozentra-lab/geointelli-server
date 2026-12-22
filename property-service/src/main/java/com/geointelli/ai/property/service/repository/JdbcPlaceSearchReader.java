package com.geointelli.ai.property.service.repository;

import java.sql.Array;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.io.ParseException;
import org.locationtech.jts.io.WKBReader;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.geointelli.ai.property.service.enums.PlaceType;

import lombok.RequiredArgsConstructor;

/**
 * JdbcTemplate implementation of {@link PlaceSearchReader} (SCRUM-219). Place names are matched on the trigram
 * indexes of {@code place_search_index} (migration V64); addresses on the house number index of {@code addresses}
 * (V29), so a common street word never makes the database rank half the table. Table and column names are constants
 * of this class; every value of a caller is a bind parameter.
 */
@Repository
@RequiredArgsConstructor
public class JdbcPlaceSearchReader implements PlaceSearchReader {

    /** Coordinates of every geometry of the schema: WGS 84. */
    private static final int WGS84_SRID = 4326;

    /** Smallest word similarity of an address that does not start with the typed text (pg_trgm's default). */
    private static final double ADDRESS_SIMILARITY = 0.6;

    /** Key of the transaction-level advisory lock that makes concurrent rebuilds wait for each other. */
    private static final long REBUILD_LOCK = 2_190_001L;

    private static final String TABLE_EXISTS = "SELECT to_regclass(?) IS NOT NULL";

    private static final String SEARCH_TEXT = "SELECT place_search_text(?)";

    private static final String PLACES = """
            SELECT m.place_type, m.place_id, m.name, m.label, m.state_code, m.county_fips5s,
                   m.min_lng, m.min_lat, m.max_lng, m.max_lat, m.has_data
            FROM (
                SELECT i.*,
                       CASE WHEN i.search_name LIKE ? OR i.search_alt LIKE ? THEN 0
                            WHEN i.search_name LIKE ? THEN 1 ELSE 2 END AS tier,
                       (i.search_name = ? OR coalesce(i.search_alt = ?, false)) AS exact,
                       word_similarity(?, i.search_name) AS similarity
                FROM place_search_index i
                WHERE i.search_name LIKE ? OR i.search_alt LIKE ? OR i.search_name LIKE ?
                   OR (? AND ? <% i.search_name)) m
            ORDER BY (m.place_type = ? AND m.exact) DESC, m.tier, m.has_data DESC, m.state_has_data DESC,
                     m.exact DESC, m.similarity DESC, m.area_km2 DESC NULLS LAST, m.label, m.place_id
            LIMIT ?
            """;

    private static final String ADDRESSES = """
            SELECT a.property_id, regexp_replace(a.address, '-0000$', '') AS label
            FROM addresses a
            WHERE a.street_number = ? AND a.property_id IS NOT NULL AND a.address IS NOT NULL
              AND (lower(a.address) LIKE ? ESCAPE '\\' OR word_similarity(?, a.address) >= ?)
            ORDER BY lower(a.address) LIKE ? ESCAPE '\\' DESC, word_similarity(?, a.address) DESC, a.address,
                     a.property_id
            LIMIT ?
            """;

    private static final String COUNTY_ID = "SELECT id FROM counties WHERE fips_code = ? ORDER BY id LIMIT 1";

    private static final String STATE_COUNTY_IDS = "SELECT id FROM counties WHERE state_id = ? ORDER BY id";

    private static final Map<PlaceType, String> OUTLINES = Map.of(
            PlaceType.CITY, "SELECT ST_AsBinary(geom) FROM place_boundaries WHERE geoid = ?",
            PlaceType.ZIP, "SELECT ST_AsBinary(geom) FROM zcta_boundaries WHERE zcta = ?",
            PlaceType.NEIGHBORHOOD, "SELECT ST_AsBinary(geom) FROM neighborhood_boundaries WHERE id = ?");

    // ---- index rebuild ----

    private static final String LOCK = "SELECT pg_advisory_xact_lock(?)";

    private static final String CLEAR = "DELETE FROM place_search_index";

    private static final String INSERT = """
            INSERT INTO place_search_index (place_type, place_id, name, label, state_code, county_fips5s, search_name,
                search_alt, min_lng, min_lat, max_lng, max_lat, area_km2, has_data, state_has_data)
            """;

    /**
     * Bounding box and approximate area of the outline {@code b.g}: square degrees, corrected for latitude, in km²
     * (111.32 km per degree). Null when there is no outline.
     */
    private static final String BOX_AND_AREA = """
            ST_XMin(b.g), ST_YMin(b.g), ST_XMax(b.g), ST_YMax(b.g),
                   ST_Area(b.g) * 12392.14 * cos(radians((ST_YMin(b.g) + ST_YMax(b.g)) / 2))""";

    /**
     * One of our properties lies in the outline {@code b.g}: a parcel whose interior point is inside it, the rule of
     * the property search's place filter, so a place with data never returns an empty list.
     */
    private static final String PARCEL_INSIDE = """
            EXISTS (SELECT 1 FROM parcels pa WHERE pa.geom && b.g AND pa.property_id IS NOT NULL
                           AND ST_Intersects(b.g, ST_PointOnSurface(pa.geom)))""";

    /**
     * The state with code {@code %s} has properties: its row, inserted first, has data. Computed with each row rather
     * than updated afterwards, which would rewrite every row and its trigram entries.
     */
    private static final String IN_STATE_WITH_DATA = """
            coalesce(%s IN (SELECT x.place_id FROM place_search_index x WHERE x.place_type = 'STATE' AND x.has_data),
                            false)""";

    /**
     * The counties holding at least one property, read once by skipping along the properties' county index (as the
     * map's county list of SCRUM-214 does). A probe per county is not used: the properties are concentrated in a few
     * counties, so the planner expects an early hit and scans the whole table for every empty county (minutes).
     */
    private static final String WITH_PROPERTIES = """
            WITH RECURSIVE skip AS (
                (SELECT county_id FROM properties WHERE county_id IS NOT NULL ORDER BY county_id LIMIT 1)
                UNION ALL
                SELECT (SELECT p.county_id FROM properties p WHERE p.county_id > skip.county_id
                        ORDER BY p.county_id LIMIT 1)
                FROM skip WHERE skip.county_id IS NOT NULL),
            with_properties AS (SELECT county_id FROM skip WHERE county_id IS NOT NULL)
            """;

    private static final String STATE_WITH_PROPERTIES =
            "s.id IN (SELECT c.state_id FROM counties c JOIN with_properties w ON w.county_id = c.id)";

    private static final String STATES = INSERT + WITH_PROPERTIES + """
            SELECT 'STATE', s.code, s.name, s.name, s.code, '{}', place_search_text(s.name), lower(s.code),
                   %1$s,
                   %2$s,
                   %2$s
            FROM states s CROSS JOIN LATERAL (SELECT s.boundary AS g) b
            """.formatted(BOX_AND_AREA, STATE_WITH_PROPERTIES);

    /**
     * Counties under their Census kind (the counties table stores the Census NAME, with the kind only where a state
     * has a county and a city of the same name): independent cities of Virginia (FIPS 510 and up), parishes of
     * Louisiana, planning regions of Connecticut; Alaska's boroughs and census areas and the District of Columbia by
     * their name alone; every other one "County".
     */
    private static final String COUNTIES = INSERT + WITH_PROPERTIES + """
            SELECT 'COUNTY', c.fips_code, c.name, k.full_name || ', ' || s.code, s.code,
                   ARRAY[CAST(c.fips_code AS varchar(5))], place_search_text(c.name), place_search_text(k.full_name),
                   %s,
                   c.id IN (SELECT county_id FROM with_properties),
                   %s
            FROM counties c JOIN states s ON s.id = c.state_id
            CROSS JOIN LATERAL (SELECT c.boundary AS g) b
            CROSS JOIN LATERAL (SELECT CASE
                    WHEN c.name ~ ' (County|city)$' THEN c.name
                    WHEN s.code = 'VA' AND substr(c.fips_code, 3) >= '500' THEN c.name || ' city'
                    WHEN substr(c.fips_code, 3) >= '500' AND c.name ~ ' City$' THEN c.name
                    WHEN s.code = 'LA' THEN c.name || ' Parish'
                    WHEN s.code = 'CT' THEN c.name || ' Planning Region'
                    WHEN s.code IN ('AK', 'DC') THEN c.name
                    ELSE c.name || ' County' END AS full_name) k
            WHERE c.fips_code IS NOT NULL
            """.formatted(BOX_AND_AREA, IN_STATE_WITH_DATA.formatted("s.code"));

    /** Cities, towns and villages by their name; census designated places marked as communities, not cities. */
    private static final String CITIES = INSERT + """
            SELECT 'CITY', p.geoid, p.name,
                   p.name || CASE WHEN p.place_type = 'CDP' THEN ' (community)' ELSE '' END || ', ' || p.state_code,
                   p.state_code, p.county_fips5s, place_search_text(p.name), NULL,
                   %s,
                   %s,
                   %s
            FROM place_boundaries p CROSS JOIN LATERAL (SELECT p.geom AS g) b
            """.formatted(BOX_AND_AREA, PARCEL_INSIDE, IN_STATE_WITH_DATA.formatted("p.state_code"));

    /**
     * ZIP code areas labelled with the place holding their interior point (a city before a census designated place),
     * else with the place overlapping them most when it is a real part of the ZIP area (see {@link #ZIP_TOWN}), else
     * with the county holding the interior point (its index label, so counties are inserted first), else
     * "ZIP 33139, FL". {@code %4$s} is the place lookup, or no place when the places table does not exist. The interior
     * point lookups go from each place or county to the ZIP areas in its box, so PostGIS prepares each large outline
     * once instead of reading it again for every ZIP area (3 seconds instead of a minute for the 33,791 ZIP areas).
     */
    private static final String ZIPS = INSERT + """
            WITH %4$s,
            county_of AS (
                SELECT DISTINCT ON (z.zcta) z.zcta, i.label AS county
                FROM counties c
                JOIN place_search_index i ON i.place_type = 'COUNTY' AND i.place_id = c.fips_code
                JOIN zcta_boundaries z ON c.boundary && z.geom AND ST_Intersects(c.boundary, ST_PointOnSurface(z.geom))
                ORDER BY z.zcta, c.fips_code)
            SELECT 'ZIP', z.zcta, z.zcta,
                   coalesce(z.zcta || ' (' || coalesce(t.town, k.county) || ')',
                            'ZIP ' || z.zcta || ', ' || z.state_code),
                   z.state_code, z.county_fips5s, z.zcta, NULL,
                   %1$s,
                   %2$s,
                   %3$s
            FROM zcta_boundaries z
            CROSS JOIN LATERAL (SELECT z.geom AS g) b
            LEFT JOIN town_of t ON t.zcta = z.zcta
            LEFT JOIN county_of k ON k.zcta = z.zcta
            """;

    /** Share of a ZIP area that a place must cover to name it when the ZIP's interior point lies in no place. */
    private static final double MIN_SHARE_OF_ZIP = 0.10;

    /** Or: share of the place's own area lying in the ZIP area (the town is in this ZIP, however large the ZIP). */
    private static final double MIN_SHARE_OF_PLACE = 0.5;

    /**
     * The place naming each ZIP area. First the place holding the ZIP's interior point. When that point lies in no
     * place (a ZIP mostly of park, farmland or unincorporated land), the place sharing the most area with the ZIP, if
     * it covers at least {@value #MIN_SHARE_OF_ZIP} of the ZIP or has at least {@value #MIN_SHARE_OF_PLACE} of its own
     * area in it: 33034, mostly Everglades, is named after Florida City (63 % of the city lies in it) and no longer
     * after the county of a point in the park; a sliver of a neighbouring place names nothing, and the county is used.
     * Areas are compared in square degrees, a ratio within one ZIP, so the projection does not matter.
     */
    private static final String ZIP_TOWN = """
            town_at_point AS (
                SELECT DISTINCT ON (z.zcta) z.zcta, p.name || ', ' || p.state_code AS town
                FROM place_boundaries p
                JOIN zcta_boundaries z ON p.geom && z.geom AND ST_Intersects(p.geom, ST_PointOnSurface(z.geom))
                ORDER BY z.zcta, p.place_type = 'CDP', p.land_area_m2 NULLS LAST, p.geoid),
            town_by_overlap AS (
                SELECT DISTINCT ON (o.zcta) o.zcta, o.town
                FROM (SELECT z.zcta, p.geoid, p.name || ', ' || p.state_code AS town,
                             ST_Area(ST_Intersection(p.geom, z.geom)) AS shared, ST_Area(z.geom) AS zip_area,
                             ST_Area(p.geom) AS place_area
                      FROM zcta_boundaries z
                      JOIN place_boundaries p ON p.geom && z.geom AND ST_Intersects(p.geom, z.geom)
                      WHERE NOT EXISTS (SELECT 1 FROM town_at_point t WHERE t.zcta = z.zcta)) o
                WHERE o.shared >= %1$s * o.zip_area OR o.shared >= %2$s * o.place_area
                ORDER BY o.zcta, o.shared DESC, o.geoid),
            town_of AS (SELECT zcta, town FROM town_at_point UNION ALL SELECT zcta, town FROM town_by_overlap)"""
            .formatted(MIN_SHARE_OF_ZIP, MIN_SHARE_OF_PLACE);

    private static final String NO_ZIP_TOWN =
            "town_of AS (SELECT z.zcta, CAST(NULL AS text) AS town FROM zcta_boundaries z WHERE false)";

    private static final String NEIGHBORHOODS = INSERT + """
            SELECT 'NEIGHBORHOOD', CAST(n.id AS varchar(20)), n.name,
                   n.name || ', ' || n.municipality || ', ' || n.state_code,
                   n.state_code, n.county_fips5s, place_search_text(n.name), NULL,
                   %s,
                   %s,
                   %s
            FROM neighborhood_boundaries n CROSS JOIN LATERAL (SELECT n.geom AS g) b
            """.formatted(BOX_AND_AREA, PARCEL_INSIDE, IN_STATE_WITH_DATA.formatted("n.state_code"));

    private static final String COUNTS = "SELECT place_type, count(*) FROM place_search_index GROUP BY place_type";

    private final JdbcTemplate jdbc;

    @Override
    public boolean hasTable(String table) {
        return Boolean.TRUE.equals(jdbc.queryForObject(TABLE_EXISTS, Boolean.class, table));
    }

    @Override
    public String searchText(String query) {
        String text = jdbc.queryForObject(SEARCH_TEXT, String.class, query);
        return text == null ? "" : text;
    }

    @Override
    public List<PlaceMatch> places(String searchText, boolean fuzzy, PlaceType exactFirst, int limit) {
        // the search form holds only letters, digits and single spaces: no LIKE wildcard to escape
        String prefix = searchText + "%";
        String word = "% " + searchText + "%";
        String first = exactFirst == null ? "" : exactFirst.name();
        return jdbc.query(PLACES, (rs, row) -> new PlaceMatch(PlaceType.valueOf(rs.getString("place_type")),
                rs.getString("place_id").trim(), rs.getString("name"), rs.getString("label"),
                trimmed(rs.getString("state_code")), counties(rs.getArray("county_fips5s")),
                rs.getObject("min_lng", Double.class), rs.getObject("min_lat", Double.class),
                rs.getObject("max_lng", Double.class), rs.getObject("max_lat", Double.class),
                rs.getBoolean("has_data")),
                prefix, prefix, word, searchText, searchText, searchText, prefix, prefix, word, fuzzy, searchText,
                first, limit);
    }

    @Override
    public List<AddressMatch> addresses(int houseNumber, String text, int limit) {
        String prefix = text.toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
                + "%";
        return jdbc.query(ADDRESSES, (rs, row) -> new AddressMatch(rs.getLong("property_id"), rs.getString("label")),
                houseNumber, prefix, text, ADDRESS_SIMILARITY, prefix, text, limit);
    }

    @Override
    public Map<PlaceType, Integer> rebuildIndex() {
        jdbc.queryForObject(LOCK, Object.class, REBUILD_LOCK);
        jdbc.update(CLEAR);
        jdbc.update(STATES);
        jdbc.update(COUNTIES);
        boolean places = hasTable(PlaceType.CITY.outlineTable());
        if (places) jdbc.update(CITIES);
        if (hasTable(PlaceType.ZIP.outlineTable())) jdbc.update(ZIPS.formatted(BOX_AND_AREA, PARCEL_INSIDE,
                IN_STATE_WITH_DATA.formatted("z.state_code"), places ? ZIP_TOWN : NO_ZIP_TOWN));
        if (hasTable(PlaceType.NEIGHBORHOOD.outlineTable())) jdbc.update(NEIGHBORHOODS);
        Map<PlaceType, Integer> counts = new EnumMap<>(PlaceType.class);
        jdbc.query(COUNTS, rs -> {
            counts.put(PlaceType.valueOf(rs.getString(1)), rs.getInt(2));
        });
        return counts;
    }

    @Override
    public Optional<Long> countyId(String fips) {
        return jdbc.query(COUNTY_ID, (rs, row) -> rs.getLong(1), fips).stream().findFirst();
    }

    @Override
    public List<Long> countyIdsOfState(long stateId) {
        return jdbc.queryForList(STATE_COUNTY_IDS, Long.class, stateId);
    }

    @Override
    public Optional<Geometry> outline(PlaceType type, String id) {
        String sql = OUTLINES.get(type);
        if (sql == null) throw new IllegalArgumentException("A " + type + " is not matched by an outline");
        Object key = type == PlaceType.NEIGHBORHOOD ? (Object) Long.valueOf(id) : id;
        return jdbc.query(sql, (rs, row) -> geometry(rs.getBytes(1)), key).stream().findFirst();
    }

    private static Geometry geometry(byte[] wkb) {
        try {
            Geometry geometry = new WKBReader().read(wkb);
            geometry.setSRID(WGS84_SRID);
            return geometry;
        } catch (ParseException unreadable) {
            throw new IllegalStateException("A stored place outline could not be read", unreadable);
        }
    }

    private static List<String> counties(Array array) throws SQLException {
        if (array == null) return List.of();
        return Arrays.stream((Object[]) array.getArray()).map(value -> value.toString().trim()).toList();
    }

    private static String trimmed(String value) {
        return value == null ? null : value.trim();
    }
}

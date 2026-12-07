package com.geointelli.ai.property.service.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.geointelli.ai.property.service.dto.GeometryDTO;

import lombok.RequiredArgsConstructor;

/**
 * JdbcTemplate implementation of {@link HeatmapReader} (SCRUM-215). Every query starts from the ZIP areas of the
 * county ({@code county_fips5s @> ARRAY[fips]}, GIN index) and joins the market or rent rows on their ZIP code (the
 * {@code (geography_level, geography_code, ...)} indexes of V48 and V60). Outlines are simplified in SQL with
 * {@code ST_SimplifyPreserveTopology}, which keeps every polygon valid, and written as GeoJSON with 5 decimals, as the
 * boundary layers. Listing and rent rows are ACTUAL observations of exactly one calendar month; sale rows (SCRUM-221)
 * cover exactly 3 calendar months, and the county's sales per month come from its 1-month COUNTY rows. Table and
 * column names are constants of this class; the fixed codes of the evidence tables (ZIP, COUNTY, ASKING, SALE, ACTUAL,
 * MONTHLY) are literals; every value of a caller is a bind parameter.
 */
@Repository
@RequiredArgsConstructor
public class JdbcHeatmapReader implements HeatmapReader {

    /** Returned coordinates have 5 decimals (about 1 m), as the boundary layers. */
    private static final int DECIMALS = 5;

    /** The ZIP areas of the county, as text so they compare with the evidence tables' varchar ZIP codes. */
    private static final String COUNTY_ZIPS = """
            WITH zips AS (
                SELECT CAST(zcta AS varchar(5)) AS zcta FROM zcta_boundaries
                WHERE county_fips5s @> ARRAY[CAST(? AS varchar(5))])
            """;

    /**
     * An observation covering exactly one calendar month (the unit of the listing and rent figures); {@code %1$s} is
     * the table alias.
     */
    private static final String CALENDAR_MONTH = """
            EXTRACT(DAY FROM %1$s.period_start) = 1
            AND %1$s.period_end = CAST(%1$s.period_start + INTERVAL '1 month' - INTERVAL '1 day' AS date)""";

    /** SCRUM-221: an observation covering exactly 3 calendar months; {@code %1$s} is the table alias. */
    private static final String THREE_MONTHS = """
            EXTRACT(DAY FROM %1$s.period_start) = 1
            AND %1$s.period_end = CAST(%1$s.period_start + INTERVAL '3 months' - INTERVAL '1 day' AS date)""";

    private static final String LISTING_ROWS = """
            m.geography_level = 'ZIP' AND m.evidence_type = 'ASKING' AND m.observation_kind = 'ACTUAL'
            AND\s""" + CALENDAR_MONTH.formatted("m");

    private static final String RENT_ROWS = """
            r.geography_level = 'ZIP' AND r.observation_kind = 'ACTUAL' AND r.rent_period = 'MONTHLY'
            AND r.bedrooms IS NULL AND r.median_rent IS NOT NULL
            AND\s""" + CALENDAR_MONTH.formatted("r");

    private static final String SALE_ROWS = """
            s.geography_level = 'ZIP' AND s.evidence_type = 'SALE' AND s.observation_kind = 'ACTUAL'
            AND\s""" + THREE_MONTHS.formatted("s");

    private static final String TABLE_EXISTS = "SELECT to_regclass(?) IS NOT NULL";

    private static final String COUNTY = """
            SELECT c.fips_code, c.name, s.code FROM counties c JOIN states s ON s.id = c.state_id
            WHERE c.fips_code = ? ORDER BY c.id LIMIT 1
            """;

    private static final String ZIP_AREAS = """
            SELECT zcta, land_area_m2,
                   ST_AsGeoJSON(ST_Multi(ST_SimplifyPreserveTopology(geom, ?)), %1$d) AS geojson,
                   ST_AsGeoJSON(ST_PointOnSurface(geom), %1$d) AS label
            FROM zcta_boundaries
            WHERE county_fips5s @> ARRAY[CAST(? AS varchar(5))]
            ORDER BY zcta
            """.formatted(DECIMALS);

    private static final String LISTING_SOURCES = COUNTY_ZIPS + """
            SELECT m.source, count(DISTINCT m.geography_code) AS zip_count
            FROM market_evidence_observations m JOIN zips z ON z.zcta = m.geography_code
            WHERE\s""" + LISTING_ROWS + """

            GROUP BY m.source
            ORDER BY zip_count DESC, m.source
            """;

    private static final String NEWEST_LISTING_MONTHS = COUNTY_ZIPS + """
            , months AS (
                SELECT m.geography_code AS zcta, m.period_start, m.period_end, m.active_listing_count,
                       m.median_asking_price, m.median_asking_price_per_sqft
                FROM market_evidence_observations m JOIN zips z ON z.zcta = m.geography_code
                WHERE m.source = ? AND\s""" + LISTING_ROWS + """
            ),
            newest AS (SELECT DISTINCT ON (zcta) * FROM months ORDER BY zcta, period_start DESC)
            SELECT n.zcta, n.period_start, n.period_end, n.active_listing_count, n.median_asking_price,
                   n.median_asking_price_per_sqft, p.period_start AS previous_start, p.period_end AS previous_end,
                   p.active_listing_count AS previous_active, p.median_asking_price AS previous_price
            FROM newest n
            LEFT JOIN months p ON p.zcta = n.zcta AND p.period_start = CAST(n.period_start - INTERVAL '1 year' AS date)
            ORDER BY n.zcta
            """;

    private static final String RENT_SOURCES = COUNTY_ZIPS + """
            SELECT r.source, r.evidence_type, count(DISTINCT r.geography_code) AS zip_count
            FROM rent_evidence_observations r JOIN zips z ON z.zcta = r.geography_code
            WHERE\s""" + RENT_ROWS + """

            GROUP BY r.source, r.evidence_type
            ORDER BY zip_count DESC, r.evidence_type = 'ASKING' DESC, r.source, r.evidence_type
            """;

    private static final String NEWEST_RENTS = COUNTY_ZIPS + """
            SELECT DISTINCT ON (r.geography_code) r.geography_code AS zcta, r.period_start, r.period_end,
                   r.median_rent, r.sample_count
            FROM rent_evidence_observations r JOIN zips z ON z.zcta = r.geography_code
            WHERE r.source = ? AND r.evidence_type = ? AND\s""" + RENT_ROWS + """

            ORDER BY r.geography_code, r.period_start DESC
            """;

    private static final String SALE_SOURCES = COUNTY_ZIPS + """
            SELECT s.source, count(DISTINCT s.geography_code) AS zip_count
            FROM market_evidence_observations s JOIN zips z ON z.zcta = s.geography_code
            WHERE\s""" + SALE_ROWS + """

            GROUP BY s.source
            ORDER BY zip_count DESC, s.source
            """;

    private static final String SALE_WINDOW_ENDS = COUNTY_ZIPS + """
            SELECT DISTINCT s.period_end
            FROM market_evidence_observations s JOIN zips z ON z.zcta = s.geography_code
            WHERE s.source = ? AND\s""" + SALE_ROWS + """

            ORDER BY s.period_end DESC
            """;

    private static final String COUNTY_SALE_MONTHS = """
            SELECT s.period_start, s.sale_count
            FROM market_evidence_observations s
            WHERE s.geography_level = 'COUNTY' AND s.geography_code = ? AND s.source = ?
              AND s.evidence_type = 'SALE' AND s.observation_kind = 'ACTUAL' AND s.sale_count IS NOT NULL
              AND\s""" + CALENDAR_MONTH.formatted("s") + """

            ORDER BY s.period_start
            """;

    private static final String SALE_WINDOWS = COUNTY_ZIPS + """
            SELECT s.geography_code AS zcta, s.period_start, s.period_end, s.sale_count, s.median_sale_price,
                   s.median_sale_price_per_sqft
            FROM market_evidence_observations s JOIN zips z ON z.zcta = s.geography_code
            WHERE s.source = ? AND s.period_end = ? AND\s""" + SALE_ROWS + """

            ORDER BY s.geography_code
            """;

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    @Override
    public boolean hasTable(String table) {
        return Boolean.TRUE.equals(jdbc.queryForObject(TABLE_EXISTS, Boolean.class, table));
    }

    @Override
    public Optional<CountyRow> county(String countyFips5) {
        return jdbc.query(COUNTY, (rs, row) -> new CountyRow(rs.getString(1).trim(), rs.getString(2),
                rs.getString(3)), countyFips5).stream().findFirst();
    }

    @Override
    public List<ZipArea> zipAreas(String countyFips5, double toleranceDegrees) {
        return jdbc.query(ZIP_AREAS, (rs, row) -> new ZipArea(rs.getString("zcta").trim(),
                rs.getObject("land_area_m2", Long.class), geometry(rs.getString("geojson")),
                geometry(rs.getString("label"))), toleranceDegrees, countyFips5);
    }

    @Override
    public List<SourceCoverage> listingSources(String countyFips5) {
        return jdbc.query(LISTING_SOURCES, (rs, row) -> new SourceCoverage(rs.getString("source"), null,
                rs.getInt("zip_count")), countyFips5);
    }

    @Override
    public List<ListingMonth> newestListingMonths(String countyFips5, String source) {
        return jdbc.query(NEWEST_LISTING_MONTHS, (rs, row) -> new ListingMonth(rs.getString("zcta"),
                date(rs, "period_start"), date(rs, "period_end"), rs.getObject("active_listing_count", Integer.class),
                rs.getBigDecimal("median_asking_price"), rs.getBigDecimal("median_asking_price_per_sqft"),
                date(rs, "previous_start"), date(rs, "previous_end"), rs.getObject("previous_active", Integer.class),
                rs.getBigDecimal("previous_price")), countyFips5, source);
    }

    @Override
    public List<SourceCoverage> rentSources(String countyFips5) {
        return jdbc.query(RENT_SOURCES, (rs, row) -> new SourceCoverage(rs.getString("source"),
                rs.getString("evidence_type"), rs.getInt("zip_count")), countyFips5);
    }

    @Override
    public List<RentObservation> newestRents(String countyFips5, String source, String evidenceType) {
        return jdbc.query(NEWEST_RENTS, (rs, row) -> new RentObservation(rs.getString("zcta"),
                date(rs, "period_start"), date(rs, "period_end"), rs.getBigDecimal("median_rent"),
                rs.getObject("sample_count", Integer.class)), countyFips5, source, evidenceType);
    }

    @Override
    public List<SourceCoverage> saleSources(String countyFips5) {
        return jdbc.query(SALE_SOURCES, (rs, row) -> new SourceCoverage(rs.getString("source"), null,
                rs.getInt("zip_count")), countyFips5);
    }

    @Override
    public List<LocalDate> saleWindowEnds(String countyFips5, String source) {
        return jdbc.query(SALE_WINDOW_ENDS, (rs, row) -> date(rs, "period_end"), countyFips5, source);
    }

    @Override
    public List<CountySaleMonth> countySaleMonths(String countyFips5, String source) {
        return jdbc.query(COUNTY_SALE_MONTHS, (rs, row) -> new CountySaleMonth(date(rs, "period_start"),
                rs.getInt("sale_count")), countyFips5, source);
    }

    @Override
    public List<SaleWindow> saleWindows(String countyFips5, String source, LocalDate periodEnd) {
        return jdbc.query(SALE_WINDOWS, (rs, row) -> new SaleWindow(rs.getString("zcta"), date(rs, "period_start"),
                        date(rs, "period_end"), rs.getObject("sale_count", Integer.class),
                        rs.getBigDecimal("median_sale_price"), rs.getBigDecimal("median_sale_price_per_sqft")),
                countyFips5, source, periodEnd);
    }

    private static LocalDate date(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, LocalDate.class);
    }

    private GeometryDTO geometry(String geoJson) {
        try {
            JsonNode node = objectMapper.readTree(geoJson);
            return new GeometryDTO(node.get("type").asText(), objectMapper.treeToValue(node.get("coordinates"), Object.class));
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("A stored ZIP area could not be written as GeoJSON", error);
        }
    }
}

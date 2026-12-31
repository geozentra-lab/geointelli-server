package com.geointelli.ai.property.service.repository;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.StringJoiner;

import javax.sql.DataSource;

import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.geointelli.ai.property.service.enums.Amenity;

/**
 * SQL behind {@link AmenityIndexReader}, for PostgreSQL 15 and later and H2 ({@code regexp_like}, window functions).
 * The keyword patterns of {@link Amenity} are written into the statement as text: they are constants of the code,
 * never input.
 */
@Repository
public class JdbcAmenityIndexReader implements AmenityIndexReader {

    /** A rebuild reads every extra feature: about 5 minutes on RDS in December 2026 (25 million rows). */
    private static final int QUERY_TIMEOUT_SECONDS = 30 * 60;

    /** Key of the transaction-level advisory lock held by a rebuild, so two servers do not rebuild at once. */
    private static final long REBUILD_LOCK = 1_240_001L;

    private static final String TRY_LOCK = "SELECT pg_try_advisory_xact_lock(?)";

    private static final String TABLES = """
            SELECT count(*) FROM information_schema.tables
            WHERE lower(table_name) IN ('property_amenities', 'county_amenity_coverage')
              AND lower(table_schema) = lower(current_schema)""";

    /**
     * One row per property and amenity, from the described features of the property's latest roll year (the latest
     * of all its features, described or not). A feature without a roll year counts only when the property has no roll
     * year at all.
     */
    private static final String FILL_PROPERTIES = """
            INSERT INTO property_amenities (property_id, amenity, roll_year)
            SELECT f.property_id, a.amenity, MAX(f.roll_year)
            FROM (
                SELECT e.property_id, e.roll_year, upper(e.description) AS description,
                       MAX(e.roll_year) OVER (PARTITION BY e.property_id) AS latest_year
                FROM extra_features e
            ) f
            JOIN (VALUES %s) AS a (amenity, include_pattern, exclude_pattern)
              ON regexp_like(f.description, a.include_pattern)
             AND (a.exclude_pattern IS NULL OR NOT regexp_like(f.description, a.exclude_pattern))
            WHERE f.description IS NOT NULL AND (f.roll_year = f.latest_year OR f.latest_year IS NULL)
            GROUP BY f.property_id, a.amenity""".formatted(amenityRows());

    /** Per county and amenity shown there: the properties showing it, and those with any described feature. */
    private static final String FILL_COVERAGE = """
            INSERT INTO county_amenity_coverage (county_id, amenity, properties_showing, properties_with_features)
            SELECT s.county_id, s.amenity, s.showing, w.with_features
            FROM (
                SELECT p.county_id, a.amenity, COUNT(*) AS showing
                FROM property_amenities a
                JOIN properties p ON p.id = a.property_id
                WHERE p.county_id IS NOT NULL
                GROUP BY p.county_id, a.amenity
            ) s
            JOIN (
                SELECT p.county_id, COUNT(DISTINCT e.property_id) AS with_features
                FROM extra_features e
                JOIN properties p ON p.id = e.property_id
                WHERE p.county_id IS NOT NULL AND e.description IS NOT NULL
                GROUP BY p.county_id
            ) w ON w.county_id = s.county_id""";

    private static final String COUNTS = "SELECT amenity, COUNT(*) FROM property_amenities GROUP BY amenity";

    private static final String COVERAGE = """
            SELECT county_id, amenity, properties_showing, properties_with_features
            FROM county_amenity_coverage ORDER BY county_id, amenity""";

    private final JdbcTemplate jdbc;
    private volatile Boolean postgres;

    /**
     * Uses its own {@link JdbcTemplate}, so the long timeout of a rebuild applies to no other query.
     *
     * @param dataSource the application's database
     */
    public JdbcAmenityIndexReader(DataSource dataSource) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.jdbc.setQueryTimeout(QUERY_TIMEOUT_SECONDS);
    }

    /** {@inheritDoc} */
    @Override
    public boolean tablesExist() {
        Number found = jdbc.queryForObject(TABLES, Number.class);
        return found != null && found.intValue() == 2;
    }

    /** {@inheritDoc} */
    @Override
    public Optional<Map<Amenity, Integer>> rebuild() {
        // H2, which the tests use, has no advisory locks
        if (isPostgres() && !Boolean.TRUE.equals(jdbc.queryForObject(TRY_LOCK, Boolean.class, REBUILD_LOCK))) {
            return Optional.empty();
        }
        jdbc.update("DELETE FROM county_amenity_coverage");
        jdbc.update("DELETE FROM property_amenities");
        jdbc.update(FILL_PROPERTIES);
        jdbc.update(FILL_COVERAGE);
        Map<Amenity, Integer> counts = new EnumMap<>(Amenity.class);
        for (Amenity amenity : Amenity.values()) counts.put(amenity, 0);
        jdbc.query(COUNTS, row -> {
            counts.put(Amenity.valueOf(row.getString(1)), row.getInt(2));
        });
        return Optional.of(counts);
    }

    /** {@inheritDoc} */
    @Override
    public List<CountyCoverage> coverage() {
        return jdbc.query(COVERAGE, (row, n) -> new CountyCoverage(row.getLong("county_id"),
            Amenity.valueOf(row.getString("amenity")), row.getLong("properties_showing"),
            row.getLong("properties_with_features")));
    }

    private boolean isPostgres() {
        if (postgres == null) {
            postgres = "PostgreSQL".equals(jdbc.execute((ConnectionCallback<String>) connection ->
                connection.getMetaData().getDatabaseProductName()));
        }
        return postgres;
    }

    /** {@code ('POOL', '<include>', '<exclude>'), ...}: one row per amenity, a missing exclusion as NULL. */
    private static String amenityRows() {
        StringJoiner rows = new StringJoiner(",\n         ");
        for (Amenity amenity : Amenity.values()) {
            rows.add("(" + text(amenity.name()) + ", " + text(amenity.include()) + ", "
                + (amenity.exclude() == null ? "CAST(NULL AS VARCHAR)" : text(amenity.exclude())) + ")");
        }
        return rows.toString();
    }

    private static String text(String value) { return "'" + value.replace("'", "''") + "'"; }
}

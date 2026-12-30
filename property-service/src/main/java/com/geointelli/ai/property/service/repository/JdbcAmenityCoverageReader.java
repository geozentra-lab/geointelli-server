package com.geointelli.ai.property.service.repository;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.sql.DataSource;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.geointelli.ai.property.service.enums.Amenity;

/**
 * SQL behind {@link AmenityCoverageReader}: one pass over {@code extra_features} grouped by county, with a 1 or 0
 * column per amenity, using the patterns of {@link Amenity} with {@code regexp_like} (PostgreSQL 15 and later, H2).
 */
@Repository
public class JdbcAmenityCoverageReader implements AmenityCoverageReader {

    /** The pass reads every extra feature (14 million rows on RDS: 165 s in December 2026), not a search's seconds. */
    private static final int QUERY_TIMEOUT_SECONDS = 30 * 60;
    private static final String SQL = buildQuery();

    private final JdbcTemplate jdbc;

    /**
     * Uses its own {@link JdbcTemplate}, so the long timeout of this pass applies to no other query.
     *
     * @param dataSource the application's database
     */
    public JdbcAmenityCoverageReader(DataSource dataSource) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.jdbc.setQueryTimeout(QUERY_TIMEOUT_SECONDS);
    }

    /** {@inheritDoc} */
    @Override
    public Map<Amenity, Set<Long>> countiesPublishingEachAmenity() {
        Map<Amenity, Set<Long>> counties = new EnumMap<>(Amenity.class);
        for (Amenity amenity : Amenity.values()) counties.put(amenity, new HashSet<>());
        jdbc.query(SQL, row -> {
            long county = row.getLong("county_id");
            for (Amenity amenity : Amenity.values()) {
                if (row.getInt(column(amenity)) == 1) counties.get(amenity).add(county);
            }
        }, parameters());
        Map<Amenity, Set<Long>> frozen = new EnumMap<>(Amenity.class);
        counties.forEach((amenity, ids) -> frozen.put(amenity, Set.copyOf(ids)));
        return frozen;
    }

    /**
     * One row per county having extra features, with a 1 or 0 column per amenity. The patterns are bound in the order
     * of {@link #parameters()}.
     */
    private static String buildQuery() {
        StringBuilder sql = new StringBuilder("SELECT p.county_id");
        for (Amenity amenity : Amenity.values()) {
            sql.append(",\n    MAX(CASE WHEN regexp_like(upper(e.description), ?)");
            if (amenity.exclude() != null) sql.append(" AND NOT regexp_like(upper(e.description), ?)");
            sql.append(" THEN 1 ELSE 0 END) AS ").append(column(amenity));
        }
        return sql.append("""

                FROM extra_features e JOIN properties p ON p.id = e.property_id
                WHERE p.county_id IS NOT NULL AND e.description IS NOT NULL
                GROUP BY p.county_id""").toString();
    }

    private static Object[] parameters() {
        List<Object> values = new ArrayList<>();
        for (Amenity amenity : Amenity.values()) {
            values.add(amenity.include());
            if (amenity.exclude() != null) values.add(amenity.exclude());
        }
        return values.toArray();
    }

    private static String column(Amenity amenity) { return "has_" + amenity.name().toLowerCase(Locale.ROOT); }
}

package com.geointelli.ai.property.service.repository;

import java.sql.Array;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Reads and replaces the ZIP codes a realtor works in (SCRUM-251, table {@code realtor_service_zips}, V74), and reads
 * the reference data their validation needs: the ZIP areas of {@code zcta_boundaries} (V62), the counties' FIPS codes
 * and the states of the realtor's valid licenses.
 *
 * <p>A stored ZIP counts only while {@link #ACTIVE_SERVICE_ZIP} holds; the rows themselves are never removed when a
 * license expires or the realtor role is revoked, so they count again after a renewal.
 */
@Repository
public class JdbcRealtorServiceZipRepository {

    /**
     * SQL condition on a row {@code z} of {@code realtor_service_zips} joined to its area {@code b}
     * ({@code zcta_boundaries}): the ZIP counts today (parameter {@code ?} = today, used once). The realtor is an
     * active realtor by the rule of {@code UserRepository.ACTIVE_REALTOR} (an account linked to Keycloak, a VERIFIED
     * license with no expiration date or one not before today, and GeoZentra's latest realtor event, if any, not a
     * revocation), with that license in the ZIP's state. For other features that use the service areas, for example
     * offering a property's realtors.
     */
    public static final String ACTIVE_SERVICE_ZIP = """
            EXISTS (SELECT 1 FROM users u WHERE u.id = z.user_id AND btrim(u.keycloak_user_id) <> '')
            AND EXISTS (SELECT 1 FROM realtor_license_verifications v
                    WHERE v.user_id = z.user_id AND v.status = 'VERIFIED' AND v.licensing_state = b.state_code
                      AND (v.license_expiration_date IS NULL OR v.license_expiration_date >= ?))
            AND COALESCE((SELECT MAX(e.id) FROM role_grant_events e
                          WHERE e.user_id = z.user_id AND e.role = 'realtor' AND e.action = 'REVOKE'), 0)
                <= COALESCE((SELECT MAX(g.id) FROM role_grant_events g
                             WHERE g.user_id = z.user_id AND g.role = 'realtor' AND g.action = 'GRANT'), 0)
            """;

    private static final String FIND_FOR_USER = """
            SELECT z.zcta, b.state_code,
                   ARRAY(SELECT c.name FROM counties c
                         WHERE c.fips_code = ANY (b.county_fips5s) ORDER BY c.name) AS county_names,
                   (%s) AS active, z.created_at
            FROM realtor_service_zips z
            JOIN zcta_boundaries b ON b.zcta = z.zcta
            WHERE z.user_id = ?
            ORDER BY z.zcta
            """.formatted(ACTIVE_SERVICE_ZIP);

    private final JdbcTemplate jdbc;

    /**
     * Creates the repository.
     *
     * @param jdbc JDBC template of the application database
     */
    public JdbcRealtorServiceZipRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** One stored ZIP of a realtor, with its state, the names of its counties and whether it counts today. */
    public record ServiceZipRow(String zcta, String stateCode, List<String> countyNames, boolean active,
                                java.time.Instant createdAt) {
    }

    /** One ZIP area of a county: the county asked for, the ZIP and the ZIP's primary state. */
    public record CountyZipRow(long countyId, String zcta, String stateCode) {
    }

    /** One county asked for: its name, its state's code and its FIPS code ({@code null} when the county has none). */
    public record CountyRow(long id, String name, String stateCode, String fipsCode) {
    }

    /**
     * Returns the realtor's stored ZIPs in ZIP order.
     *
     * @param userId the realtor's user id
     * @param today  the date the licenses must be valid on
     * @return the stored ZIPs, empty when there are none
     */
    public List<ServiceZipRow> findForUser(long userId, LocalDate today) {
        return jdbc.query(FIND_FOR_USER, (rs, n) -> new ServiceZipRow(rs.getString("zcta"), rs.getString("state_code"),
                strings(rs.getArray("county_names")), rs.getBoolean("active"),
                rs.getTimestamp("created_at").toInstant()), Date.valueOf(today), userId);
    }

    /**
     * Locks the realtor's {@code users} row until the current transaction ends, so two replacements of the same list
     * run one after the other and the second one reads what the first one stored. {@code FOR NO KEY UPDATE} does not
     * block inserts into other tables that reference the user.
     *
     * @param userId the realtor's user id
     */
    public void lockOwner(long userId) {
        jdbc.queryForList("SELECT id FROM users WHERE id = ? FOR NO KEY UPDATE", Long.class, userId);
    }

    /**
     * Returns the ZIPs the realtor has stored, whether or not they count today.
     *
     * @param userId the realtor's user id
     * @return the stored ZIPs in ZIP order, empty when there are none
     */
    public Set<String> storedZips(long userId) {
        return new LinkedHashSet<>(jdbc.queryForList(
                "SELECT zcta FROM realtor_service_zips WHERE user_id = ? ORDER BY zcta", String.class, userId));
    }

    /**
     * Returns the primary state of each of the ZIPs that exists in {@code zcta_boundaries}; a missing ZIP has no entry.
     *
     * @param zips five-digit ZIP codes
     * @return state code by ZIP
     */
    public Map<String, String> statesOfZips(Collection<String> zips) {
        Map<String, String> states = new LinkedHashMap<>();
        if (zips.isEmpty()) return states;
        jdbc.query("SELECT zcta, state_code FROM zcta_boundaries WHERE zcta = ANY (?)",
                rs -> { states.put(rs.getString(1), rs.getString(2)); },
                (Object) zips.toArray(String[]::new));
        return states;
    }

    /**
     * Returns the counties that exist among the ids, with their state and FIPS codes.
     *
     * @param countyIds county ids
     * @return county by id; an unknown id has no entry
     */
    public Map<Long, CountyRow> counties(Collection<Long> countyIds) {
        Map<Long, CountyRow> counties = new LinkedHashMap<>();
        if (countyIds.isEmpty()) return counties;
        jdbc.query("""
                SELECT c.id, c.name, s.code, c.fips_code FROM counties c JOIN states s ON s.id = c.state_id
                WHERE c.id = ANY (?)
                """, rs -> {
                    counties.put(rs.getLong(1), new CountyRow(rs.getLong(1), rs.getString(2), rs.getString(3),
                            rs.getString(4)));
                },
                (Object) countyIds.toArray(Long[]::new));
        return counties;
    }

    /**
     * Returns every ZIP area whose {@code county_fips5s} contains the FIPS code of one of the counties (index
     * {@code idx_zcta_boundaries_counties}), in county then ZIP order. A ZIP of several of the counties is returned
     * once per county.
     *
     * @param countyIds county ids; counties without a FIPS code return nothing
     * @return the counties' ZIP areas
     */
    public List<CountyZipRow> zipsOfCounties(Collection<Long> countyIds) {
        if (countyIds.isEmpty()) return List.of();
        return jdbc.query("""
                SELECT c.id, b.zcta, b.state_code
                FROM counties c
                JOIN zcta_boundaries b ON b.county_fips5s @> ARRAY[c.fips_code::varchar(5)]
                WHERE c.id = ANY (?) AND c.fips_code IS NOT NULL
                ORDER BY c.id, b.zcta
                """, (rs, n) -> new CountyZipRow(rs.getLong(1), rs.getString(2), rs.getString(3)),
                (Object) countyIds.toArray(Long[]::new));
    }

    /**
     * Returns the states in which the user holds a VERIFIED license with no expiration date or one not before today.
     *
     * @param userId the user id
     * @param today  the date the licenses must be valid on
     * @return state codes, empty when the user holds no valid license
     */
    public Set<String> licensedStates(long userId, LocalDate today) {
        return new LinkedHashSet<>(jdbc.queryForList("""
                SELECT DISTINCT licensing_state FROM realtor_license_verifications
                WHERE user_id = ? AND status = 'VERIFIED'
                  AND (license_expiration_date IS NULL OR license_expiration_date >= ?)
                ORDER BY licensing_state
                """, String.class, userId, Date.valueOf(today)));
    }

    /**
     * Replaces the realtor's ZIPs with the given ones. Must run in the caller's transaction, after
     * {@link #lockOwner(long)}, so the list is never half replaced and two replacements never mix their lists. A ZIP
     * kept from the old list keeps its {@code created_at}.
     *
     * @param userId the realtor's user id
     * @param zips   the new ZIPs, without repeats; empty clears the list
     */
    public void replace(long userId, Collection<String> zips) {
        String[] keep = zips.toArray(String[]::new);
        jdbc.update("DELETE FROM realtor_service_zips WHERE user_id = ? AND NOT (zcta = ANY (?))", userId, keep);
        if (keep.length == 0) return;
        jdbc.update("""
                INSERT INTO realtor_service_zips (user_id, zcta)
                SELECT ?, z FROM unnest(CAST(? AS char(5)[])) AS z
                ON CONFLICT (user_id, zcta) DO NOTHING
                """, userId, keep);
    }

    private static List<String> strings(Array array) throws java.sql.SQLException {
        if (array == null) return List.of();
        return new ArrayList<>(Arrays.asList((String[]) array.getArray()));
    }
}

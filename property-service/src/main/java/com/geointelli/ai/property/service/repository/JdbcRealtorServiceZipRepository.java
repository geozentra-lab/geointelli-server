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

import com.geointelli.ai.property.service.enums.ServiceZipSuggestionSource;

/**
 * Reads and replaces the ZIP codes a realtor works in (SCRUM-251, table {@code realtor_service_zips}, V74), and reads
 * the reference data their validation needs: the ZIP areas of {@code zcta_boundaries} (V62), the counties' FIPS codes
 * and the states of the realtor's valid licenses. Also reads the ZIPs suggested from the realtor's deals, target
 * counties and leads.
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

    /**
     * Suggestion candidates: deal ZIPs, then target-county ZIPs, then lead ZIPs, each source in its own order. A
     * property's ZIP is the first five digits of {@code addresses.zip} (ZIP+4 is stored as "33131-1234") and must be a
     * ZIP area of {@code zcta_boundaries}, which gives its state. Cancelled deals and lost leads are left out.
     * Parameters: the user id three times.
     *
     * <p>Each source looks up its own ZIP areas. The address ZIP is cast to {@code CHAR(5)}, the type of
     * {@code zcta_boundaries.zcta}: compared as text, the unique index on {@code zcta} cannot be used and every
     * request would read the whole table.
     */
    private static final String SUGGESTION_CANDIDATES = """
            WITH candidates AS (
                SELECT b.zcta, b.state_code, b.county_fips5s, 1 AS source_rank,
                       row_number() OVER (ORDER BY t.updated_at DESC, t.id DESC) AS source_order,
                       'DEAL' AS source, t.id AS source_id, t.title AS label
                FROM crm_transactions t
                JOIN addresses a ON a.property_id = t.property_id
                JOIN zcta_boundaries b ON b.zcta = CAST(substring(btrim(a.zip) FROM 1 FOR 5) AS CHAR(5))
                WHERE t.user_id = ? AND t.stage <> 'CANCELLED'
                UNION ALL
                SELECT b.zcta, b.state_code, b.county_fips5s, 2,
                       row_number() OVER (ORDER BY tc.position, b.zcta), 'TARGET_COUNTY', c.id, c.name
                FROM user_target_counties tc
                JOIN counties c ON c.id = tc.county_id
                JOIN zcta_boundaries b ON b.county_fips5s @> ARRAY[c.fips_code::varchar(5)]
                WHERE tc.user_id = ? AND c.fips_code IS NOT NULL
                UNION ALL
                SELECT b.zcta, b.state_code, b.county_fips5s, 3,
                       row_number() OVER (ORDER BY l.updated_at DESC, l.id DESC), 'LEAD', l.id, l.title
                FROM crm_leads l
                JOIN addresses a ON a.property_id = l.property_id
                JOIN zcta_boundaries b ON b.zcta = CAST(substring(btrim(a.zip) FROM 1 FOR 5) AS CHAR(5))
                WHERE l.user_id = ? AND l.stage <> 'LOST'
            )
            SELECT x.zcta, x.state_code, x.source, x.source_id, x.label,
                   ARRAY(SELECT c.name FROM counties c
                         WHERE c.fips_code = ANY (x.county_fips5s) ORDER BY c.name) AS county_names
            FROM candidates x
            ORDER BY x.source_rank, x.source_order
            """;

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

    /**
     * One suggestion candidate: a ZIP, its state and county names, and the deal, county or lead it comes from with
     * that row's title or name.
     */
    public record SuggestionRow(String zcta, String stateCode, List<String> countyNames,
                                ServiceZipSuggestionSource source, long sourceId, String label) {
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
     * Returns the suggestion candidates of a realtor: the ZIPs of their deals' properties (newest deal
     * first, cancelled deals left out), then the ZIP areas of their target counties (in the profile's order, then ZIP
     * order), then the ZIPs of their leads' properties (newest lead first, lost leads left out). A ZIP may appear
     * several times; licenses and the stored list are not checked here. Properties without an address, a ZIP or a
     * ZIP area are left out.
     *
     * @param userId the realtor's user id
     * @return the candidates in suggestion order, empty when the realtor has none
     */
    public List<SuggestionRow> suggestionCandidates(long userId) {
        return jdbc.query(SUGGESTION_CANDIDATES, (rs, n) -> new SuggestionRow(rs.getString("zcta"),
                rs.getString("state_code"), strings(rs.getArray("county_names")),
                ServiceZipSuggestionSource.valueOf(rs.getString("source")), rs.getLong("source_id"),
                rs.getString("label")), userId, userId, userId);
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

package com.geointelli.ai.property.service.repository;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Reads the listings, counties, towns, addresses and parcels that the matching of SCRUM-120 compares, and writes the
 * outcomes into listing_property_matches (V70), with plain SQL like the listing import: these tables may not exist yet
 * on a database where V66, V68, V69 or V70 has not been applied, and the application must still start.
 *
 * <p>Properties are never looked up by folio: a folio is unique only within a county and, in Connecticut, within a
 * town of the planning region. The candidates come from the address and from the parcel under the listing's point.
 */
@Repository
public class ListingMatchJdbcRepository {

    /**
     * Most address or parcel candidates used for one listing. One row more is read, so that a cut list is never taken
     * for the whole one: more candidates than this make the listing AMBIGUOUS TOO_MANY_CANDIDATES, never a link.
     */
    public static final int MAX_CANDIDATES = 500;

    private final NamedParameterJdbcTemplate jdbc;

    public ListingMatchJdbcRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** A listing with the fields the matching compares. */
    public record ListingToMatch(long id, String sourceCode, String streetNumber, String streetDirection,
                                 String streetName, String streetSuffix, String unit, String city, String zipCode,
                                 BigDecimal latitude, BigDecimal longitude, String countyFips, Instant updatedAt) {
    }

    /** A county or county equivalent; {@code type} REGION for the Connecticut planning regions. */
    public record CountyRef(long id, String fipsCode, String name, String type) {
    }

    /** A town or a nested borough/city of county_subdivisions (V68). */
    public record SubdivisionRef(long id, long countyId, Long parentSubdivisionId, String geoid, String name,
                                 String type) {
    }

    /**
     * A property whose address has the listing's house number (and ZIP), with its address parts; {@code hasUnits} when
     * other properties name it as their parent (a building whose units are properties of their own).
     */
    public record AddressCandidate(long propertyId, Long parentPropertyId, Long countyId, Long subdivisionId,
                                   String folio, String streetPrefix, String streetName, String streetSuffix,
                                   String streetSuffixDirection, String unit, String zip, boolean hasUnits) {
    }

    /** A property owning a parcel that contains the listing's point. */
    public record ParcelOwner(long propertyId, Long parentPropertyId, Long countyId, Long subdivisionId) {
    }

    /** The stored outcome of a listing, as far as a new run needs it. */
    public record StoredMatch(long listingId, String status, Long propertyId, Long subdivisionId, String method,
                              Instant matchedAt, Instant createdAt) {
    }

    /** One row to write into listing_property_matches. */
    public record MatchRow(long listingId, String status, String reason, Long propertyId, Long subdivisionId,
                           String method, List<Long> candidatePropertyIds, String evidenceJson, Instant matchedAt,
                           Instant listingUpdatedAt) {
    }

    /**
     * The next listings to check, by id after {@code afterId}: listings never checked and listings updated since their
     * last check; with {@code recheckMatched} also the MATCHED ones, and with {@code recheckUnmatched} also the ones
     * not MATCHED (CONFLICT, AMBIGUOUS, UNMATCHED, UNRESOLVED). Without a recheck a checked listing drops out until it
     * changes, so the same call continues where the previous one stopped; a rechecked listing stays in, so a recheck
     * continues with {@code afterId}.
     */
    public List<ListingToMatch> listingsToCheck(String sourceCode, String countyFips, boolean recheckMatched,
                                                boolean recheckUnmatched, long afterId, int limit) {
        String sql = """
                SELECT l.id, l.source_code, l.street_number, l.street_direction, l.street_name, l.street_suffix,
                       l.unit, l.city, l.zip_code, l.latitude, l.longitude, l.county_fips, l.updated_at
                FROM listings l
                LEFT JOIN listing_property_matches m ON m.listing_id = l.id
                WHERE l.id > :afterId
                  AND (CAST(:sourceCode AS VARCHAR) IS NULL OR l.source_code = :sourceCode)
                  AND (CAST(:countyFips AS VARCHAR) IS NULL OR l.county_fips = :countyFips)
                  AND (m.listing_id IS NULL OR m.listing_updated_at < l.updated_at
                       OR (:recheckMatched AND m.status = 'MATCHED')
                       OR (:recheckUnmatched AND m.status <> 'MATCHED'))
                ORDER BY l.id
                LIMIT :limit
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("afterId", afterId).addValue("sourceCode", sourceCode).addValue("countyFips", countyFips)
                .addValue("recheckMatched", recheckMatched).addValue("recheckUnmatched", recheckUnmatched)
                .addValue("limit", limit);
        return jdbc.query(sql, params, (rs, n) -> new ListingToMatch(rs.getLong("id"), rs.getString("source_code"),
                rs.getString("street_number"), rs.getString("street_direction"), rs.getString("street_name"),
                rs.getString("street_suffix"), rs.getString("unit"), rs.getString("city"), rs.getString("zip_code"),
                rs.getBigDecimal("latitude"), rs.getBigDecimal("longitude"), rs.getString("county_fips"),
                instant(rs, "updated_at")));
    }

    /** The county with this FIPS code (stable across environments, unlike the database ids). */
    public Optional<CountyRef> countyByFips(String fipsCode) {
        List<CountyRef> rows = jdbc.query("SELECT id, fips_code, name, type FROM counties WHERE fips_code = :fips",
                Map.of("fips", fipsCode), (rs, n) -> new CountyRef(rs.getLong("id"), rs.getString("fips_code"),
                        rs.getString("name"), rs.getString("type")));
        return rows.stream().findFirst();
    }

    /** Every town and nested borough/city of one county or region. */
    public List<SubdivisionRef> subdivisionsOfCounty(long countyId) {
        return jdbc.query("""
                SELECT id, county_id, parent_subdivision_id, geoid, name, type
                FROM county_subdivisions WHERE county_id = :countyId ORDER BY id
                """, Map.of("countyId", countyId), ListingMatchJdbcRepository::subdivision);
    }

    /** These subdivisions by id, whatever their county (to tell a town of another region). */
    public Map<Long, SubdivisionRef> subdivisionsById(Collection<Long> ids) {
        Map<Long, SubdivisionRef> byId = new HashMap<>();
        if (ids.isEmpty()) {
            return byId;
        }
        jdbc.query("""
                SELECT id, county_id, parent_subdivision_id, geoid, name, type
                FROM county_subdivisions WHERE id IN (:ids)
                """, Map.of("ids", ids), rs -> {
            SubdivisionRef ref = subdivision(rs, 0);
            byId.put(ref.id(), ref);
        });
        return byId;
    }

    /**
     * Properties of one county whose address has this house number, and this 5-digit ZIP when one is given; at most
     * {@link #MAX_CANDIDATES} + 1 rows, so the caller can tell a cut list. The ZIP is read through the (zip, address)
     * index: our ZIP column may hold ZIP+4 ("33160-0000").
     */
    public List<AddressCandidate> addressCandidates(long countyId, int houseNumber, String zip5) {
        MapSqlParameterSource params = new MapSqlParameterSource().addValue("countyId", countyId)
                .addValue("houseNumber", houseNumber).addValue("max", MAX_CANDIDATES + 1);
        String zipFilter = "";
        if (zip5 != null) {
            params.addValue("zip", zip5);
            zipFilter = "AND a.zip >= :zip AND left(a.zip, 5) = :zip";
            if (!"99999".equals(zip5)) {
                params.addValue("zipNext", String.format("%05d", Integer.parseInt(zip5) + 1));
                zipFilter += " AND a.zip < :zipNext";
            }
        }
        String sql = """
                SELECT p.id, p.parent_property_id, p.county_id, p.subdivision_id, p.folio, a.street_prefix,
                       a.street_name, a.street_suffix, a.street_suffix_direction, a.unit, a.zip,
                       EXISTS (SELECT 1 FROM properties u WHERE u.parent_property_id = p.id) AS has_units
                FROM addresses a
                JOIN properties p ON p.id = a.property_id
                WHERE a.street_number = :houseNumber AND p.county_id = :countyId %s
                ORDER BY p.id
                LIMIT :max
                """.formatted(zipFilter);
        return jdbc.query(sql, params, (rs, n) -> new AddressCandidate(rs.getLong("id"),
                nullableLong(rs, "parent_property_id"), nullableLong(rs, "county_id"),
                nullableLong(rs, "subdivision_id"), rs.getString("folio"), rs.getString("street_prefix"),
                rs.getString("street_name"), rs.getString("street_suffix"),
                rs.getString("street_suffix_direction"), rs.getString("unit"), rs.getString("zip"),
                rs.getBoolean("has_units")));
    }

    /**
     * Properties owning a parcel that contains the point (any county: the caller keeps those of the listing's); at
     * most {@link #MAX_CANDIDATES} + 1 rows, so the caller can tell a cut list.
     */
    public List<ParcelOwner> parcelOwners(BigDecimal latitude, BigDecimal longitude) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("lat", latitude).addValue("lon", longitude).addValue("max", MAX_CANDIDATES + 1);
        return jdbc.query("""
                SELECT DISTINCT p.id, p.parent_property_id, p.county_id, p.subdivision_id
                FROM parcels pa
                JOIN properties p ON p.id = pa.property_id
                WHERE pa.geom && ST_SetSRID(ST_MakePoint(CAST(:lon AS DOUBLE PRECISION),
                                                         CAST(:lat AS DOUBLE PRECISION)), 4326)
                  AND ST_Intersects(pa.geom, ST_SetSRID(ST_MakePoint(CAST(:lon AS DOUBLE PRECISION),
                                                                     CAST(:lat AS DOUBLE PRECISION)), 4326))
                ORDER BY p.id
                LIMIT :max
                """, params, (rs, n) -> new ParcelOwner(rs.getLong("id"), nullableLong(rs, "parent_property_id"),
                nullableLong(rs, "county_id"), nullableLong(rs, "subdivision_id")));
    }

    /** The stored outcomes of these listings, by listing id. */
    public Map<Long, StoredMatch> storedMatches(Collection<Long> listingIds) {
        Map<Long, StoredMatch> byId = new HashMap<>();
        if (listingIds.isEmpty()) {
            return byId;
        }
        jdbc.query("""
                SELECT listing_id, status, property_id, subdivision_id, method, matched_at, created_at
                FROM listing_property_matches WHERE listing_id IN (:ids)
                """, Map.of("ids", listingIds), rs -> {
            byId.put(rs.getLong("listing_id"), new StoredMatch(rs.getLong("listing_id"), rs.getString("status"),
                    nullableLong(rs, "property_id"), nullableLong(rs, "subdivision_id"), rs.getString("method"),
                    instant(rs, "matched_at"), instant(rs, "created_at")));
        });
        return byId;
    }

    /** Inserts or replaces the outcome of each listing: one row per listing, never a duplicate. */
    public void save(List<MatchRow> rows, Instant now) {
        if (rows.isEmpty()) {
            return;
        }
        String sql = """
                INSERT INTO listing_property_matches (listing_id, status, reason, property_id, subdivision_id, method,
                    candidate_property_ids, evidence, matched_at, checked_at, listing_updated_at, created_at,
                    updated_at)
                VALUES (:listingId, :status, :reason, :propertyId, :subdivisionId, :method,
                    CAST(:candidates AS BIGINT[]), CAST(:evidence AS JSONB), :matchedAt, :now, :listingUpdatedAt,
                    :now, :now)
                ON CONFLICT (listing_id) DO UPDATE SET
                    status = EXCLUDED.status, reason = EXCLUDED.reason, property_id = EXCLUDED.property_id,
                    subdivision_id = EXCLUDED.subdivision_id, method = EXCLUDED.method,
                    candidate_property_ids = EXCLUDED.candidate_property_ids, evidence = EXCLUDED.evidence,
                    matched_at = EXCLUDED.matched_at, checked_at = EXCLUDED.checked_at,
                    listing_updated_at = EXCLUDED.listing_updated_at, updated_at = EXCLUDED.updated_at
                """;
        SqlParameterSource[] batch = rows.stream().map(row -> new MapSqlParameterSource()
                .addValue("listingId", row.listingId()).addValue("status", row.status())
                .addValue("reason", row.reason()).addValue("propertyId", row.propertyId())
                .addValue("subdivisionId", row.subdivisionId()).addValue("method", row.method())
                .addValue("candidates", arrayLiteral(row.candidatePropertyIds()))
                .addValue("evidence", row.evidenceJson())
                .addValue("matchedAt", timestamp(row.matchedAt()))
                .addValue("listingUpdatedAt", timestamp(row.listingUpdatedAt()))
                .addValue("now", timestamp(now))).toArray(SqlParameterSource[]::new);
        jdbc.batchUpdate(sql, batch);
    }

    /** Whether a listing after {@code afterId} is still waiting (the run stopped at its limit). */
    public boolean moreToCheck(String sourceCode, String countyFips, boolean recheckMatched, boolean recheckUnmatched,
                               long afterId) {
        return !listingsToCheck(sourceCode, countyFips, recheckMatched, recheckUnmatched, afterId, 1).isEmpty();
    }

    /** A stored outcome with the listing, county, property folio and town it refers to, for review. */
    public record MatchView(long listingId, String sourceCode, String sourcePropertyId, String sourceListingId,
                            String listingStatus, String addressLine, String unit, String city, String zipCode,
                            String countyFips, String countyName, String status, String reason, Long propertyId,
                            String propertyFolio, String townGeoid, String townName, String method,
                            List<Long> candidatePropertyIds, String evidenceJson, Instant matchedAt,
                            Instant checkedAt) {
    }

    /** Filters of the review list; null means any. */
    public record MatchFilter(String status, String reason, String sourceCode, String countyFips, Long propertyId) {
    }

    /** Listing counts of one county: total, by stored status, and not checked. */
    public record CountyCounts(String countyFips, String countyName, String countyType, long listings, long matched,
                               long conflict, long ambiguous, long unmatched, long unresolved, long notChecked) {
    }

    /** Stored outcomes of one status and reason, or links of one method. */
    public record GroupCount(String status, String key, long count) {
    }

    private static final String MATCH_FILTERS = """
            WHERE (CAST(:status AS VARCHAR) IS NULL OR m.status = :status)
              AND (CAST(:reason AS VARCHAR) IS NULL OR m.reason = :reason)
              AND (CAST(:sourceCode AS VARCHAR) IS NULL OR l.source_code = :sourceCode)
              AND (CAST(:countyFips AS VARCHAR) IS NULL OR l.county_fips = :countyFips)
              AND (CAST(:propertyId AS BIGINT) IS NULL OR m.property_id = :propertyId
                   OR :propertyId = ANY (m.candidate_property_ids))
            """;

    /** One page of stored outcomes, most recently checked first. */
    public List<MatchView> findMatches(MatchFilter filter, int limit, long offset) {
        MapSqlParameterSource params = filterParams(filter).addValue("limit", limit).addValue("offset", offset);
        String sql = """
                SELECT m.listing_id, l.source_code, l.source_property_id, l.source_listing_id, l.listing_status,
                       l.address_line, l.unit, l.city, l.zip_code, l.county_fips, c.name AS county_name, m.status,
                       m.reason, m.property_id, p.folio, s.geoid, s.name AS town_name, m.method,
                       m.candidate_property_ids, CAST(m.evidence AS TEXT) AS evidence, m.matched_at, m.checked_at
                FROM listing_property_matches m
                JOIN listings l ON l.id = m.listing_id
                LEFT JOIN counties c ON c.fips_code = l.county_fips
                LEFT JOIN properties p ON p.id = m.property_id
                LEFT JOIN county_subdivisions s ON s.id = m.subdivision_id
                """ + MATCH_FILTERS + """
                ORDER BY m.checked_at DESC, m.listing_id
                LIMIT :limit OFFSET :offset
                """;
        return jdbc.query(sql, params, (rs, n) -> new MatchView(rs.getLong("listing_id"), rs.getString("source_code"),
                rs.getString("source_property_id"), rs.getString("source_listing_id"),
                rs.getString("listing_status"), rs.getString("address_line"), rs.getString("unit"),
                rs.getString("city"), rs.getString("zip_code"), rs.getString("county_fips"),
                rs.getString("county_name"), rs.getString("status"), rs.getString("reason"),
                nullableLong(rs, "property_id"), rs.getString("folio"), rs.getString("geoid"),
                rs.getString("town_name"), rs.getString("method"), longArray(rs, "candidate_property_ids"),
                rs.getString("evidence"), instant(rs, "matched_at"), instant(rs, "checked_at")));
    }

    /** Stored outcomes matching the filters. */
    public long countMatches(MatchFilter filter) {
        Long count = jdbc.queryForObject("""
                SELECT count(*) FROM listing_property_matches m JOIN listings l ON l.id = m.listing_id
                """ + MATCH_FILTERS, filterParams(filter), Long.class);
        return count == null ? 0 : count;
    }

    /** Listing counts per county, with the stored statuses and the listings not checked yet. */
    public List<CountyCounts> countsByCounty(String sourceCode, String countyFips) {
        return jdbc.query("""
                SELECT l.county_fips, c.name, c.type, count(*) AS listings,
                       count(*) FILTER (WHERE m.status = 'MATCHED') AS matched,
                       count(*) FILTER (WHERE m.status = 'CONFLICT') AS conflict,
                       count(*) FILTER (WHERE m.status = 'AMBIGUOUS') AS ambiguous,
                       count(*) FILTER (WHERE m.status = 'UNMATCHED') AS unmatched,
                       count(*) FILTER (WHERE m.status = 'UNRESOLVED') AS unresolved,
                       count(*) FILTER (WHERE m.listing_id IS NULL) AS not_checked
                FROM listings l
                LEFT JOIN listing_property_matches m ON m.listing_id = l.id
                LEFT JOIN counties c ON c.fips_code = l.county_fips
                WHERE (CAST(:sourceCode AS VARCHAR) IS NULL OR l.source_code = :sourceCode)
                  AND (CAST(:countyFips AS VARCHAR) IS NULL OR l.county_fips = :countyFips)
                GROUP BY l.county_fips, c.name, c.type
                ORDER BY l.county_fips
                """, scopeParams(sourceCode, countyFips), (rs, n) -> new CountyCounts(rs.getString("county_fips"),
                rs.getString("name"), rs.getString("type"), rs.getLong("listings"), rs.getLong("matched"),
                rs.getLong("conflict"), rs.getLong("ambiguous"), rs.getLong("unmatched"), rs.getLong("unresolved"),
                rs.getLong("not_checked")));
    }

    /** Stored outcomes not matched, by status and reason. */
    public List<GroupCount> countsByReason(String sourceCode, String countyFips) {
        return groupCounts("m.reason", "m.status <> 'MATCHED'", sourceCode, countyFips);
    }

    /** Links (MATCHED and CONFLICT) by method. */
    public List<GroupCount> countsByMethod(String sourceCode, String countyFips) {
        return groupCounts("m.method", "m.property_id IS NOT NULL", sourceCode, countyFips);
    }

    private List<GroupCount> groupCounts(String column, String condition, String sourceCode, String countyFips) {
        String sql = """
                SELECT m.status, %s AS key, count(*) AS n
                FROM listing_property_matches m JOIN listings l ON l.id = m.listing_id
                WHERE %s
                  AND (CAST(:sourceCode AS VARCHAR) IS NULL OR l.source_code = :sourceCode)
                  AND (CAST(:countyFips AS VARCHAR) IS NULL OR l.county_fips = :countyFips)
                GROUP BY m.status, %s
                ORDER BY 1, 2
                """.formatted(column, condition, column);
        return jdbc.query(sql, scopeParams(sourceCode, countyFips),
                (rs, n) -> new GroupCount(rs.getString("status"), rs.getString("key"), rs.getLong("n")));
    }

    private static MapSqlParameterSource filterParams(MatchFilter filter) {
        return scopeParams(filter.sourceCode(), filter.countyFips()).addValue("status", filter.status())
                .addValue("reason", filter.reason()).addValue("propertyId", filter.propertyId());
    }

    private static MapSqlParameterSource scopeParams(String sourceCode, String countyFips) {
        return new MapSqlParameterSource().addValue("sourceCode", sourceCode).addValue("countyFips", countyFips);
    }

    /** Whether the column exists in the public schema (to tell whether a migration has been applied). */
    public boolean hasColumn(String table, String column) {
        Boolean exists = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM information_schema.columns
                               WHERE table_schema = 'public' AND table_name = :table AND column_name = :column)
                """, Map.of("table", table, "column", column), Boolean.class);
        return Boolean.TRUE.equals(exists);
    }

    /** A PostgreSQL array literal of ids, for example {1,2,3}. */
    static String arrayLiteral(List<Long> ids) {
        StringBuilder text = new StringBuilder("{");
        for (int i = 0; i < ids.size(); i++) {
            text.append(i == 0 ? "" : ",").append(ids.get(i));
        }
        return text.append('}').toString();
    }

    /** The ids of a BIGINT[] column; empty when null. */
    static List<Long> longArray(ResultSet rs, String column) throws SQLException {
        Array array = rs.getArray(column);
        if (array == null) {
            return List.of();
        }
        return new ArrayList<>(Arrays.asList((Long[]) array.getArray()));
    }

    static SubdivisionRef subdivision(ResultSet rs, int n) throws SQLException {
        return new SubdivisionRef(rs.getLong("id"), rs.getLong("county_id"), nullableLong(rs, "parent_subdivision_id"),
                rs.getString("geoid"), rs.getString("name"), rs.getString("type"));
    }

    static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private static Timestamp timestamp(Instant value) {
        return value == null ? null : Timestamp.from(value);
    }
}

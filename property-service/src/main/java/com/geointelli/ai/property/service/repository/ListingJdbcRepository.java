package com.geointelli.ai.property.service.repository;

import com.geointelli.ai.property.service.dto.ListingDTO;
import com.geointelli.ai.property.service.dto.ListingImportResultDTO;
import com.geointelli.ai.property.service.dto.ListingRecord;
import com.geointelli.ai.property.service.entity.ListingStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads and writes the listings of migration V66 (SCRUM-119) with plain SQL, like the other imports: the tables may
 * not exist yet on a database where V66 has not been applied, and the application must still start. One row per
 * (source, source property id, source listing id).
 */
@Repository
public class ListingJdbcRepository {

    /** Rows per JDBC batch, and source property ids per lookup. */
    static final int BATCH_SIZE = 1000;

    /** The value columns, in the order of {@link ListingRecord}. */
    private static final String VALUE_COLUMNS = """
            source_property_id, source_listing_id, mls_number, mls_set, source_permalink, source_public_record_id,
            source_tax_parcel_id, listing_status, mls_status, flag_pending, flag_contingent, flag_new_construction,
            tags, asking_price, asking_price_min, asking_price_max, asking_price_per_sqft, hoa_fee_monthly,
            last_sold_price, last_sold_at, listed_at, pending_at, status_changed_at, source_updated_at,
            tax_record_updated_at, address_line, street_number, street_direction, street_name, street_suffix, unit,
            city, state_code, zip_code, latitude, longitude, county_name, county_fips, neighborhood_name,
            property_type, bedrooms, bathrooms_full, bathrooms_half, living_sqft, lot_sqft, year_built, stories,
            garage_spaces""";

    private static final String INSERT = "INSERT INTO listings (source_code, " + VALUE_COLUMNS + """
            , collected_at, last_seen_at, first_import_id, last_import_id, content_hash, created_at, updated_at)
            VALUES (:sourceCode, :sourcePropertyId, :sourceListingId, :mlsNumber, :mlsSet, :sourcePermalink,
                :sourcePublicRecordId, :sourceTaxParcelId, :listingStatus, :mlsStatus, :flagPending, :flagContingent,
                :flagNewConstruction, :tags, :askingPrice, :askingPriceMin, :askingPriceMax, :askingPricePerSqft,
                :hoaFeeMonthly, :lastSoldPrice, :lastSoldAt, :listedAt, :pendingAt, :statusChangedAt,
                :sourceUpdatedAt, :taxRecordUpdatedAt, :addressLine, :streetNumber, :streetDirection, :streetName,
                :streetSuffix, :unit, :city, :stateCode, :zipCode, :latitude, :longitude, :countyName, :countyFips,
                :neighborhoodName, :propertyType, :bedrooms, :bathroomsFull, :bathroomsHalf, :livingSqft, :lotSqft,
                :yearBuilt, :stories, :garageSpaces, :collectedAt, :collectedAt, :importId, :importId, :contentHash,
                :now, :now)
            """;

    /**
     * Updates a stored listing with the values of a newer record. The asking-price columns keep their last known
     * value when the new record has none (a sold record often has no list price): a missing value never erases an
     * observed one, and the sale price is never written into them.
     */
    private static final String UPDATE = """
            UPDATE listings SET
                mls_number = :mlsNumber, mls_set = :mlsSet, source_permalink = :sourcePermalink,
                source_public_record_id = :sourcePublicRecordId, source_tax_parcel_id = :sourceTaxParcelId,
                listing_status = :listingStatus, mls_status = :mlsStatus, flag_pending = :flagPending,
                flag_contingent = :flagContingent, flag_new_construction = :flagNewConstruction, tags = :tags,
                asking_price = COALESCE(:askingPrice, asking_price),
                asking_price_min = COALESCE(:askingPriceMin, asking_price_min),
                asking_price_max = COALESCE(:askingPriceMax, asking_price_max),
                asking_price_per_sqft = COALESCE(:askingPricePerSqft, asking_price_per_sqft),
                hoa_fee_monthly = :hoaFeeMonthly, last_sold_price = :lastSoldPrice, last_sold_at = :lastSoldAt,
                listed_at = :listedAt, pending_at = :pendingAt, status_changed_at = :statusChangedAt,
                source_updated_at = :sourceUpdatedAt, tax_record_updated_at = :taxRecordUpdatedAt,
                address_line = :addressLine, street_number = :streetNumber, street_direction = :streetDirection,
                street_name = :streetName, street_suffix = :streetSuffix, unit = :unit, city = :city,
                state_code = :stateCode, zip_code = :zipCode, latitude = :latitude, longitude = :longitude,
                county_name = :countyName, county_fips = :countyFips, neighborhood_name = :neighborhoodName,
                property_type = :propertyType, bedrooms = :bedrooms, bathrooms_full = :bathroomsFull,
                bathrooms_half = :bathroomsHalf, living_sqft = :livingSqft, lot_sqft = :lotSqft,
                year_built = :yearBuilt, stories = :stories, garage_spaces = :garageSpaces,
                collected_at = :collectedAt, last_seen_at = GREATEST(last_seen_at, :collectedAt),
                last_import_id = :importId, content_hash = :contentHash, updated_at = :now
            WHERE id = :id
            """;

    /** A file held these listings with the stored values: they are confirmed as of its collection time. */
    private static final String CONFIRM = """
            UPDATE listings SET collected_at = GREATEST(collected_at, :collectedAt),
                last_seen_at = GREATEST(last_seen_at, :collectedAt)
            WHERE id IN (:ids)
            """;

    /** A file held these listings with older values: they were seen, nothing else changes. */
    private static final String SEEN = """
            UPDATE listings SET last_seen_at = GREATEST(last_seen_at, :collectedAt)
            WHERE id IN (:ids)
            """;

    /**
     * Adds an observation (V72, SCRUM-122) for each listing the import wrote whose status or asking price differs from
     * its latest observation, or that has none yet (a new listing). Rows the import only confirmed or marked as seen
     * keep their {@code last_import_id}, so they are not read here; the index on {@code last_import_id} (V72) finds
     * the rows one import wrote without reading the whole table. The values are those stored after the import: an
     * asking price kept from an earlier record (the UPDATE keeps it when the new record has none) is not a change. A
     * record with an empty {@code source_listing_id} is a home that was never listed at the source, not a listing,
     * so it gets no observation (the history never reads it).
     */
    private static final String OBSERVE = """
            INSERT INTO listing_observations (listing_id, import_id, listing_status, asking_price, source_updated_at,
                                              collected_at, created_at)
            SELECT l.id, l.last_import_id, l.listing_status, l.asking_price, l.source_updated_at, l.collected_at, :now
            FROM listings l
            LEFT JOIN LATERAL (
                SELECT o.listing_status, o.asking_price
                FROM listing_observations o
                WHERE o.listing_id = l.id
                ORDER BY o.id DESC
                LIMIT 1
            ) last ON TRUE
            WHERE l.last_import_id = :importId
              AND l.source_listing_id <> ''
              AND (last.listing_status IS NULL
                   OR last.listing_status <> l.listing_status
                   OR last.asking_price IS DISTINCT FROM l.asking_price)
            ORDER BY l.id
            """;

    private static final String STORED = """
            SELECT id, source_property_id, source_listing_id, source_updated_at, collected_at, content_hash
            FROM listings
            WHERE source_code = :sourceCode AND source_property_id IN (:propertyIds)
            """;

    private static final String INSERT_IMPORT = """
            INSERT INTO listing_imports (source_code, file_name, collected_at, records_read, created, updated,
                unchanged, older, rejected, rejection_counts, imported_by, imported_at)
            VALUES (:sourceCode, :fileName, :collectedAt, :read, :created, :updated, :unchanged, :older, :rejected,
                CAST(:rejectionCounts AS jsonb), :importedBy, :importedAt)
            RETURNING id
            """;

    private static final String FIND = "SELECT id, source_code, " + VALUE_COLUMNS + """
            , collected_at, last_seen_at, first_import_id, last_import_id, created_at, updated_at
            FROM listings
            WHERE source_code = :sourceCode
              AND (CAST(:sourcePropertyId AS VARCHAR) IS NULL OR source_property_id = :sourcePropertyId)
              AND (CAST(:zipCode AS VARCHAR) IS NULL OR zip_code = :zipCode)
            ORDER BY source_property_id, listed_at DESC NULLS LAST, id
            LIMIT :limit
            """;

    private static final RowMapper<ListingDTO> LISTING = (rs, row) -> new ListingDTO(
            rs.getLong("id"), rs.getString("source_code"), listing(rs), instant(rs, "collected_at"),
            instant(rs, "last_seen_at"), rs.getLong("first_import_id"), rs.getLong("last_import_id"), instant(rs, "created_at"),
            instant(rs, "updated_at"));

    private final NamedParameterJdbcTemplate jdbc;

    public ListingJdbcRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Identity of a listing at its source: property id and listing id (empty when never listed). */
    public record Key(String sourcePropertyId, String sourceListingId) {}

    /**
     * What is needed to decide whether a stored listing changes: its id, its freshness (the source's
     * last_update_date, and the newest collection time of a file that held the stored values) and its hash.
     */
    public record Stored(Long id, Instant sourceUpdatedAt, Instant collectedAt, String contentHash) {}

    /** One listing to write: the stored id (null for a new one), its values and their hash. */
    public record Write(Long id, ListingRecord listing, String contentHash) {}

    /** 5-digit FIPS codes of the counties we hold (V42): the supported markets. */
    public Set<String> findCountyFips() {
        return new HashSet<>(jdbc.getJdbcTemplate().queryForList(
                "SELECT fips_code FROM counties WHERE fips_code IS NOT NULL", String.class));
    }

    /** The stored listings of these source property ids, by identity. */
    public Map<Key, Stored> findStored(String sourceCode, Collection<String> sourcePropertyIds) {
        Map<Key, Stored> stored = new HashMap<>();
        List<String> ids = new ArrayList<>(sourcePropertyIds);
        for (int from = 0; from < ids.size(); from += BATCH_SIZE) {
            MapSqlParameterSource params = new MapSqlParameterSource("sourceCode", sourceCode)
                    .addValue("propertyIds", ids.subList(from, Math.min(from + BATCH_SIZE, ids.size())));
            jdbc.query(STORED, params, rs -> {
                stored.put(new Key(rs.getString("source_property_id"), rs.getString("source_listing_id")),
                        new Stored(rs.getLong("id"), instant(rs, "source_updated_at"), instant(rs, "collected_at"),
                                rs.getString("content_hash")));
            });
        }
        return stored;
    }

    /**
     * Records one import with its counts.
     *
     * @param result          the counts; importId is ignored
     * @param rejectionCounts the rejected records by reason, as a JSON object
     * @return the id of the new listing_imports row
     */
    public long insertImport(ListingImportResultDTO result, String rejectionCounts) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("sourceCode", result.sourceCode())
                .addValue("fileName", result.fileName())
                .addValue("collectedAt", utc(result.collectedAt()))
                .addValue("read", result.read())
                .addValue("created", result.created())
                .addValue("updated", result.updated())
                .addValue("unchanged", result.unchanged())
                .addValue("older", result.older())
                .addValue("rejected", result.rejected())
                .addValue("rejectionCounts", rejectionCounts)
                .addValue("importedBy", result.importedBy())
                .addValue("importedAt", utc(result.importedAt()));
        Long id = jdbc.queryForObject(INSERT_IMPORT, params, Long.class);
        return id == null ? 0 : id;
    }

    /** Inserts new listings, in batches. */
    public void insert(String sourceCode, List<Write> listings, Instant collectedAt, long importId, Instant now) {
        write(INSERT, sourceCode, listings, collectedAt, importId, now);
    }

    /** Updates stored listings (by id), in batches. */
    public void update(String sourceCode, List<Write> listings, Instant collectedAt, long importId, Instant now) {
        write(UPDATE, sourceCode, listings, collectedAt, importId, now);
    }

    /**
     * Records the price and status changes written by one import in {@code listing_observations} (V72). Call it after
     * {@link #insert} and {@link #update}, in the same transaction, so an import and its observations are stored
     * together or not at all.
     *
     * @param importId the import that wrote the listings
     * @param now      creation time of the observations
     * @return the number of observations added
     */
    public int observe(long importId, Instant now) {
        return jdbc.update(OBSERVE, new MapSqlParameterSource("importId", importId).addValue("now", utc(now)));
    }

    /**
     * Stored listings a file held with the same values: collected_at and last_seen_at move up to the file's
     * collection time, never back.
     */
    public void confirm(List<Long> ids, Instant collectedAt) {
        touch(CONFIRM, ids, collectedAt);
    }

    /** Stored listings a file held with older values: last_seen_at moves up to the file's collection time. */
    public void markSeen(List<Long> ids, Instant collectedAt) {
        touch(SEEN, ids, collectedAt);
    }

    private void touch(String sql, List<Long> ids, Instant collectedAt) {
        for (int from = 0; from < ids.size(); from += BATCH_SIZE) {
            jdbc.update(sql, new MapSqlParameterSource("ids", ids.subList(from, Math.min(from + BATCH_SIZE,
                    ids.size()))).addValue("collectedAt", utc(collectedAt)));
        }
    }

    /**
     * Stored listings of one source, by source property id and/or ZIP code, ordered by property and most recent
     * listing first.
     */
    public List<ListingDTO> find(String sourceCode, String sourcePropertyId, String zipCode, int limit) {
        MapSqlParameterSource params = new MapSqlParameterSource("sourceCode", sourceCode)
                .addValue("sourcePropertyId", sourcePropertyId)
                .addValue("zipCode", zipCode)
                .addValue("limit", limit);
        return jdbc.query(FIND, params, LISTING);
    }

    private void write(String sql, String sourceCode, List<Write> listings, Instant collectedAt, long importId,
                       Instant now) {
        for (int from = 0; from < listings.size(); from += BATCH_SIZE) {
            SqlParameterSource[] batch = listings.subList(from, Math.min(from + BATCH_SIZE, listings.size()))
                    .stream()
                    .map(write -> params(write.listing())
                            .addValue("id", write.id())
                            .addValue("sourceCode", sourceCode)
                            .addValue("contentHash", write.contentHash())
                            .addValue("collectedAt", utc(collectedAt))
                            .addValue("importId", importId)
                            .addValue("now", utc(now)))
                    .toArray(SqlParameterSource[]::new);
            jdbc.batchUpdate(sql, batch);
        }
    }

    /** One parameter per value column, named like the fields of {@link ListingRecord}. */
    private static MapSqlParameterSource params(ListingRecord l) {
        return new MapSqlParameterSource()
                .addValue("sourcePropertyId", l.sourcePropertyId())
                .addValue("sourceListingId", l.sourceListingId())
                .addValue("mlsNumber", l.mlsNumber())
                .addValue("mlsSet", l.mlsSet())
                .addValue("sourcePermalink", l.sourcePermalink())
                .addValue("sourcePublicRecordId", l.sourcePublicRecordId())
                .addValue("sourceTaxParcelId", l.sourceTaxParcelId())
                .addValue("listingStatus", l.listingStatus().name())
                .addValue("mlsStatus", l.mlsStatus())
                .addValue("flagPending", l.flagPending())
                .addValue("flagContingent", l.flagContingent())
                .addValue("flagNewConstruction", l.flagNewConstruction())
                .addValue("tags", l.tags() == null ? null : l.tags().toArray(String[]::new))
                .addValue("askingPrice", l.askingPrice())
                .addValue("askingPriceMin", l.askingPriceMin())
                .addValue("askingPriceMax", l.askingPriceMax())
                .addValue("askingPricePerSqft", l.askingPricePerSqft())
                .addValue("hoaFeeMonthly", l.hoaFeeMonthly())
                .addValue("lastSoldPrice", l.lastSoldPrice())
                .addValue("lastSoldAt", l.lastSoldAt())
                .addValue("listedAt", utc(l.listedAt()))
                .addValue("pendingAt", utc(l.pendingAt()))
                .addValue("statusChangedAt", utc(l.statusChangedAt()))
                .addValue("sourceUpdatedAt", utc(l.sourceUpdatedAt()))
                .addValue("taxRecordUpdatedAt", l.taxRecordUpdatedAt())
                .addValue("addressLine", l.addressLine())
                .addValue("streetNumber", l.streetNumber())
                .addValue("streetDirection", l.streetDirection())
                .addValue("streetName", l.streetName())
                .addValue("streetSuffix", l.streetSuffix())
                .addValue("unit", l.unit())
                .addValue("city", l.city())
                .addValue("stateCode", l.stateCode())
                .addValue("zipCode", l.zipCode())
                .addValue("latitude", l.latitude())
                .addValue("longitude", l.longitude())
                .addValue("countyName", l.countyName())
                .addValue("countyFips", l.countyFips())
                .addValue("neighborhoodName", l.neighborhoodName())
                .addValue("propertyType", l.propertyType())
                .addValue("bedrooms", l.bedrooms())
                .addValue("bathroomsFull", l.bathroomsFull())
                .addValue("bathroomsHalf", l.bathroomsHalf())
                .addValue("livingSqft", l.livingSqft())
                .addValue("lotSqft", l.lotSqft())
                .addValue("yearBuilt", l.yearBuilt())
                .addValue("stories", l.stories())
                .addValue("garageSpaces", l.garageSpaces());
    }

    /** Reads the value columns back into a record. */
    private static ListingRecord listing(ResultSet rs) throws SQLException {
        Array tags = rs.getArray("tags");
        return new ListingRecord(
                rs.getString("source_property_id"), rs.getString("source_listing_id"), rs.getString("mls_number"),
                rs.getString("mls_set"), rs.getString("source_permalink"), rs.getString("source_public_record_id"),
                rs.getString("source_tax_parcel_id"), ListingStatus.valueOf(rs.getString("listing_status")),
                rs.getString("mls_status"), bool(rs, "flag_pending"), bool(rs, "flag_contingent"),
                bool(rs, "flag_new_construction"), tags == null ? null : Arrays.asList((String[]) tags.getArray()),
                rs.getBigDecimal("asking_price"), rs.getBigDecimal("asking_price_min"),
                rs.getBigDecimal("asking_price_max"), rs.getBigDecimal("asking_price_per_sqft"),
                rs.getBigDecimal("hoa_fee_monthly"), rs.getBigDecimal("last_sold_price"),
                rs.getObject("last_sold_at", LocalDate.class), instant(rs, "listed_at"), instant(rs, "pending_at"),
                instant(rs, "status_changed_at"), instant(rs, "source_updated_at"),
                rs.getObject("tax_record_updated_at", LocalDate.class), rs.getString("address_line"),
                rs.getString("street_number"), rs.getString("street_direction"), rs.getString("street_name"),
                rs.getString("street_suffix"), rs.getString("unit"), rs.getString("city"),
                rs.getString("state_code"), rs.getString("zip_code"), decimal(rs, "latitude"),
                decimal(rs, "longitude"), rs.getString("county_name"), rs.getString("county_fips"),
                rs.getString("neighborhood_name"), rs.getString("property_type"), integer(rs, "bedrooms"),
                integer(rs, "bathrooms_full"), integer(rs, "bathrooms_half"), integer(rs, "living_sqft"),
                integer(rs, "lot_sqft"), integer(rs, "year_built"), integer(rs, "stories"),
                integer(rs, "garage_spaces"));
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static Boolean bool(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, Boolean.class);
    }

    private static Integer integer(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, Integer.class);
    }

    private static BigDecimal decimal(ResultSet rs, String column) throws SQLException {
        return rs.getBigDecimal(column);
    }
}

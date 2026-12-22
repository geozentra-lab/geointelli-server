package com.geointelli.ai.property.service.repository;

import com.geointelli.ai.property.service.dto.PropertyListingsDTO;
import com.geointelli.ai.property.service.entity.ListingStatus;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Reads the listings linked to a property (SCRUM-121) from the stored listings of SCRUM-119 (V66) and the links of
 * SCRUM-120 (V70), with plain SQL like the other listing repositories: the tables may not exist on a database where
 * V66 or V70 has not been applied, and the application must still start. Callers check the tables first.
 *
 * <p>Only links with status {@code MATCHED} count: a {@code CONFLICT} link is under review and the other statuses
 * have no property. Only listings of an {@code AUTHORIZED} source are read. A record of a home that was never listed
 * at the source ({@code source_listing_id} empty, a tax-record-only record) is not a listing and is never read.
 */
@Repository
public class PropertyListingJdbcRepository {

    /** Tables this repository reads; each must exist before a query runs. */
    public static final String LISTINGS_TABLE = "listings";
    public static final String MATCHES_TABLE = "listing_property_matches";

    /** Code of the Realtor.com source in {@code listing_sources}. */
    static final String REALTOR_COM = "REALTOR_COM";

    /**
     * Start of the address of a Realtor.com listing page. The source gives only the page's path ({@code permalink});
     * the full URL ({@code href}) is this followed by the path.
     */
    static final String REALTOR_COM_LISTING_PAGE = "https://www.realtor.com/realestateandhomes-detail/";

    /**
     * The most recent linked listing: latest listing date, then latest change at the source, then highest id, so the
     * same data always gives the same listing. A missing date sorts after every known one. An empty
     * {@code source_listing_id} marks a home that was never listed at the source, which is not a listing.
     */
    private static final String FIND_CURRENT = """
            SELECT l.id, l.listing_status, l.asking_price, l.hoa_fee_monthly, l.listed_at, l.status_changed_at,
                   l.source_permalink, l.source_updated_at, l.last_seen_at, s.code AS source_code,
                   s.name AS source_name
            FROM listing_property_matches m
            JOIN listings l ON l.id = m.listing_id
            JOIN listing_sources s ON s.code = l.source_code
            WHERE m.property_id = :propertyId
              AND m.status = 'MATCHED'
              AND s.authorization_status = 'AUTHORIZED'
              AND l.source_listing_id <> ''
            ORDER BY l.listed_at DESC NULLS LAST, l.source_updated_at DESC NULLS LAST, l.id DESC
            LIMIT 1
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public PropertyListingJdbcRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Finds the most recent listing of an authorized source linked to a property.
     *
     * @param propertyId property ID
     * @return the listing; empty when none is linked
     */
    public Optional<PropertyListingsDTO.CurrentListing> findCurrent(long propertyId) {
        return jdbc.query(FIND_CURRENT, Map.of("propertyId", propertyId),
                (rs, rowNum) -> currentListing(rs)).stream().findFirst();
    }

    /**
     * The address of a listing's page at its source, built from the stored {@code source_permalink}. For Realtor.com
     * the permalink is the path of the page, so the URL is {@link #REALTOR_COM_LISTING_PAGE} followed by it; a
     * permalink that is already an absolute {@code http://} or {@code https://} URL is returned as it is.
     *
     * @param sourceCode code of the listing source
     * @param permalink  stored permalink; may be null
     * @return the absolute URL; null when the permalink is null or blank, or the source is not Realtor.com, the only
     *         source whose permalink format is known
     */
    static String sourceUrl(String sourceCode, String permalink) {
        if (!REALTOR_COM.equals(sourceCode) || permalink == null || permalink.isBlank()) {
            return null;
        }
        String path = permalink.strip();
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return path;
        }
        while (path.startsWith("/")) {
            path = path.substring(1);
        }
        return REALTOR_COM_LISTING_PAGE + path;
    }

    private static PropertyListingsDTO.CurrentListing currentListing(ResultSet rs) throws SQLException {
        String sourceCode = rs.getString("source_code");
        return new PropertyListingsDTO.CurrentListing(
                rs.getLong("id"),
                ListingStatus.valueOf(rs.getString("listing_status")),
                rs.getBigDecimal("asking_price"),
                rs.getBigDecimal("hoa_fee_monthly"),
                instant(rs, "listed_at"),
                instant(rs, "status_changed_at"),
                new PropertyListingsDTO.Source(sourceCode, rs.getString("source_name"),
                        sourceUrl(sourceCode, rs.getString("source_permalink"))),
                new PropertyListingsDTO.Freshness(instant(rs, "source_updated_at"), instant(rs, "last_seen_at")));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}

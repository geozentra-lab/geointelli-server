package com.geointelli.ai.property.service.repository;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import com.geointelli.ai.property.service.dto.ProfessionalMatch;

import lombok.RequiredArgsConstructor;

/**
 * The realtors of the professionals list for one property, ranked in a single query (paging included).
 *
 * <p>The realtors are the active realtors licensed in the property's state
 * ({@link UserRepository#ACTIVE_REALTOR_IN_STATE}). Each falls in one group, from their service ZIPs
 * ({@code realtor_service_zips}):
 * <ol>
 * <li>{@code ZIP}: a service ZIP is the property's ZIP, the first five digits of its address when that ZIP is a known
 * ZIP area ({@code zcta_boundaries});</li>
 * <li>{@code COUNTY}: a service ZIP whose area reaches into the property's county ({@code county_fips5s});</li>
 * <li>{@code STATE}: every other realtor.</li>
 * </ol>
 * Within a group: the answered share of their contact requests, highest first and realtors with no request last; then
 * their closed CRM deals; then the highest user ID, so the order is total and pages never overlap.
 *
 * <p>A contact request counts when it was submitted in the last {@value #REQUEST_DAYS} days, and at least
 * {@value #ANSWER_HOURS} hours ago so its time to answer is over. It is answered when the realtor wrote a
 * {@code NOTE_ADDED}, {@code LEAD_STAGE_CHANGED} or {@code LEAD_UPDATED} activity on the lead the request created
 * within {@value #ANSWER_HOURS} hours of the submission. {@code LEAD_CREATED} does not count: the system writes it when
 * it creates the lead. A deal counts when its CRM transaction is {@code CLOSED} with {@code closed_at} in the last
 * {@value #DEAL_MONTHS} months.
 *
 * <p>A realtor's requests are read through {@code idx_property_contact_professional_submitted} (V79), which holds
 * {@code submitted_at} and {@code lead_id}: the older {@code idx_property_contact_professional} has no submission time,
 * so every request a realtor ever received would be read on each call.
 */
@Repository
@RequiredArgsConstructor
public class JdbcProfessionalRankingRepository {

    /** Contact requests older than this are not counted. */
    public static final int REQUEST_DAYS = 90;
    /** Time a realtor has to answer a contact request. */
    public static final int ANSWER_HOURS = 24;
    /** Closed deals older than this are not counted. */
    public static final int DEAL_MONTHS = 12;

    /** One realtor of the ranked list. */
    public record RankedRealtor(Long id, String firstName, String lastName, ProfessionalMatch match) {}

    private static final String CANDIDATES = """
            WITH home AS (
                SELECT c.fips_code AS county_fips,
                       (SELECT b.zcta FROM addresses a JOIN zcta_boundaries b ON b.zcta = left(btrim(a.zip), 5)
                        WHERE a.property_id = p.id ORDER BY a.id LIMIT 1) AS zcta
                FROM properties p LEFT JOIN counties c ON c.id = p.county_id
                WHERE p.id = :propertyId
            ),
            candidates AS (
                SELECT u.id, u.first_name, u.last_name,
                       CASE WHEN EXISTS (SELECT 1 FROM realtor_service_zips z, home h
                                         WHERE z.user_id = u.id AND z.zcta = h.zcta) THEN 1
                            WHEN EXISTS (SELECT 1 FROM realtor_service_zips z
                                         JOIN zcta_boundaries b ON b.zcta = z.zcta, home h
                                         WHERE z.user_id = u.id AND h.county_fips = ANY (b.county_fips5s)) THEN 2
                            ELSE 3 END AS match_rank
                FROM users u
                WHERE %s
            )
            """.formatted(UserRepository.ACTIVE_REALTOR_IN_STATE);

    private static final String PAGE = CANDIDATES + """
            SELECT c.id, c.first_name, c.last_name, c.match_rank
            FROM candidates c
            LEFT JOIN LATERAL (
                SELECT COUNT(*) AS requests,
                       COUNT(*) FILTER (WHERE EXISTS (
                           SELECT 1 FROM crm_activities a
                           WHERE a.user_id = r.professional_user_id AND a.subject_type = 'LEAD'
                             AND a.subject_id = r.lead_id
                             AND a.activity_type IN ('NOTE_ADDED', 'LEAD_STAGE_CHANGED', 'LEAD_UPDATED')
                             AND a.created_at >= r.submitted_at
                             AND a.created_at <= r.submitted_at + make_interval(hours => :answerHours))) AS answered
                FROM property_contact_requests r
                WHERE r.professional_user_id = c.id
                  AND r.submitted_at >= :requestsFrom AND r.submitted_at <= :requestsTo
            ) responses ON TRUE
            LEFT JOIN LATERAL (
                SELECT COUNT(*) AS closed FROM crm_transactions t
                WHERE t.user_id = c.id AND t.stage = 'CLOSED' AND t.closed_at >= :dealsFrom
            ) deals ON TRUE
            ORDER BY c.match_rank,
                     CASE WHEN responses.requests > 0
                          THEN responses.answered::numeric / responses.requests END DESC NULLS LAST,
                     deals.closed DESC,
                     c.id DESC
            LIMIT :limit OFFSET :offset
            """;

    private static final String COUNT = "SELECT COUNT(*) FROM users u WHERE " + UserRepository.ACTIVE_REALTOR_IN_STATE;

    private static final ProfessionalMatch[] MATCHES = { ProfessionalMatch.ZIP, ProfessionalMatch.COUNTY,
        ProfessionalMatch.STATE };

    private final NamedParameterJdbcTemplate jdbc;

    /**
     * One page of the ranked realtors for a property.
     *
     * @param propertyId an existing property
     * @param state      the property's two-letter state code
     * @param now        the current time; licenses must be valid on its UTC day
     * @param pageable   the requested page; its sort is ignored
     * @return the page, with the total number of realtors licensed in the state
     */
    public Page<RankedRealtor> rank(Long propertyId, String state, Instant now, Pageable pageable) {
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        MapSqlParameterSource params = new MapSqlParameterSource()
            .addValue("propertyId", propertyId)
            .addValue("state", state)
            .addValue("today", Date.valueOf(today))
            .addValue("answerHours", ANSWER_HOURS)
            .addValue("requestsFrom", Timestamp.from(now.minus(REQUEST_DAYS, ChronoUnit.DAYS)))
            .addValue("requestsTo", Timestamp.from(now.minus(ANSWER_HOURS, ChronoUnit.HOURS)))
            .addValue("dealsFrom", Timestamp.from(now.atOffset(ZoneOffset.UTC).minusMonths(DEAL_MONTHS)
                .toInstant()))
            .addValue("limit", pageable.getPageSize())
            .addValue("offset", pageable.getOffset());
        List<RankedRealtor> content = jdbc.query(PAGE, params, (rs, row) -> new RankedRealtor(rs.getLong("id"),
            rs.getString("first_name"), rs.getString("last_name"), MATCHES[rs.getInt("match_rank") - 1]));
        Long total = jdbc.queryForObject(COUNT, params, Long.class);
        return new PageImpl<>(content, pageable, total == null ? 0 : total);
    }
}

package com.geointelli.ai.property.service.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonFormat;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * Market-context card of the realtor dashboard (SCRUM-111): the properties of the current user's open deals and open
 * leads, each with the market of its county (SCRUM-136) and the state of its comparable sales (SCRUM-57). Every
 * figure comes from those two services. Market periods and the comparable sale window are different ranges: each one
 * keeps its own dates and no figure combines them, nor two counties.
 */
@Data
public class RealtorMarketContextCardDTO {

    public static final String SCOPE_CURRENT_USER = "CURRENT_USER";

    public static final String STATUS_OK = "OK";
    public static final String STATUS_UNAVAILABLE = "UNAVAILABLE";
    public static final String STATUS_ERROR = "ERROR";

    /** No open deal, and no open lead with a property. */
    public static final String REASON_NO_ACTIVE_PROPERTY = "NO_ACTIVE_PROPERTY";
    /** The property has no county, so its market is unknown. */
    public static final String REASON_NO_COUNTY = "NO_COUNTY";
    /** The county has no FIPS code, so market evidence cannot be looked up for it. */
    public static final String REASON_MARKET_NOT_SUPPORTED = "MARKET_NOT_SUPPORTED";
    /** The market summary has no evidence for the county. */
    public static final String REASON_NO_MARKET_DATA = "NO_MARKET_DATA";
    /** A market or comparables read was not started: the card's time budget was used up by the reads before it. */
    public static final String REASON_TIME_BUDGET_EXCEEDED = "TIME_BUDGET_EXCEEDED";
    /** A market or comparables read was stopped when the time left in the card's budget ran out. */
    public static final String REASON_TIMED_OUT = "TIMED_OUT";
    /** A temporary database error (for example a lock or a busy resource) stopped a market or comparables read. */
    public static final String REASON_TEMPORARY_ERROR = "TEMPORARY_ERROR";

    /** The property comes from an open deal (GET /api/transactions/{id}). */
    public static final String SOURCE_DEAL = "DEAL";
    /** The property comes from an open lead (GET /api/leads/{id}). */
    public static final String SOURCE_LEAD = "LEAD";

    /** The comparables could not be read; the rest of the card is kept. */
    public static final String COMPARABLES_UNAVAILABLE = "UNAVAILABLE";

    @Schema(description = "Whose properties the card shows; always CURRENT_USER", example = SCOPE_CURRENT_USER)
    private String scope;

    @Schema(description = "When the card was built (server time)")
    private LocalDateTime generatedAt;

    @Schema(description = "OK when at least one property is shown, even with missing evidence (see each property); "
            + "UNAVAILABLE when the user has no open deal or lead with a property; ERROR is reserved for the composed "
            + "dashboard", example = STATUS_OK)
    private String status;

    @Schema(description = "Why the card is UNAVAILABLE: NO_ACTIVE_PROPERTY; null otherwise", nullable = true,
            example = REASON_NO_ACTIVE_PROPERTY)
    private String unavailableReason;

    @Schema(description = "Readable reason when status is UNAVAILABLE or ERROR, otherwise null", nullable = true)
    private String error;

    @Schema(description = "Maximum number of properties shown", example = "3")
    private int limit;

    @Schema(description = "Different properties in my open deals and leads, before applying limit or propertyId",
            example = "4")
    private int activePropertyCount;

    @Schema(description = "The properties shown: open deals first, then open leads, newest first; a property appears "
            + "once")
    private List<PropertyContext> properties;

    @Schema(description = "The county markets of the properties shown, one entry per county (join on countyId)")
    private List<MarketContext> markets;

    @Schema(description = "How to read the periods of the card")
    private String note;

    /** One property of the user's open deals or leads. */
    @Schema(name = "RealtorMarketContextProperty")
    public record PropertyContext(
            @Schema(example = "1201") Long propertyId,
            @Schema(description = "Street address, or null", nullable = true) String address,
            @Schema(nullable = true) String city,
            @Schema(nullable = true) String zip,
            @Schema(description = "DEAL or LEAD: the record that makes the property relevant; the deal wins when both "
                    + "exist", example = SOURCE_DEAL) String source,
            @Schema(description = "ID of that deal or lead", example = "12") Long recordId,
            @Schema(description = "Stored stage of that deal or lead", example = "OFFER") String stage,
            @Schema(description = "Detail of that deal or lead", example = "/api/transactions/12") String recordLink,
            @Schema(description = "County of the property; null when it has none", nullable = true,
                    example = "1") Long countyId,
            @Schema(description = "Why there is no market figure for this property: NO_COUNTY, MARKET_NOT_SUPPORTED, "
                    + "NO_MARKET_DATA, or TIME_BUDGET_EXCEEDED, TIMED_OUT or TEMPORARY_ERROR when its market could not "
                    + "be read; null when its market is in markets with a summary", nullable = true,
                    example = REASON_NO_MARKET_DATA) String marketUnavailableReason,
            @Schema(description = "State of the comparable sales") ComparablesContext comparables) {
    }

    /** The market of one county, with its own period. */
    @Schema(name = "RealtorMarketContextMarket")
    public record MarketContext(
            @Schema(example = "1") Long countyId,
            @Schema(example = "Miami-Dade") String countyName,
            @Schema(example = "FL") String stateCode,
            @Schema(description = "Market of the summary; null when the county is not supported", nullable = true,
                    example = "COUNTY-12086") String marketId,
            @Schema(description = "OK when the market has evidence, even partial or too thin for a figure (see "
                    + "summary.status: PARTIAL or INSUFFICIENT_DATA); otherwise UNAVAILABLE", example = STATUS_OK)
            String status,
            @Schema(description = "MARKET_NOT_SUPPORTED, NO_MARKET_DATA, or TIME_BUDGET_EXCEEDED, TIMED_OUT or "
                    + "TEMPORARY_ERROR when the summary could not be read; null when OK", nullable = true,
                    example = REASON_NO_MARKET_DATA) String unavailableReason,
            @Schema(description = "First day of this county's market period; null without evidence. The rent sections "
                    + "of the summary have their own dates", nullable = true,
                    example = "2025-11-01") LocalDate periodFrom,
            @Schema(description = "Last day of this county's market period; null without evidence", nullable = true,
                    example = "2026-10-31") LocalDate periodTo,
            @Schema(description = "Freshness: newest day covered by the data of any section; null without evidence",
                    nullable = true, example = "2026-10-31") LocalDate latestDataDate,
            @Schema(description = "Detail of this market; null when the county is not supported", nullable = true,
                    example = "/api/markets/COUNTY-12086/summary") String link,
            @Schema(description = "The market summary behind link, unchanged; null when UNAVAILABLE",
                    nullable = true) MarketSummaryDTO summary) {
    }

    /** State of the comparable sales of one property; the sales themselves are behind {@code link}. */
    @Schema(name = "RealtorMarketContextComparables")
    public record ComparablesContext(
            @Schema(description = "COMPARABLES_FOUND, INSUFFICIENT_DATA (fewer eligible sales than minimumCount) or "
                    + "UNAVAILABLE (they could not be read)", example = "COMPARABLES_FOUND") String status,
            @Schema(description = "Why they are UNAVAILABLE: TIME_BUDGET_EXCEEDED (not searched), TIMED_OUT or "
                    + "TEMPORARY_ERROR; null otherwise", nullable = true, example = REASON_TIMED_OUT)
            String unavailableReason,
            @Schema(description = "Eligible sales found; null when UNAVAILABLE", nullable = true,
                    example = "14") Integer foundCount,
            @Schema(description = "Sales needed for COMPARABLES_FOUND; null when UNAVAILABLE", nullable = true,
                    example = "3") Integer minimumCount,
            @Schema(description = "True when the search stopped at its maximum, so more sales may exist; null when "
                    + "UNAVAILABLE", nullable = true, example = "false") Boolean moreMayExist,
            @Schema(description = "First sale date searched (not the market period); null when UNAVAILABLE",
                    nullable = true, example = "2024-12-14")
            @JsonFormat(shape = JsonFormat.Shape.STRING) LocalDate saleDateFrom,
            @Schema(description = "Last sale date searched; null when UNAVAILABLE", nullable = true,
                    example = "2026-12-14")
            @JsonFormat(shape = JsonFormat.Shape.STRING) LocalDate saleDateTo,
            @Schema(description = "Limits of the evidence, as the comparables service gives them; empty when "
                    + "UNAVAILABLE") List<String> warnings,
            @Schema(description = "The ranked sales of this property, same search",
                    example = "/api/properties/id/1201/comparables") String link) {
    }
}

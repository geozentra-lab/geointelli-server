package com.geointelli.ai.property.service.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * Target-market card of the user dashboard (SCRUM-100): the market summary (SCRUM-136) of one target county saved in
 * the current user's preferences. Every figure comes from the market summary; when no target county is saved or no
 * market evidence exists the card is UNAVAILABLE with its reason and no figure.
 */
@Data
public class TargetMarketCardDTO {

    public static final String SCOPE_CURRENT_USER = "CURRENT_USER";

    public static final String STATUS_OK = "OK";
    public static final String STATUS_UNAVAILABLE = "UNAVAILABLE";
    public static final String STATUS_ERROR = "ERROR";

    /** No target county is saved in the preferences. */
    public static final String REASON_NO_TARGET_MARKET = "NO_TARGET_MARKET";
    /** The county has no FIPS code, so market evidence cannot be looked up for it. */
    public static final String REASON_MARKET_NOT_SUPPORTED = "MARKET_NOT_SUPPORTED";
    /** The market summary has no evidence for the county. */
    public static final String REASON_NO_MARKET_DATA = "NO_MARKET_DATA";

    @Schema(description = "Whose target market the card shows; always CURRENT_USER", example = SCOPE_CURRENT_USER)
    private String scope;

    @Schema(description = "When the card was built (server time)")
    private LocalDateTime generatedAt;

    @Schema(description = "OK when the market has evidence, even partial (see summary.status); UNAVAILABLE when no "
            + "target county is saved or no evidence exists; ERROR is reserved for the composed dashboard",
            example = STATUS_OK)
    private String status;

    @Schema(description = "Why the card is UNAVAILABLE: NO_TARGET_MARKET, MARKET_NOT_SUPPORTED or NO_MARKET_DATA; "
            + "null otherwise", nullable = true, example = REASON_NO_TARGET_MARKET)
    private String unavailableReason;

    @Schema(description = "Readable reason when status is UNAVAILABLE or ERROR, otherwise null", nullable = true)
    private String error;

    @Schema(description = "The target county shown; null when none is saved", nullable = true)
    private CountyLocationDTO targetMarket;

    @Schema(description = "Every target county saved in my preferences, in my order; empty when none is saved")
    private List<CountyLocationDTO> targetMarkets;

    @Schema(description = "First day of the market period; null when neither the sales and listings nor the inventory "
            + "and demand have one, even on an OK card (for example when the only evidence is rents). The rent "
            + "sections of the summary have their own dates", nullable = true, example = "2025-11-01")
    private LocalDate periodFrom;

    @Schema(description = "Last day of the market period; null exactly when periodFrom is null", nullable = true,
            example = "2026-10-31")
    private LocalDate periodTo;

    @Schema(description = "Freshness: newest day covered by the data of any section; null without evidence",
            nullable = true, example = "2026-10-31")
    private LocalDate latestDataDate;

    @Schema(description = "The market summary of GET /api/markets/COUNTY-{fips}/summary, unchanged; null when the "
            + "card is UNAVAILABLE", nullable = true)
    private MarketSummaryDTO summary;
}

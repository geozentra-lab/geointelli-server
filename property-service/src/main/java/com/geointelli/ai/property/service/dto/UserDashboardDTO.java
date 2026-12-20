package com.geointelli.ai.property.service.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;

/**
 * Composed normal-user dashboard (SCRUM-84 / SCRUM-102): the cards of the current user in one response. Each card is
 * the response of its own service, unchanged. A card that could not be loaded is named in {@code failedCards} and
 * keeps its place with status {@code ERROR}, a generic {@code error} and no data, so a failure is never shown as real
 * data; the other cards are kept. {@code recommendations} has no ERROR status, so it is null instead.
 */
public record UserDashboardDTO(
        @Schema(description = "Whose data the dashboard shows; always CURRENT_USER", example = SCOPE_CURRENT_USER)
        String scope,

        @Schema(description = "When the dashboard was built (UTC); each card also has its own generatedAt")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        Instant generatedAt,

        @Schema(description = "OK: every card loaded, even if some are empty; PARTIAL: some cards could not be loaded "
                + "(see failedCards), the others are kept", example = STATUS_OK)
        String status,

        @Schema(description = "Names of the cards that could not be loaded: each has status ERROR, except "
                + "recommendations, which is null; empty when every card loaded", example = "[\"targetMarket\"]")
        List<String> failedCards,

        @Schema(description = "Maximum number of items in each list: favorites, saved searches, alert rules, "
                + "recommendations and activity", example = "5")
        int limit,

        @Schema(description = "Favorites card (SCRUM-95); status ERROR, with a generic error and no data, when it "
                + "could not be loaded")
        FavoritesCardDTO favorites,

        @Schema(description = "Saved-search card (SCRUM-96); status ERROR, with a generic error and no data, when it "
                + "could not be loaded")
        SavedSearchesCardDTO savedSearches,

        @Schema(description = "Alert-rule card (SCRUM-97); status ERROR, with a generic error and no data, when it "
                + "could not be loaded")
        AlertsCardDTO alerts,

        @Schema(description = "Response of the shared recommendation service (SCRUM-77), as GET /api/recommendations; "
                + "null when it could not be loaded, since this response has no ERROR status", nullable = true)
        RecommendationResponseDTO recommendations,

        @Schema(description = "Affordability card (SCRUM-99), INCOMPLETE when a required input is not given; status "
                + "ERROR, with a generic error and no data, when it could not be loaded")
        AffordabilityCardDTO affordability,

        @Schema(description = "Target-market card (SCRUM-100), with its market period; status ERROR, with a generic "
                + "error and no data, when it could not be loaded")
        TargetMarketCardDTO targetMarket,

        @Schema(description = "Recent-activity card (SCRUM-101); status ERROR, with a generic error and no data, when "
                + "it could not be loaded")
        ActivityCardDTO activity) {

    public static final String SCOPE_CURRENT_USER = "CURRENT_USER";

    public static final String STATUS_OK = "OK";
    public static final String STATUS_PARTIAL = "PARTIAL";

    public static final String CARD_FAVORITES = "favorites";
    public static final String CARD_SAVED_SEARCHES = "savedSearches";
    public static final String CARD_ALERTS = "alerts";
    public static final String CARD_RECOMMENDATIONS = "recommendations";
    public static final String CARD_AFFORDABILITY = "affordability";
    public static final String CARD_TARGET_MARKET = "targetMarket";
    public static final String CARD_ACTIVITY = "activity";
}

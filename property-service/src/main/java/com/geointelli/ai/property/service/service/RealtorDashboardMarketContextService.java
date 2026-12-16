package com.geointelli.ai.property.service.service;

import com.geointelli.ai.property.service.dto.RealtorMarketContextCardDTO;

/**
 * Market-context card of the realtor dashboard (SCRUM-111): the properties of the current user's open deals and open
 * leads, with the market summary of their county ({@link MarketSummaryService}) and the state of their comparable
 * sales ({@link ComparableService}). No figure is computed here, and no period is combined with another one.
 */
public interface RealtorDashboardMarketContextService {
    /** Number of properties when the caller does not pass a limit. */
    int DEFAULT_LIMIT = 3;
    /** Largest accepted limit: each property runs one comparable search. */
    int MAX_LIMIT = 5;

    /**
     * Builds the card for the user identified by the bearer token.
     * <p>
     * Without {@code propertyId} the card shows the first {@code limit} properties: open deals first, then open
     * leads, newest first. It is UNAVAILABLE, with its reason, when the user has no such property. A property stays
     * in the card when evidence is missing: the market reason and the comparables status say what is missing. The
     * reads share a time budget; a market or comparables that times out or meets a temporary database error is
     * UNAVAILABLE with its reason, and any other error is thrown.
     *
     * @param propertyId one property of the user's open deals or leads, or null for the first ones
     * @param limit maximum number of properties; must be between 1 and {@link #MAX_LIMIT}
     * @return the card, with one market per county of the properties shown
     * @throws IllegalArgumentException if {@code propertyId} is not positive or {@code limit} is out of range
     * @throws org.springframework.web.server.ResponseStatusException 401 when no bearer token identifies the current
     *         user; 404 when {@code propertyId} is in none of the user's open deals and leads, whether or not the
     *         property exists
     */
    RealtorMarketContextCardDTO getMarketContextCard(Long propertyId, int limit);
}

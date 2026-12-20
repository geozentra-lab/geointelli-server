package com.geointelli.ai.property.service.service;

import com.geointelli.ai.property.service.dto.TargetMarketCardDTO;

/**
 * Target-market card of the normal-user dashboard (SCRUM-100): the market summary (SCRUM-136) of a target county
 * saved in the current user's preferences. No statistic is computed here and no market is guessed.
 */
public interface UserDashboardTargetMarketService {

    /**
     * Builds the target-market card for the user identified by the bearer token.
     * <p>
     * Without {@code countyId} the card shows the first target county of the user's preferences. The card is
     * UNAVAILABLE, with its reason and no figure, when no target county is saved, when the county has no FIPS code or
     * when no market evidence exists for it. Thin or partial evidence gives an OK card: the summary's own status and
     * sections say what is missing.
     *
     * @param countyId one of the user's saved target counties, or null for the first one
     * @return the card, with every saved target county in {@code targetMarkets}
     * @throws IllegalArgumentException if {@code countyId} is not positive
     * @throws org.springframework.web.server.ResponseStatusException 401 when no bearer token identifies the
     *         current user; 404 when {@code countyId} is not one of the user's saved target counties, whether or not
     *         the county exists
     */
    TargetMarketCardDTO getTargetMarketCard(Long countyId);
}

package com.geointelli.ai.property.service.service;

import com.geointelli.ai.property.service.dto.AffordabilityCalculationRequest;
import com.geointelli.ai.property.service.dto.UserDashboardDTO;

/**
 * Composes the normal-user dashboard (SCRUM-102, story SCRUM-84) from the existing card services. Nothing is
 * calculated here and every personal card is read for the user of the bearer token.
 */
public interface UserDashboardService {

    /** Items in each list when the caller does not pass a limit. */
    int DEFAULT_LIMIT = 5;
    /** Largest limit a caller may ask for; every card service accepts it. */
    int MAX_LIMIT = 20;

    /**
     * Builds the dashboard of the current user. A card that cannot be loaded is named in {@code failedCards} and has
     * status {@code ERROR} with a generic {@code error}, never the cause; {@code recommendations}, which has no ERROR
     * status, is null instead. The other cards are kept.
     *
     * @param limit               maximum number of items in each list, 1 to {@value #MAX_LIMIT}
     * @param countyId            one of the user's saved target counties, or null for the first one
     * @param affordabilityInputs inputs of the affordability card; may be partly or entirely empty
     * @return the dashboard, {@code OK} or {@code PARTIAL}
     * @throws IllegalArgumentException if {@code limit}, {@code countyId} or an affordability input is out of range
     * @throws org.springframework.web.server.ResponseStatusException 401 when no bearer token identifies the current
     *         user; 404 when {@code countyId} is not one of the user's saved target counties; 503 when none of the
     *         cards that read stored data can be loaded
     */
    UserDashboardDTO getDashboard(int limit, Long countyId, AffordabilityCalculationRequest affordabilityInputs);
}

package com.geointelli.ai.property.service.service.impl;

import com.geointelli.ai.property.service.dto.ActivityCardDTO;
import com.geointelli.ai.property.service.dto.AffordabilityCalculationRequest;
import com.geointelli.ai.property.service.dto.AffordabilityCardDTO;
import com.geointelli.ai.property.service.dto.AlertsCardDTO;
import com.geointelli.ai.property.service.dto.FavoritesCardDTO;
import com.geointelli.ai.property.service.dto.RecommendationResponseDTO;
import com.geointelli.ai.property.service.dto.SavedSearchesCardDTO;
import com.geointelli.ai.property.service.dto.TargetMarketCardDTO;
import com.geointelli.ai.property.service.dto.UserDashboardDTO;
import com.geointelli.ai.property.service.service.CurrentUserService;
import com.geointelli.ai.property.service.service.RecommendationService;
import com.geointelli.ai.property.service.service.UserDashboardActivityService;
import com.geointelli.ai.property.service.service.UserDashboardAffordabilityService;
import com.geointelli.ai.property.service.service.UserDashboardAlertsService;
import com.geointelli.ai.property.service.service.UserDashboardFavoritesService;
import com.geointelli.ai.property.service.service.UserDashboardSavedSearchesService;
import com.geointelli.ai.property.service.service.UserDashboardService;
import com.geointelli.ai.property.service.service.UserDashboardTargetMarketService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Checks the input, then calls each card service on its own: when one throws, its card is null and named in
 * {@code failedCards}, and the others are kept. The causes are written to the log, not sent to the client.
 * <p>
 * This class is deliberately not {@code @Transactional}: a card failing inside a shared transaction would mark it
 * rollback-only and make the whole response fail.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserDashboardServiceImpl implements UserDashboardService {

    static final String UNAVAILABLE = "The user dashboard is temporarily unavailable";

    /** Cards that read stored data; the affordability card only uses the inputs given. */
    private static final List<String> STORED_DATA_CARDS = List.of(
            UserDashboardDTO.CARD_FAVORITES, UserDashboardDTO.CARD_SAVED_SEARCHES, UserDashboardDTO.CARD_ALERTS,
            UserDashboardDTO.CARD_RECOMMENDATIONS, UserDashboardDTO.CARD_TARGET_MARKET,
            UserDashboardDTO.CARD_ACTIVITY);

    private final CurrentUserService currentUserService;
    private final UserDashboardFavoritesService favoritesService;
    private final UserDashboardSavedSearchesService savedSearchesService;
    private final UserDashboardAlertsService alertsService;
    private final RecommendationService recommendationService;
    private final UserDashboardAffordabilityService affordabilityService;
    private final UserDashboardTargetMarketService targetMarketService;
    private final UserDashboardActivityService activityService;

    /** {@inheritDoc} */
    @Override
    public UserDashboardDTO getDashboard(int limit, Long countyId,
                                         AffordabilityCalculationRequest affordabilityInputs) {
        // 1. Identity and input fail the whole request, before any stored data is read
        currentUserService.getCurrentKeycloakUserId();
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_LIMIT + ", got " + limit);
        }
        if (countyId != null && countyId < 1) {
            throw new IllegalArgumentException("countyId must be positive, got " + countyId);
        }
        Instant generatedAt = Instant.now();
        List<String> failedCards = new ArrayList<>();
        AffordabilityCardDTO affordability = loadAffordability(affordabilityInputs, failedCards);
        TargetMarketCardDTO targetMarket = loadTargetMarket(countyId, failedCards);

        // 2. Each remaining card alone: a failure never removes the others
        FavoritesCardDTO favorites = load(UserDashboardDTO.CARD_FAVORITES, failedCards,
                () -> favoritesService.getFavoritesCard(limit));
        SavedSearchesCardDTO savedSearches = load(UserDashboardDTO.CARD_SAVED_SEARCHES, failedCards,
                () -> savedSearchesService.getSavedSearchesCard(limit));
        AlertsCardDTO alerts = load(UserDashboardDTO.CARD_ALERTS, failedCards,
                () -> alertsService.getAlertsCard(limit));
        RecommendationResponseDTO recommendations = load(UserDashboardDTO.CARD_RECOMMENDATIONS, failedCards,
                () -> recommendationService.recommend(limit));
        ActivityCardDTO activity = load(UserDashboardDTO.CARD_ACTIVITY, failedCards,
                () -> activityService.getActivityCard(limit));

        // 3. No stored data at all is an outage, not a dashboard
        if (failedCards.containsAll(STORED_DATA_CARDS)) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, UNAVAILABLE);
        }
        String status = failedCards.isEmpty() ? UserDashboardDTO.STATUS_OK : UserDashboardDTO.STATUS_PARTIAL;
        return new UserDashboardDTO(UserDashboardDTO.SCOPE_CURRENT_USER, generatedAt, status,
                List.copyOf(failedCards), limit, favorites, savedSearches, alerts, recommendations, affordability,
                targetMarket, activity);
    }

    /** An out-of-range input is a 400 for the whole request; any other failure only fails this card. */
    private AffordabilityCardDTO loadAffordability(AffordabilityCalculationRequest inputs, List<String> failedCards) {
        try {
            return affordabilityService.getAffordabilityCard(inputs);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (RuntimeException e) {
            return failed(UserDashboardDTO.CARD_AFFORDABILITY, failedCards, e);
        }
    }

    /** A countyId that is not in the user's preferences is a 404; any other failure only fails this card. */
    private TargetMarketCardDTO loadTargetMarket(Long countyId, List<String> failedCards) {
        try {
            return targetMarketService.getTargetMarketCard(countyId);
        } catch (RuntimeException e) {
            if (countyId != null && e instanceof ResponseStatusException status
                    && status.getStatusCode().value() == HttpStatus.NOT_FOUND.value()) {
                throw e;
            }
            return failed(UserDashboardDTO.CARD_TARGET_MARKET, failedCards, e);
        }
    }

    private static <T> T load(String cardName, List<String> failedCards, Supplier<T> loader) {
        try {
            return loader.get();
        } catch (RuntimeException e) {
            return failed(cardName, failedCards, e);
        }
    }

    /** Logs the cause, records the card name and gives the null card. */
    private static <T> T failed(String cardName, List<String> failedCards, RuntimeException cause) {
        log.warn("User dashboard card {} could not be loaded", cardName, cause);
        failedCards.add(cardName);
        return null;
    }
}

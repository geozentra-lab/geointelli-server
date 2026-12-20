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
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Checks the input, then calls each card service on its own: when one throws, it is replaced by an ERROR card with a
 * generic {@code error}, named in {@code failedCards}, and the others are kept. The recommendation response has no
 * ERROR status, so it is null instead. The causes are written to the log, not sent to the client.
 * <p>
 * This class is deliberately not {@code @Transactional}: a card failing inside a shared transaction would mark it
 * rollback-only and make the whole response fail.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserDashboardServiceImpl implements UserDashboardService {

    /** The {@code error} of every ERROR card; the cause is only written to the log. */
    static final String CARD_ERROR = "This card could not be loaded; the other cards are not affected.";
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
        // The cards give their generatedAt in server time, so an ERROR card does too
        LocalDateTime cardTime = LocalDateTime.ofInstant(generatedAt, ZoneId.systemDefault());
        List<String> failedCards = new ArrayList<>();
        AffordabilityCardDTO affordability = loadAffordability(affordabilityInputs, failedCards, cardTime);
        TargetMarketCardDTO targetMarket = loadTargetMarket(countyId, failedCards, cardTime);

        // 2. Each remaining card alone: a failure becomes an ERROR card, the other cards are kept
        FavoritesCardDTO favorites = load(UserDashboardDTO.CARD_FAVORITES, failedCards,
                () -> favoritesService.getFavoritesCard(limit), () -> favoritesError(limit, cardTime));
        SavedSearchesCardDTO savedSearches = load(UserDashboardDTO.CARD_SAVED_SEARCHES, failedCards,
                () -> savedSearchesService.getSavedSearchesCard(limit), () -> savedSearchesError(limit, cardTime));
        AlertsCardDTO alerts = load(UserDashboardDTO.CARD_ALERTS, failedCards,
                () -> alertsService.getAlertsCard(limit), () -> alertsError(limit, cardTime));
        // The recommendation response has no ERROR status: it stays null and is named in failedCards
        RecommendationResponseDTO recommendations = load(UserDashboardDTO.CARD_RECOMMENDATIONS, failedCards,
                () -> recommendationService.recommend(limit), () -> null);
        ActivityCardDTO activity = load(UserDashboardDTO.CARD_ACTIVITY, failedCards,
                () -> activityService.getActivityCard(limit), () -> activityError(limit, cardTime));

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
    private AffordabilityCardDTO loadAffordability(AffordabilityCalculationRequest inputs, List<String> failedCards,
                                                   LocalDateTime cardTime) {
        try {
            return affordabilityService.getAffordabilityCard(inputs);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (RuntimeException e) {
            return failed(UserDashboardDTO.CARD_AFFORDABILITY, failedCards, e, () -> affordabilityError(cardTime));
        }
    }

    /** A countyId that is not in the user's preferences is a 404; any other failure only fails this card. */
    private TargetMarketCardDTO loadTargetMarket(Long countyId, List<String> failedCards, LocalDateTime cardTime) {
        try {
            return targetMarketService.getTargetMarketCard(countyId);
        } catch (RuntimeException e) {
            if (countyId != null && e instanceof ResponseStatusException status
                    && status.getStatusCode().value() == HttpStatus.NOT_FOUND.value()) {
                throw e;
            }
            return failed(UserDashboardDTO.CARD_TARGET_MARKET, failedCards, e, () -> targetMarketError(cardTime));
        }
    }

    /** Runs one card; on any exception, records it and returns the error card instead. */
    private static <T> T load(String cardName, List<String> failedCards, Supplier<T> loader, Supplier<T> errorCard) {
        try {
            return loader.get();
        } catch (RuntimeException e) {
            return failed(cardName, failedCards, e, errorCard);
        }
    }

    /** Logs the cause, records the card name and gives the error card, which never contains the cause. */
    private static <T> T failed(String cardName, List<String> failedCards, RuntimeException cause,
                                Supplier<T> errorCard) {
        log.warn("User dashboard card {} could not be loaded", cardName, cause);
        failedCards.add(cardName);
        return errorCard.get();
    }

    // ERROR cards, like the investor and lender ones: scope, generatedAt, status, error and the limit asked for.
    // Every list and object is null; the counts are primitives in the card DTOs, so they stay 0 and mean nothing.

    private static FavoritesCardDTO favoritesError(int limit, LocalDateTime generatedAt) {
        FavoritesCardDTO card = new FavoritesCardDTO();
        card.setScope(FavoritesCardDTO.SCOPE_CURRENT_USER);
        card.setGeneratedAt(generatedAt);
        card.setStatus(FavoritesCardDTO.STATUS_ERROR);
        card.setError(CARD_ERROR);
        card.setLimit(limit);
        return card;
    }

    private static SavedSearchesCardDTO savedSearchesError(int limit, LocalDateTime generatedAt) {
        SavedSearchesCardDTO card = new SavedSearchesCardDTO();
        card.setScope(SavedSearchesCardDTO.SCOPE_CURRENT_USER);
        card.setGeneratedAt(generatedAt);
        card.setStatus(SavedSearchesCardDTO.STATUS_ERROR);
        card.setError(CARD_ERROR);
        card.setLimit(limit);
        return card;
    }

    private static AlertsCardDTO alertsError(int limit, LocalDateTime generatedAt) {
        AlertsCardDTO card = new AlertsCardDTO();
        card.setScope(AlertsCardDTO.SCOPE_CURRENT_USER);
        card.setGeneratedAt(generatedAt);
        card.setStatus(AlertsCardDTO.STATUS_ERROR);
        card.setError(CARD_ERROR);
        card.setLimit(limit);
        return card;
    }

    private static ActivityCardDTO activityError(int limit, LocalDateTime generatedAt) {
        ActivityCardDTO card = new ActivityCardDTO();
        card.setScope(ActivityCardDTO.SCOPE_CURRENT_USER);
        card.setGeneratedAt(generatedAt);
        card.setStatus(ActivityCardDTO.STATUS_ERROR);
        card.setError(CARD_ERROR);
        card.setLimit(limit);
        return card;
    }

    private static AffordabilityCardDTO affordabilityError(LocalDateTime generatedAt) {
        AffordabilityCardDTO card = new AffordabilityCardDTO();
        card.setScope(AffordabilityCardDTO.SCOPE_CURRENT_USER);
        card.setGeneratedAt(generatedAt);
        card.setStatus(AffordabilityCardDTO.STATUS_ERROR);
        card.setError(CARD_ERROR);
        return card;
    }

    private static TargetMarketCardDTO targetMarketError(LocalDateTime generatedAt) {
        TargetMarketCardDTO card = new TargetMarketCardDTO();
        card.setScope(TargetMarketCardDTO.SCOPE_CURRENT_USER);
        card.setGeneratedAt(generatedAt);
        card.setStatus(TargetMarketCardDTO.STATUS_ERROR);
        card.setError(CARD_ERROR);
        return card;
    }
}

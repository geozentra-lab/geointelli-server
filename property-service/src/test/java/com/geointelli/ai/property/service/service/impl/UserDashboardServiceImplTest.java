package com.geointelli.ai.property.service.service.impl;

import com.geointelli.ai.property.service.dto.ActivityCardDTO;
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
import com.geointelli.ai.property.service.service.UserDashboardTargetMarketService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UserDashboardServiceImplTest {

    private static final RuntimeException DOWN = new IllegalStateException("database down");

    @Mock CurrentUserService currentUserService;
    @Mock UserDashboardFavoritesService favoritesService;
    @Mock UserDashboardSavedSearchesService savedSearchesService;
    @Mock UserDashboardAlertsService alertsService;
    @Mock RecommendationService recommendationService;
    @Mock UserDashboardAffordabilityService affordabilityService;
    @Mock UserDashboardTargetMarketService targetMarketService;
    @Mock UserDashboardActivityService activityService;
    @InjectMocks UserDashboardServiceImpl service;

    private final FavoritesCardDTO favorites = new FavoritesCardDTO();
    private final SavedSearchesCardDTO savedSearches = new SavedSearchesCardDTO();
    private final AlertsCardDTO alerts = new AlertsCardDTO();
    private final RecommendationResponseDTO recommendations = new RecommendationResponseDTO(
            RecommendationResponseDTO.Status.NO_PREFERENCES, Instant.parse("2026-12-18T10:00:00Z"),
            "PROPERTY_RECORDS", null, "COUNTY_MATCH_THEN_PROPERTY_ID_ASC", 5, List.of(), null, null, List.of(),
            List.of(), List.of());
    private final AffordabilityCardDTO affordability = new AffordabilityCardDTO();
    private final TargetMarketCardDTO targetMarket = new TargetMarketCardDTO();
    private final ActivityCardDTO activity = new ActivityCardDTO();

    @BeforeEach
    void everyCardLoads() {
        when(currentUserService.getCurrentKeycloakUserId()).thenReturn("user-a");
        when(favoritesService.getFavoritesCard(5)).thenReturn(favorites);
        when(savedSearchesService.getSavedSearchesCard(5)).thenReturn(savedSearches);
        when(alertsService.getAlertsCard(5)).thenReturn(alerts);
        when(recommendationService.recommend(5)).thenReturn(recommendations);
        when(affordabilityService.getAffordabilityCard(any())).thenReturn(affordability);
        when(targetMarketService.getTargetMarketCard(any())).thenReturn(targetMarket);
        when(activityService.getActivityCard(5)).thenReturn(activity);
    }

    private void storedDataDown() {
        when(favoritesService.getFavoritesCard(anyInt())).thenThrow(DOWN);
        when(savedSearchesService.getSavedSearchesCard(anyInt())).thenThrow(DOWN);
        when(alertsService.getAlertsCard(anyInt())).thenThrow(DOWN);
        when(recommendationService.recommend(anyInt())).thenThrow(DOWN);
        when(targetMarketService.getTargetMarketCard(any())).thenThrow(DOWN);
    }

    @Test
    @DisplayName("Every card loaded: OK, each card exactly as its own service returned it")
    void allCards() {
        UserDashboardDTO dashboard = service.getDashboard(5, null, null);

        assertThat(dashboard.scope()).isEqualTo("CURRENT_USER");
        assertThat(dashboard.status()).isEqualTo("OK");
        assertThat(dashboard.failedCards()).isEmpty();
        assertThat(dashboard.limit()).isEqualTo(5);
        assertThat(dashboard.generatedAt()).isNotNull();
        assertThat(dashboard.favorites()).isSameAs(favorites);
        assertThat(dashboard.savedSearches()).isSameAs(savedSearches);
        assertThat(dashboard.alerts()).isSameAs(alerts);
        assertThat(dashboard.recommendations()).isSameAs(recommendations);
        assertThat(dashboard.affordability()).isSameAs(affordability);
        assertThat(dashboard.targetMarket()).isSameAs(targetMarket);
        assertThat(dashboard.activity()).isSameAs(activity);
    }

    @Test
    @DisplayName("A failing card is null and named; the others are kept")
    void oneCardFails() {
        when(favoritesService.getFavoritesCard(5)).thenThrow(DOWN);

        UserDashboardDTO dashboard = service.getDashboard(5, null, null);

        assertThat(dashboard.status()).isEqualTo("PARTIAL");
        assertThat(dashboard.failedCards()).containsExactly("favorites");
        assertThat(dashboard.favorites()).isNull();
        assertThat(dashboard.alerts()).isSameAs(alerts);
        assertThat(dashboard.activity()).isSameAs(activity);
    }

    @Test
    @DisplayName("One stored-data card is enough to answer PARTIAL")
    void onlyActivityLeft() {
        storedDataDown();

        UserDashboardDTO dashboard = service.getDashboard(5, null, null);

        assertThat(dashboard.status()).isEqualTo("PARTIAL");
        assertThat(dashboard.failedCards()).containsExactlyInAnyOrder(
                "favorites", "savedSearches", "alerts", "recommendations", "targetMarket");
        assertThat(dashboard.activity()).isSameAs(activity);
    }

    @Test
    @DisplayName("No stored-data card at all is a 503, even when affordability was calculated")
    void outage() {
        storedDataDown();
        when(activityService.getActivityCard(anyInt())).thenThrow(DOWN);

        assertThatThrownBy(() -> service.getDashboard(5, null, null))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.getReason()).isEqualTo("The user dashboard is temporarily unavailable");
                });
    }

    @ParameterizedTest
    @ValueSource(ints = { -1, 0, 21 })
    @DisplayName("An invalid limit is a 400 before any card is loaded")
    void invalidLimit(int limit) {
        assertThatThrownBy(() -> service.getDashboard(limit, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("limit must be between 1 and 20, got " + limit);
        verifyNoInteractions(favoritesService, affordabilityService, targetMarketService);
    }

    @Test
    @DisplayName("A countyId that is not positive is a 400 before any card is loaded")
    void invalidCounty() {
        assertThatThrownBy(() -> service.getDashboard(5, 0L, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("countyId must be positive, got 0");
        verifyNoInteractions(favoritesService, affordabilityService, targetMarketService);
    }

    @Test
    @DisplayName("An invalid affordability input is a 400 for the request; any other failure only fails the card")
    void affordabilityErrors() {
        when(affordabilityService.getAffordabilityCard(any()))
                .thenThrow(new IllegalArgumentException("annualGrossIncome: must be greater than 0"));
        assertThatThrownBy(() -> service.getDashboard(5, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("annualGrossIncome: must be greater than 0");
        verifyNoInteractions(favoritesService);

        doThrow(new ArithmeticException("overflow")).when(affordabilityService).getAffordabilityCard(any());
        assertThat(service.getDashboard(5, null, null).failedCards()).containsExactly("affordability");
    }

    @Test
    @DisplayName("A countyId outside the user's preferences is a 404; without countyId the same error only fails the card")
    void foreignCounty() {
        when(targetMarketService.getTargetMarketCard(any()))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Target market not found"));

        assertThatThrownBy(() -> service.getDashboard(5, 99L, null))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThat(service.getDashboard(5, null, null).failedCards()).containsExactly("targetMarket");
    }

    @Test
    @DisplayName("Without a bearer token the request is a 401 and no card is loaded")
    void noToken() {
        when(currentUserService.getCurrentKeycloakUserId())
                .thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED));

        assertThatThrownBy(() -> service.getDashboard(5, null, null))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED));
        verifyNoInteractions(favoritesService, affordabilityService, targetMarketService);
    }
}

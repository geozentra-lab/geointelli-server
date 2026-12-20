package com.geointelli.ai.property.service.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;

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

    /** A cause whose text must never reach the response. */
    private static final String CAUSE = "connection to db.internal:5432 refused";
    private static final RuntimeException DOWN = new IllegalStateException(CAUSE);
    private static final String CARD_ERROR = "This card could not be loaded; the other cards are not affected.";
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();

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

    private void failCard(String cardName) {
        switch (cardName) {
            case "favorites" -> when(favoritesService.getFavoritesCard(anyInt())).thenThrow(DOWN);
            case "savedSearches" -> when(savedSearchesService.getSavedSearchesCard(anyInt())).thenThrow(DOWN);
            case "alerts" -> when(alertsService.getAlertsCard(anyInt())).thenThrow(DOWN);
            case "recommendations" -> when(recommendationService.recommend(anyInt())).thenThrow(DOWN);
            case "affordability" -> when(affordabilityService.getAffordabilityCard(any())).thenThrow(DOWN);
            case "targetMarket" -> when(targetMarketService.getTargetMarketCard(any())).thenThrow(DOWN);
            case "activity" -> when(activityService.getActivityCard(anyInt())).thenThrow(DOWN);
            default -> throw new IllegalArgumentException(cardName);
        }
    }

    private void storedDataDown() {
        List.of("favorites", "savedSearches", "alerts", "recommendations", "targetMarket").forEach(this::failCard);
    }

    private static Object card(UserDashboardDTO dashboard, String cardName) {
        return switch (cardName) {
            case "favorites" -> dashboard.favorites();
            case "savedSearches" -> dashboard.savedSearches();
            case "alerts" -> dashboard.alerts();
            case "recommendations" -> dashboard.recommendations();
            case "affordability" -> dashboard.affordability();
            case "targetMarket" -> dashboard.targetMarket();
            case "activity" -> dashboard.activity();
            default -> throw new IllegalArgumentException(cardName);
        };
    }

    private Map<String, Object> loadedCards() {
        return Map.of("favorites", favorites, "savedSearches", savedSearches, "alerts", alerts,
                "recommendations", recommendations, "affordability", affordability, "targetMarket", targetMarket,
                "activity", activity);
    }

    /** Status ERROR, the generic error, the scope, the dashboard time, the limit asked for, and no data. */
    private static void assertErrorCard(UserDashboardDTO dashboard, String cardName) {
        JsonNode card = MAPPER.valueToTree(card(dashboard, cardName));
        assertThat(card.get("status").asText()).as(cardName).isEqualTo("ERROR");
        assertThat(card.get("error").asText()).as(cardName).isEqualTo(CARD_ERROR);
        assertThat(card.get("scope").asText()).as(cardName).isEqualTo("CURRENT_USER");
        assertThat(card.get("generatedAt")).as(cardName).isEqualTo(
                MAPPER.valueToTree(LocalDateTime.ofInstant(dashboard.generatedAt(), ZoneId.systemDefault())));
        if (card.has("limit")) {
            assertThat(card.get("limit").asInt()).as(cardName).isEqualTo(dashboard.limit());
        }
        card.fields().forEachRemaining(field -> {
            if (!Set.of("status", "error", "scope", "generatedAt", "limit").contains(field.getKey())) {
                JsonNode value = field.getValue();
                assertThat(value.isNull() || value.isNumber() && value.asLong() == 0)
                        .as(cardName + "." + field.getKey() + " carries no data").isTrue();
            }
        });
    }

    private static String json(UserDashboardDTO dashboard) throws JsonProcessingException {
        return MAPPER.writeValueAsString(dashboard);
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

    @ParameterizedTest
    @ValueSource(strings = { "favorites", "savedSearches", "alerts", "affordability", "targetMarket", "activity" })
    @DisplayName("A failing card is an ERROR card with the generic error and is named; the others are kept")
    void oneCardFails(String cardName) throws JsonProcessingException {
        failCard(cardName);

        UserDashboardDTO dashboard = service.getDashboard(5, null, null);

        assertThat(dashboard.status()).isEqualTo("PARTIAL");
        assertThat(dashboard.failedCards()).containsExactly(cardName);
        assertErrorCard(dashboard, cardName);
        loadedCards().forEach((name, loaded) -> {
            if (!name.equals(cardName)) {
                assertThat(card(dashboard, name)).as(name).isSameAs(loaded);
            }
        });
        assertThat(json(dashboard)).doesNotContain(CAUSE);
    }

    @Test
    @DisplayName("Failing recommendations are null and named, since they have no ERROR status; the others are kept")
    void recommendationsFail() throws JsonProcessingException {
        failCard("recommendations");

        UserDashboardDTO dashboard = service.getDashboard(5, null, null);

        assertThat(dashboard.status()).isEqualTo("PARTIAL");
        assertThat(dashboard.failedCards()).containsExactly("recommendations");
        assertThat(dashboard.recommendations()).isNull();
        loadedCards().forEach((name, loaded) -> {
            if (!name.equals("recommendations")) {
                assertThat(card(dashboard, name)).as(name).isSameAs(loaded);
            }
        });
        assertThat(json(dashboard)).doesNotContain(CAUSE);
    }

    @Test
    @DisplayName("One stored-data card is enough to answer PARTIAL; every failed card is ERROR or null")
    void onlyActivityLeft() throws JsonProcessingException {
        storedDataDown();

        UserDashboardDTO dashboard = service.getDashboard(5, null, null);

        assertThat(dashboard.status()).isEqualTo("PARTIAL");
        assertThat(dashboard.failedCards()).containsExactlyInAnyOrder(
                "favorites", "savedSearches", "alerts", "recommendations", "targetMarket");
        List.of("favorites", "savedSearches", "alerts", "targetMarket")
                .forEach(name -> assertErrorCard(dashboard, name));
        assertThat(dashboard.recommendations()).isNull();
        assertThat(dashboard.affordability()).isSameAs(affordability);
        assertThat(dashboard.activity()).isSameAs(activity);
        assertThat(json(dashboard)).doesNotContain(CAUSE);
    }

    @Test
    @DisplayName("Every card failing except affordability: each one ERROR or null, never the cause")
    void everyErrorCardShape() throws JsonProcessingException {
        storedDataDown();
        failCard("affordability");

        UserDashboardDTO dashboard = service.getDashboard(5, null, null);

        assertThat(dashboard.failedCards()).containsExactlyInAnyOrder(
                "favorites", "savedSearches", "alerts", "recommendations", "affordability", "targetMarket");
        List.of("favorites", "savedSearches", "alerts", "affordability", "targetMarket")
                .forEach(name -> assertErrorCard(dashboard, name));
        assertThat(dashboard.activity()).isSameAs(activity);
        assertThat(json(dashboard)).doesNotContain(CAUSE);
    }

    @Test
    @DisplayName("No stored-data card at all is a 503, even when affordability was calculated")
    void outage() {
        storedDataDown();
        failCard("activity");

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
        UserDashboardDTO dashboard = service.getDashboard(5, null, null);
        assertThat(dashboard.failedCards()).containsExactly("affordability");
        assertErrorCard(dashboard, "affordability");
    }

    @Test
    @DisplayName("A countyId not in the user's preferences is a 404; without countyId that error only fails the card")
    void foreignCounty() {
        when(targetMarketService.getTargetMarketCard(any()))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Target market not found"));

        assertThatThrownBy(() -> service.getDashboard(5, 99L, null))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        UserDashboardDTO dashboard = service.getDashboard(5, null, null);
        assertThat(dashboard.failedCards()).containsExactly("targetMarket");
        assertErrorCard(dashboard, "targetMarket");
    }

    @Test
    @DisplayName("With a countyId, a failure other than 404 only fails the target-market card")
    void countyGivenOtherFailure() {
        failCard("targetMarket");

        UserDashboardDTO dashboard = service.getDashboard(5, 7L, null);

        assertThat(dashboard.failedCards()).containsExactly("targetMarket");
        assertErrorCard(dashboard, "targetMarket");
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

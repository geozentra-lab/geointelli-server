package com.geointelli.ai.property.service.controller;

import com.geointelli.ai.property.service.config.AuthoritiesConverter;
import com.geointelli.ai.property.service.config.CorsConfig;
import com.geointelli.ai.property.service.config.SecurityConfig;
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
import com.geointelli.ai.property.service.service.impl.UserDashboardServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The endpoint behind the real security filter chain; only the token decoder and the service are replaced. */
@WebMvcTest(UserDashboardComposedController.class)
@Import({ SecurityConfig.class, AuthoritiesConverter.class, CorsConfig.class })
class UserDashboardComposedControllerTest {

    private static final String URL = "/api/dashboards/user";
    private static final String CARD_ERROR = "This card could not be loaded; the other cards are not affected.";
    /** A cause whose text must never reach the response. */
    private static final String CAUSE = "connection to db.internal:5432 refused";
    /** The cards that have an ERROR status; recommendations has none. */
    private static final List<String> ERROR_CARDS =
            List.of("favorites", "savedSearches", "alerts", "affordability", "targetMarket", "activity");

    @Autowired
    MockMvc mockMvc;
    @MockBean
    JwtDecoder decoder;
    @MockBean
    UserDashboardService userDashboardService;

    @BeforeEach
    void tokens() {
        for (String role : List.of("user", "investor", "realtor", "lender", "admin")) {
            when(decoder.decode(role)).thenReturn(Jwt.withTokenValue(role).header("alg", "RS256")
                    .subject("subject-" + role).claim("realm_access", Map.of("roles", List.of(role))).build());
        }
        when(decoder.decode("invalid")).thenThrow(new BadJwtException("Invalid token"));
        when(userDashboardService.getDashboard(anyInt(), any(), any())).thenReturn(partial());
    }

    private static UserDashboardDTO partial() {
        FavoritesCardDTO favorites = new FavoritesCardDTO();
        favorites.setStatus(FavoritesCardDTO.STATUS_OK);
        favorites.setRecent(List.of());
        TargetMarketCardDTO targetMarket = new TargetMarketCardDTO();
        targetMarket.setScope(TargetMarketCardDTO.SCOPE_CURRENT_USER);
        targetMarket.setStatus(TargetMarketCardDTO.STATUS_ERROR);
        targetMarket.setError(CARD_ERROR);
        return new UserDashboardDTO(UserDashboardDTO.SCOPE_CURRENT_USER, Instant.parse("2026-12-18T10:00:00Z"),
                UserDashboardDTO.STATUS_PARTIAL, List.of(UserDashboardDTO.CARD_TARGET_MARKET), 5, favorites,
                null, null, null, null, targetMarket, null);
    }

    private static MockHttpServletRequestBuilder as(String token) {
        return get(URL).header("Authorization", "Bearer " + token);
    }

    /**
     * Makes the endpoint answer through the real composer, over card services that each give an OK card, except
     * {@code failingCard}, which throws {@link #CAUSE}; a countyId of 99 is not one of the user's target counties.
     */
    private void composeWith(String failingCard) {
        UserDashboardFavoritesService favorites = mock(UserDashboardFavoritesService.class);
        UserDashboardSavedSearchesService savedSearches = mock(UserDashboardSavedSearchesService.class);
        UserDashboardAlertsService alerts = mock(UserDashboardAlertsService.class);
        RecommendationService recommendations = mock(RecommendationService.class);
        UserDashboardAffordabilityService affordability = mock(UserDashboardAffordabilityService.class);
        UserDashboardTargetMarketService targetMarket = mock(UserDashboardTargetMarketService.class);
        UserDashboardActivityService activity = mock(UserDashboardActivityService.class);

        FavoritesCardDTO favoritesCard = new FavoritesCardDTO();
        favoritesCard.setStatus(FavoritesCardDTO.STATUS_OK);
        when(favorites.getFavoritesCard(anyInt())).thenReturn(favoritesCard);
        SavedSearchesCardDTO savedSearchesCard = new SavedSearchesCardDTO();
        savedSearchesCard.setStatus(SavedSearchesCardDTO.STATUS_OK);
        when(savedSearches.getSavedSearchesCard(anyInt())).thenReturn(savedSearchesCard);
        AlertsCardDTO alertsCard = new AlertsCardDTO();
        alertsCard.setStatus(AlertsCardDTO.STATUS_OK);
        when(alerts.getAlertsCard(anyInt())).thenReturn(alertsCard);
        when(recommendations.recommend(anyInt())).thenReturn(new RecommendationResponseDTO(
                RecommendationResponseDTO.Status.NO_PREFERENCES, Instant.parse("2026-12-18T10:00:00Z"),
                "PROPERTY_RECORDS", null, "COUNTY_MATCH_THEN_PROPERTY_ID_ASC", 5, List.of(), null, null, List.of(),
                List.of(), List.of()));
        AffordabilityCardDTO affordabilityCard = new AffordabilityCardDTO();
        affordabilityCard.setStatus(AffordabilityCardDTO.STATUS_OK);
        when(affordability.getAffordabilityCard(any())).thenReturn(affordabilityCard);
        TargetMarketCardDTO targetMarketCard = new TargetMarketCardDTO();
        targetMarketCard.setStatus(TargetMarketCardDTO.STATUS_OK);
        when(targetMarket.getTargetMarketCard(any())).thenReturn(targetMarketCard);
        when(targetMarket.getTargetMarketCard(99L))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Target market not found"));
        ActivityCardDTO activityCard = new ActivityCardDTO();
        activityCard.setStatus(ActivityCardDTO.STATUS_OK);
        when(activity.getActivityCard(anyInt())).thenReturn(activityCard);

        RuntimeException cause = new IllegalStateException(CAUSE);
        switch (failingCard) {
            case "favorites" -> when(favorites.getFavoritesCard(anyInt())).thenThrow(cause);
            case "savedSearches" -> when(savedSearches.getSavedSearchesCard(anyInt())).thenThrow(cause);
            case "alerts" -> when(alerts.getAlertsCard(anyInt())).thenThrow(cause);
            case "recommendations" -> when(recommendations.recommend(anyInt())).thenThrow(cause);
            case "affordability" -> when(affordability.getAffordabilityCard(any())).thenThrow(cause);
            case "targetMarket" -> when(targetMarket.getTargetMarketCard(any())).thenThrow(cause);
            case "activity" -> when(activity.getActivityCard(anyInt())).thenThrow(cause);
            default -> { }
        }

        UserDashboardServiceImpl composer = new UserDashboardServiceImpl(mock(CurrentUserService.class), favorites,
                savedSearches, alerts, recommendations, affordability, targetMarket, activity);
        when(userDashboardService.getDashboard(anyInt(), any(), any())).thenAnswer(call -> composer.getDashboard(
                call.getArgument(0, Integer.class), call.getArgument(1), call.getArgument(2)));
    }

    /** The other cards that have an ERROR status loaded as usual, and the cause is nowhere in the body. */
    private static void othersLoadedNoCause(ResultActions result, String failedCard) throws Exception {
        for (String card : ERROR_CARDS) {
            if (!card.equals(failedCard)) {
                result.andExpect(jsonPath("$." + card + ".status").value("OK"));
            }
        }
        assertThat(result.andReturn().getResponse().getContentAsString()).doesNotContain(CAUSE);
    }

    @ParameterizedTest
    @ValueSource(strings = { "user", "investor", "realtor", "lender", "admin" })
    @DisplayName("Every signed-in account gets its dashboard, with the defaults")
    void everyRole(String role) throws Exception {
        mockMvc.perform(as(role))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scope").value("CURRENT_USER"))
                .andExpect(jsonPath("$.generatedAt").value("2026-12-18T10:00:00Z"))
                .andExpect(jsonPath("$.status").value("PARTIAL"))
                .andExpect(jsonPath("$.failedCards[0]").value("targetMarket"))
                .andExpect(jsonPath("$.favorites.count").value(0))
                .andExpect(jsonPath("$.favorites.recent").isEmpty())
                .andExpect(jsonPath("$.targetMarket.status").value("ERROR"))
                .andExpect(jsonPath("$.targetMarket.error").value(CARD_ERROR));
        verify(userDashboardService).getDashboard(eq(5), eq(null), any());
    }

    @ParameterizedTest
    @ValueSource(strings = { "favorites", "savedSearches", "alerts", "affordability", "targetMarket", "activity" })
    @DisplayName("A failing card is sent as an ERROR card with the generic error, never the cause; the others load")
    void failedCard(String cardName) throws Exception {
        composeWith(cardName);

        ResultActions result = mockMvc.perform(as("user"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PARTIAL"))
                .andExpect(jsonPath("$.failedCards", contains(cardName)))
                .andExpect(jsonPath("$." + cardName + ".status").value("ERROR"))
                .andExpect(jsonPath("$." + cardName + ".error").value(CARD_ERROR))
                .andExpect(jsonPath("$." + cardName + ".scope").value("CURRENT_USER"))
                .andExpect(jsonPath("$." + cardName + ".generatedAt").isNotEmpty())
                .andExpect(jsonPath("$.recommendations.status").value("NO_PREFERENCES"));
        othersLoadedNoCause(result, cardName);
    }

    @Test
    @DisplayName("Failing recommendations are sent as null and named; the other cards load")
    void failedRecommendations() throws Exception {
        composeWith("recommendations");

        ResultActions result = mockMvc.perform(as("user"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PARTIAL"))
                .andExpect(jsonPath("$.failedCards", contains("recommendations")))
                .andExpect(jsonPath("$.recommendations").value(nullValue()));
        othersLoadedNoCause(result, null);
    }

    @Test
    @DisplayName("Through the real composer, a countyId that is not mine is still a 404")
    void foreignCountyThroughComposer() throws Exception {
        composeWith("none");

        mockMvc.perform(as("user").param("countyId", "99")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Target market not found"));
        mockMvc.perform(as("user").param("countyId", "7")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OK"))
                .andExpect(jsonPath("$.targetMarket.status").value("OK"));
    }

    @Test
    @DisplayName("No token or an invalid one is a 401 and nothing is read")
    void unauthenticated() throws Exception {
        mockMvc.perform(get(URL)).andExpect(status().isUnauthorized());
        mockMvc.perform(as("invalid")).andExpect(status().isUnauthorized());
        verifyNoInteractions(userDashboardService);
    }

    @Test
    @DisplayName("limit, countyId and the affordability inputs reach the service")
    void parameters() throws Exception {
        mockMvc.perform(as("user").param("limit", "10").param("countyId", "7").param("annualGrossIncome", "96000")
                .param("loanTermYears", "30")).andExpect(status().isOk());

        ArgumentCaptor<AffordabilityCalculationRequest> inputs =
                ArgumentCaptor.forClass(AffordabilityCalculationRequest.class);
        verify(userDashboardService).getDashboard(eq(10), eq(7L), inputs.capture());
        assertThat(inputs.getValue().annualGrossIncome()).isEqualByComparingTo(new BigDecimal("96000"));
        assertThat(inputs.getValue().loanTermYears()).isEqualTo(30);
        assertThat(inputs.getValue().monthlyDebtPayments()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = { "limit", "countyId", "annualGrossIncome" })
    @DisplayName("A parameter that is not a number is a 400 and nothing is read")
    void notNumber(String parameter) throws Exception {
        mockMvc.perform(as("user").param(parameter, "abc")).andExpect(status().isBadRequest());
        verifyNoInteractions(userDashboardService);
    }

    @Test
    @DisplayName("The service's 400, 404 and 503 keep their status and message")
    void serviceErrors() throws Exception {
        doThrow(new IllegalArgumentException("limit must be between 1 and 20, got 0"))
                .when(userDashboardService).getDashboard(eq(0), any(), any());
        doThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Target market not found"))
                .when(userDashboardService).getDashboard(anyInt(), eq(99L), any());
        doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "The user dashboard is temporarily unavailable"))
                .when(userDashboardService).getDashboard(eq(6), any(), any());

        mockMvc.perform(as("user").param("limit", "0")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("limit must be between 1 and 20, got 0"));
        mockMvc.perform(as("user").param("countyId", "99")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Target market not found"));
        mockMvc.perform(as("user").param("limit", "6")).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value("The user dashboard is temporarily unavailable"));
    }
}

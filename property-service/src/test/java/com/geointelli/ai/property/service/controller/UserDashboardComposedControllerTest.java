package com.geointelli.ai.property.service.controller;

import com.geointelli.ai.property.service.config.AuthoritiesConverter;
import com.geointelli.ai.property.service.config.CorsConfig;
import com.geointelli.ai.property.service.config.SecurityConfig;
import com.geointelli.ai.property.service.dto.AffordabilityCalculationRequest;
import com.geointelli.ai.property.service.dto.FavoritesCardDTO;
import com.geointelli.ai.property.service.dto.UserDashboardDTO;
import com.geointelli.ai.property.service.service.UserDashboardService;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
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
        return new UserDashboardDTO(UserDashboardDTO.SCOPE_CURRENT_USER, Instant.parse("2026-12-18T10:00:00Z"),
                UserDashboardDTO.STATUS_PARTIAL, List.of(UserDashboardDTO.CARD_TARGET_MARKET), 5, favorites,
                null, null, null, null, null, null);
    }

    private static MockHttpServletRequestBuilder as(String token) {
        return get(URL).header("Authorization", "Bearer " + token);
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
                .andExpect(jsonPath("$.targetMarket").isEmpty());
        verify(userDashboardService).getDashboard(eq(5), eq(null), any());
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

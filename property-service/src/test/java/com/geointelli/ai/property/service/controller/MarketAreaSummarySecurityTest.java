package com.geointelli.ai.property.service.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;

import com.geointelli.ai.property.service.config.AuthoritiesConverter;
import com.geointelli.ai.property.service.config.SecurityConfig;
import com.geointelli.ai.property.service.dto.MarketAreaSummaryDTO;
import com.geointelli.ai.property.service.entity.MarketGeographyLevel;
import com.geointelli.ai.property.service.service.MarketAreaSummaryService;

/**
 * Runs the real security filter chain (SecurityConfig + AuthoritiesConverter) in front of the area summary endpoint
 * (SCRUM-217): any valid token can read it, without one the answer is 401. The JwtDecoder is mocked.
 */
@WebMvcTest(MarketAreaSummaryController.class)
@Import({SecurityConfig.class, AuthoritiesConverter.class})
class MarketAreaSummarySecurityTest {
    private static final String URL = "/api/market-statistics/area-summary";

    @Autowired
    MockMvc mockMvc;

    @MockBean
    MarketAreaSummaryService service;

    @MockBean
    JwtDecoder jwtDecoder;

    private static Jwt jwt(String token) {
        return Jwt.withTokenValue(token)
                .header("alg", "RS256")
                .subject("user-" + token)
                .claim("realm_access", Map.of("roles", List.of("default-roles-geozentra")))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
    }

    @BeforeEach
    void setUp() {
        when(jwtDecoder.decode("user-token")).thenReturn(jwt("user-token"));
        when(jwtDecoder.decode("bad-token")).thenThrow(new BadJwtException("invalid signature"));
        MarketAreaSummaryDTO summary = new MarketAreaSummaryDTO();
        summary.setGeographyLevel(MarketGeographyLevel.ZIP);
        summary.setGeographyCode("33139");
        when(service.getAreaSummary(any(), anyString(), any(), any())).thenReturn(summary);
    }

    @Test
    @DisplayName("When reading with an invalid token, then 401 without calling the service; as a guest, then 200")
    void whenWithoutValidToken_thenReturn401() throws Exception {
        mockMvc.perform(get(URL).param("level", "ZIP").param("code", "33139")
                .header("Authorization", "Bearer bad-token"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(service);

        // SCRUM-212: no token at all is a guest
        mockMvc.perform(get(URL).param("level", "ZIP").param("code", "33139")).andExpect(status().isOk());
    }

    @Test
    @DisplayName("When reading with any valid token, then 200 with the summary, sources passed through")
    void whenWithToken_thenReturn200() throws Exception {
        mockMvc.perform(get(URL).param("level", "ZIP").param("code", "33139").param("source", "REALTOR_COM_RESEARCH")
                .param("rentSource", "ZILLOW_ZORI").header("Authorization", "Bearer user-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.geographyLevel").value("ZIP"))
                .andExpect(jsonPath("$.geographyCode").value("33139"));
        verify(service).getAreaSummary(MarketGeographyLevel.ZIP, "33139", "REALTOR_COM_RESEARCH", "ZILLOW_ZORI");
    }

    @Test
    @DisplayName("When the level is unknown or the code is missing, then 400 without calling the service")
    void whenInvalidParameters_thenReturn400() throws Exception {
        mockMvc.perform(get(URL).param("level", "CITY").param("code", "33139")
                .header("Authorization", "Bearer user-token"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(URL).param("level", "ZIP").header("Authorization", "Bearer user-token"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }
}

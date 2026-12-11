package com.geointelli.ai.property.service.controller;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
import org.springframework.web.server.ResponseStatusException;
import com.geointelli.ai.property.service.config.AuthoritiesConverter;
import com.geointelli.ai.property.service.config.CorsConfig;
import com.geointelli.ai.property.service.config.SecurityConfig;
import com.geointelli.ai.property.service.dto.CountyCrimeScoreDTO;
import com.geointelli.ai.property.service.dto.PropertyCrimeContextDTO;
import com.geointelli.ai.property.service.exception.PropertyNotFoundException;
import com.geointelli.ai.property.service.service.CountyCrimeScoreService;

/** Crime score endpoints (SCRUM-207) behind the real security filter chain: any valid token, 401 without one. */
@WebMvcTest(CountyCrimeScoreController.class)
@Import({SecurityConfig.class, AuthoritiesConverter.class, CorsConfig.class})
class CountyCrimeScoreControllerTest {
    private static final String STATE_URL = "/api/locations/counties/crime-scores";
    private static final String COUNTY_URL = "/api/locations/counties/{countyId}/crime-score";
    private static final String PROPERTY_URL = "/api/properties/id/{id}/location-intelligence/crime";

    private static final CountyCrimeScoreDTO MIAMI_DADE = new CountyCrimeScoreDTO(10L, "Miami-Dade", "FL", "COUNTY",
            "AVAILABLE", new BigDecimal("89.55"), null, new BigDecimal("2859.58"),
            "Index crimes per 100,000 residents", "FDLE", "https://example.org/crime", 2020,
            LocalDate.of(2026, 11, 30), "fdle-rate-percentile-v1", CountyCrimeScoreDTO.NOTE_COUNTY_LEVEL);
    private static final CountyCrimeScoreDTO NO_DATA = new CountyCrimeScoreDTO(11L, "Liberty", "FL", "COUNTY",
            "NO_DATA", null, null, null, null, null, null, null, null, null, CountyCrimeScoreDTO.NOTE_NO_DATA);

    @Autowired MockMvc mockMvc;
    @MockBean CountyCrimeScoreService service;
    @MockBean JwtDecoder jwtDecoder;

    @BeforeEach
    void setUp() {
        when(jwtDecoder.decode("user-token")).thenReturn(Jwt.withTokenValue("user-token").header("alg", "RS256")
                .subject("user").claim("realm_access", Map.of("roles", List.of("default-roles-geozentra")))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300)).build());
        when(jwtDecoder.decode("bad-token")).thenThrow(new BadJwtException("invalid signature"));
    }

    private ResultActions read(String url, Object... variables) throws Exception {
        return mockMvc.perform(get(url, variables).header("Authorization", "Bearer user-token"));
    }

    @Test
    @DisplayName("When listing a state, then 200 with every documented field and NO_DATA without values")
    void whenListingState_thenOk() throws Exception {
        when(service.getStateScores(1L)).thenReturn(List.of(NO_DATA, MIAMI_DADE));

        read(STATE_URL + "?stateId=1").andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].status").value("NO_DATA"))
                .andExpect(jsonPath("$[0].score").isEmpty())
                .andExpect(jsonPath("$[1].countyId").value(10))
                .andExpect(jsonPath("$[1].countyName").value("Miami-Dade"))
                .andExpect(jsonPath("$[1].stateCode").value("FL"))
                .andExpect(jsonPath("$[1].geographyLevel").value("COUNTY"))
                .andExpect(jsonPath("$[1].status").value("AVAILABLE"))
                .andExpect(jsonPath("$[1].score").value(89.55))
                .andExpect(jsonPath("$[1].ratingLabel").isEmpty())
                .andExpect(jsonPath("$[1].sourceValue").value(2859.58))
                .andExpect(jsonPath("$[1].sourceScale").value("Index crimes per 100,000 residents"))
                .andExpect(jsonPath("$[1].sourceName").value("FDLE"))
                .andExpect(jsonPath("$[1].sourceUrl").value("https://example.org/crime"))
                .andExpect(jsonPath("$[1].dataYear").value(2020))
                .andExpect(jsonPath("$[1].collectedOn").value("2026-11-30"))
                .andExpect(jsonPath("$[1].methodVersion").value("fdle-rate-percentile-v1"))
                .andExpect(jsonPath("$[1].note").value(CountyCrimeScoreDTO.NOTE_COUNTY_LEVEL));
    }

    @Test
    @DisplayName("When the state is missing, malformed or not positive, then 400; unknown, then 404")
    void whenStateInvalid_thenError() throws Exception {
        when(service.getStateScores(0L)).thenThrow(new IllegalArgumentException("stateId must be a positive number"));
        when(service.getStateScores(99L))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "State not found"));

        read(STATE_URL).andExpect(status().isBadRequest());
        read(STATE_URL + "?stateId=abc").andExpect(status().isBadRequest());
        read(STATE_URL + "?stateId=0").andExpect(status().isBadRequest());
        read(STATE_URL + "?stateId=99").andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("When reading a county, then 200 with its score, or NO_DATA")
    void whenReadingCounty_thenOk() throws Exception {
        when(service.getCountyScore(10L)).thenReturn(MIAMI_DADE);
        when(service.getCountyScore(11L)).thenReturn(NO_DATA);

        read(COUNTY_URL, 10).andExpect(status().isOk()).andExpect(jsonPath("$.score").value(89.55));
        read(COUNTY_URL, 11).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NO_DATA"))
                .andExpect(jsonPath("$.score").isEmpty())
                .andExpect(jsonPath("$.note").value(CountyCrimeScoreDTO.NOTE_NO_DATA));
    }

    @Test
    @DisplayName("When the county is malformed, then 400; unknown, then 404")
    void whenCountyInvalid_thenError() throws Exception {
        when(service.getCountyScore(99L))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "County not found"));

        read(COUNTY_URL, "abc").andExpect(status().isBadRequest());
        read(COUNTY_URL, 99).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("When reading a property, then 200 with its county's score, source and date, marked as county level")
    void whenReadingProperty_thenOk() throws Exception {
        when(service.getPropertyCrime(100L)).thenReturn(PropertyCrimeContextDTO.of(100L, MIAMI_DADE));
        when(service.getPropertyCrime(102L)).thenReturn(PropertyCrimeContextDTO.noCounty(102L));

        read(PROPERTY_URL, 100).andExpect(status().isOk())
                .andExpect(jsonPath("$.propertyId").value(100))
                .andExpect(jsonPath("$.status").value("AVAILABLE"))
                .andExpect(jsonPath("$.geographyLevel").value("COUNTY"))
                .andExpect(jsonPath("$.county.score").value(89.55))
                .andExpect(jsonPath("$.county.sourceName").value("FDLE"))
                .andExpect(jsonPath("$.county.dataYear").value(2020))
                .andExpect(jsonPath("$.note").value(CountyCrimeScoreDTO.NOTE_COUNTY_LEVEL));
        read(PROPERTY_URL, 102).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NO_DATA"))
                .andExpect(jsonPath("$.county").isEmpty());
    }

    @Test
    @DisplayName("When the property is malformed, then 400; unknown, then 404")
    void whenPropertyInvalid_thenError() throws Exception {
        when(service.getPropertyCrime(999L)).thenThrow(new PropertyNotFoundException("No property found with id: 999"));

        read(PROPERTY_URL, "abc").andExpect(status().isBadRequest());
        read(PROPERTY_URL, 999).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("When the token is invalid, then 401 without calling the service; without a token (a guest), then 200")
    void whenNoValidToken_thenUnauthorized() throws Exception {
        for (String url : List.of(STATE_URL + "?stateId=1", "/api/locations/counties/10/crime-score",
                "/api/properties/id/100/location-intelligence/crime")) {
            mockMvc.perform(get(url).header("Authorization", "Bearer bad-token")).andExpect(status().isUnauthorized());
        }
        verifyNoInteractions(service);

        // SCRUM-212: the crime scores are guest reads
        when(service.getCountyScore(10L)).thenReturn(MIAMI_DADE);
        mockMvc.perform(get("/api/locations/counties/10/crime-score")).andExpect(status().isOk())
                .andExpect(jsonPath("$.score").value(89.55));
    }
}

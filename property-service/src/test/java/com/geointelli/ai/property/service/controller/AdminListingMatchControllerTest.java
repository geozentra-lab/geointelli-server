package com.geointelli.ai.property.service.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.server.ResponseStatusException;

import com.geointelli.ai.property.service.config.AuthoritiesConverter;
import com.geointelli.ai.property.service.config.CorsConfig;
import com.geointelli.ai.property.service.config.SecurityConfig;
import com.geointelli.ai.property.service.dto.ListingMatchCoverageDTO;
import com.geointelli.ai.property.service.dto.ListingMatchPageDTO;
import com.geointelli.ai.property.service.dto.ListingMatchRunResultDTO;
import com.geointelli.ai.property.service.exception.ListingSourceNotFoundException;
import com.geointelli.ai.property.service.service.ListingMatchingService;

/**
 * Runs the real security filter chain (SecurityConfig + AuthoritiesConverter) and the GlobalExceptionHandler in front
 * of the listing matching endpoints (SCRUM-120): admin realm role only, parameters passed through, and the 400, 404
 * and 409 of the service. The JwtDecoder is mocked: each test token decodes to a JWT with chosen realm roles.
 */
@WebMvcTest(AdminListingMatchController.class)
@Import({SecurityConfig.class, AuthoritiesConverter.class, CorsConfig.class})
class AdminListingMatchControllerTest {
    private static final String RUN_URL = "/api/admin/listings/matching/run";
    private static final String MATCHES_URL = "/api/admin/listings/matches";
    private static final String COVERAGE_URL = "/api/admin/listings/match-coverage";

    @Autowired
    MockMvc mockMvc;

    @MockBean
    ListingMatchingService service;

    @MockBean
    JwtDecoder jwtDecoder;

    private static Jwt jwt(String token, List<String> roles) {
        return Jwt.withTokenValue(token)
                .header("alg", "RS256")
                .subject("user-" + token)
                .claim("realm_access", Map.of("roles", roles))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
    }

    private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Bearer admin-token");
    }

    @BeforeEach
    void setUp() {
        when(jwtDecoder.decode("admin-token"))
                .thenReturn(jwt("admin-token", List.of("default-roles-geozentra", "admin")));
        when(jwtDecoder.decode("user-token")).thenReturn(jwt("user-token", List.of("default-roles-geozentra")));
    }

    @Test
    @DisplayName("When not signed in, then 401; without the admin role, then 403; the service is never called")
    void whenNotAdmin_thenRefused() throws Exception {
        mockMvc.perform(post(RUN_URL)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(MATCHES_URL)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(COVERAGE_URL)).andExpect(status().isUnauthorized());
        mockMvc.perform(post(RUN_URL).header("Authorization", "Bearer user-token")).andExpect(status().isForbidden());
        mockMvc.perform(get(MATCHES_URL).header("Authorization", "Bearer user-token"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(COVERAGE_URL).header("Authorization", "Bearer user-token"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("When an admin runs the matching, then 200 with the counts, and every parameter reaches the service")
    void whenAdminRuns_thenOk() throws Exception {
        when(service.run("REALTOR_COM", "12086", false, true, 42L, 100)).thenReturn(new ListingMatchRunResultDTO(
                "REALTOR_COM", "12086", false, true, 42L, 141L, Instant.parse("2026-12-14T10:00:00Z"),
                Instant.parse("2026-12-14T10:00:04Z"), 100, 60, 10, 0, 30, 5, 5,
                List.of(new ListingMatchRunResultDTO.ReasonCount("SEVERAL_PROPERTIES", 30)), true));

        mockMvc.perform(admin(post(RUN_URL).param("sourceCode", "REALTOR_COM").param("countyFips", "12086")
                        .param("recheckMatched", "false").param("recheckUnmatched", "true")
                        .param("afterListingId", "42").param("maxListings", "100")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.checked").value(100))
                .andExpect(jsonPath("$.recheckUnmatched").value(true))
                .andExpect(jsonPath("$.afterListingId").value(42))
                .andExpect(jsonPath("$.lastListingId").value(141))
                .andExpect(jsonPath("$.startedAt").value("2026-12-14T10:00:00Z"))
                .andExpect(jsonPath("$.reasonCounts[0].reason").value("SEVERAL_PROPERTIES"))
                .andExpect(jsonPath("$.more").value(true));

        mockMvc.perform(admin(post(RUN_URL))).andExpect(status().isOk());
        verify(service).run(null, null, null, null, null, null);
    }

    @Test
    @DisplayName("When an admin reads the outcomes and the coverage, then 200 and the parameters reach the service")
    void whenAdminReads_thenOk() throws Exception {
        when(service.findMatches("ambiguous", "TOWN_CONFLICT", "REALTOR_COM", "09110", 501L, 1, 20))
                .thenReturn(new ListingMatchPageDTO(List.of(), 1, 20, 0, 0));
        when(service.coverage("REALTOR_COM", "09110")).thenReturn(new ListingMatchCoverageDTO("REALTOR_COM", "09110",
                0, 0, 0, 0, 0, 0, 0, null, List.of(), List.of(), List.of(), List.of()));

        mockMvc.perform(admin(get(MATCHES_URL).param("status", "ambiguous").param("reason", "TOWN_CONFLICT")
                        .param("sourceCode", "REALTOR_COM").param("countyFips", "09110").param("propertyId", "501")
                        .param("page", "1").param("size", "20")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.totalElements").value(0));
        mockMvc.perform(admin(get(COVERAGE_URL).param("sourceCode", "REALTOR_COM").param("countyFips", "09110")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.listings").value(0))
                .andExpect(jsonPath("$.byCounty").isEmpty());
    }

    @Test
    @DisplayName("When a parameter is invalid, then 400 with the service's message; a value that is not a number 400")
    void whenInvalid_thenBadRequest() throws Exception {
        when(service.run(null, null, null, null, -1L, null))
                .thenThrow(new IllegalArgumentException("afterListingId must be 0 or more"));
        when(service.findMatches("DONE", null, null, null, null, null, null))
                .thenThrow(new IllegalArgumentException("status must be one of [MATCHED, CONFLICT]"));
        when(service.coverage(null, "abcde"))
                .thenThrow(new IllegalArgumentException("countyFips must be 5 digits, for example 12086 or 09110"));

        mockMvc.perform(admin(post(RUN_URL).param("afterListingId", "-1")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("afterListingId must be 0 or more"));
        mockMvc.perform(admin(get(MATCHES_URL).param("status", "DONE"))).andExpect(status().isBadRequest());
        mockMvc.perform(admin(get(COVERAGE_URL).param("countyFips", "abcde"))).andExpect(status().isBadRequest());
        mockMvc.perform(admin(post(RUN_URL).param("maxListings", "abc"))).andExpect(status().isBadRequest());
        mockMvc.perform(admin(post(RUN_URL).param("afterListingId", "abc"))).andExpect(status().isBadRequest());
        mockMvc.perform(admin(get(MATCHES_URL).param("propertyId", "abc"))).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("When the source is unknown, then 404 on each endpoint")
    void whenUnknownSource_thenNotFound() throws Exception {
        when(service.run("NOPE", null, null, null, null, null)).thenThrow(new ListingSourceNotFoundException("NOPE"));
        when(service.findMatches(null, null, "NOPE", null, null, null, null))
                .thenThrow(new ListingSourceNotFoundException("NOPE"));
        when(service.coverage("NOPE", null)).thenThrow(new ListingSourceNotFoundException("NOPE"));

        mockMvc.perform(admin(post(RUN_URL).param("sourceCode", "NOPE"))).andExpect(status().isNotFound());
        mockMvc.perform(admin(get(MATCHES_URL).param("sourceCode", "NOPE"))).andExpect(status().isNotFound());
        mockMvc.perform(admin(get(COVERAGE_URL).param("sourceCode", "NOPE"))).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("When a migration is missing or a run is going on, then 409 with the reason")
    void whenConflict_thenConflict() throws Exception {
        when(service.run(null, null, null, null, null, null)).thenThrow(new ResponseStatusException(
                HttpStatus.CONFLICT, "A matching run is already going on; try again when it ends"));
        when(service.findMatches(any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT,
                        "Apply migration V70 (listing_property_matches) first"));
        when(service.coverage(any(), any())).thenThrow(
                new ResponseStatusException(HttpStatus.CONFLICT, "Apply migration V68 (county_subdivisions) first"));

        mockMvc.perform(admin(post(RUN_URL))).andExpect(status().isConflict());
        mockMvc.perform(admin(get(MATCHES_URL))).andExpect(status().isConflict());
        mockMvc.perform(admin(get(COVERAGE_URL))).andExpect(status().isConflict());
    }
}

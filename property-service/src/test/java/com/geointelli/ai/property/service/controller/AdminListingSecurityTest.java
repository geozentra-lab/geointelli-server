package com.geointelli.ai.property.service.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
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
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import com.geointelli.ai.property.service.config.AuthoritiesConverter;
import com.geointelli.ai.property.service.config.CorsConfig;
import com.geointelli.ai.property.service.config.SecurityConfig;
import com.geointelli.ai.property.service.dto.ListingImportRequest;
import com.geointelli.ai.property.service.dto.ListingImportResultDTO;
import com.geointelli.ai.property.service.exception.ListingSourceNotFoundException;
import com.geointelli.ai.property.service.service.ListingImportService;

/**
 * Runs the real security filter chain (SecurityConfig + AuthoritiesConverter) and the GlobalExceptionHandler in front
 * of the listing import endpoints (SCRUM-119): admin realm role only. The JwtDecoder is mocked: each test token
 * decodes to a JWT with chosen realm roles.
 */
@WebMvcTest(AdminListingController.class)
@Import({SecurityConfig.class, AuthoritiesConverter.class, CorsConfig.class})
class AdminListingSecurityTest {
    private static final String IMPORT_URL = "/api/admin/listings/import";
    private static final String READ_URL = "/api/admin/listings";
    private static final String BODY = """
            {"sourceCode":"REALTOR_COM","fileName":"f.json","collectedAt":"2026-11-20T08:00:00Z",
             "records":[{"property_id":"1","status":"for_sale"}]}""";

    @Autowired
    MockMvc mockMvc;

    @MockBean
    ListingImportService service;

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

    @BeforeEach
    void setUp() {
        when(jwtDecoder.decode("admin-token")).thenReturn(jwt("admin-token", List.of("default-roles-geozentra", "admin")));
        when(jwtDecoder.decode("user-token")).thenReturn(jwt("user-token", List.of("default-roles-geozentra")));
        when(service.importListings(any(), any())).thenReturn(new ListingImportResultDTO(7L, "REALTOR_COM", "f.json",
                Instant.parse("2026-11-20T08:00:00Z"), Instant.parse("2026-12-03T10:00:00Z"), "user-admin-token",
                1, 1, 0, 0, 0, 0, List.of(), List.of(), false));
        when(service.find(any(), any(), any(), any())).thenReturn(List.of());
    }

    @Test
    @DisplayName("When not signed in, then 401; without the admin role, then 403; the service is never called")
    void whenNotAdmin_thenRefused() throws Exception {
        mockMvc.perform(post(IMPORT_URL).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get(READ_URL).param("zipCode", "33136")).andExpect(status().isUnauthorized());
        mockMvc.perform(post(IMPORT_URL).contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header("Authorization", "Bearer user-token"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(READ_URL).param("zipCode", "33136").header("Authorization", "Bearer user-token"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("When an admin imports, then 200 with the counts, and the caller is recorded as importedBy")
    void whenAdminImports_thenOk() throws Exception {
        mockMvc.perform(post(IMPORT_URL).contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importId").value(7))
                .andExpect(jsonPath("$.created").value(1))
                .andExpect(jsonPath("$.collectedAt").value("2026-11-20T08:00:00Z"));
        verify(service).importListings(any(ListingImportRequest.class), eq("user-admin-token"));
    }

    @Test
    @DisplayName("When an admin reads, then 200 and the parameters reach the service, REALTOR_COM by default")
    void whenAdminReads_thenOk() throws Exception {
        mockMvc.perform(get(READ_URL).param("zipCode", "33136").param("limit", "10")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());
        verify(service).find("REALTOR_COM", null, "33136", 10);
    }

    @Test
    @DisplayName("When the service refuses, then 400, 404 and 409; a body that is not JSON is 400")
    void whenServiceRefuses_thenErrorStatus() throws Exception {
        when(service.find("REALTOR_COM", null, null, null))
                .thenThrow(new IllegalArgumentException("Give sourcePropertyId or zipCode"));
        when(service.find("ZILLOW", null, "33136", null)).thenThrow(new ListingSourceNotFoundException("ZILLOW"));
        when(service.find("REALTOR_COM", "1", null, null)).thenThrow(new ResponseStatusException(HttpStatus.CONFLICT,
                "The table listings is missing: apply migration V63 first"));

        mockMvc.perform(get(READ_URL).header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Give sourcePropertyId or zipCode"));
        mockMvc.perform(get(READ_URL).param("sourceCode", "ZILLOW").param("zipCode", "33136")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(READ_URL).param("sourcePropertyId", "1").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isConflict());
        mockMvc.perform(get(READ_URL).param("zipCode", "33136").param("limit", "abc")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post(IMPORT_URL).contentType(MediaType.APPLICATION_JSON).content("{\"sourceCode\": ")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());
    }
}

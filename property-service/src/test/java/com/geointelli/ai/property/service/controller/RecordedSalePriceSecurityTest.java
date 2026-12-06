package com.geointelli.ai.property.service.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;

import com.geointelli.ai.property.service.config.AuthoritiesConverter;
import com.geointelli.ai.property.service.config.SecurityConfig;
import com.geointelli.ai.property.service.dto.ImportJobDTO;
import com.geointelli.ai.property.service.service.IngestionLaunchService;
import com.geointelli.ai.property.service.service.impl.RecordedSaleRules;

/** The recorded sale prices trigger (SCRUM-220) needs the admin realm role, behind the real security filter chain. */
@WebMvcTest(RecordedSalePriceController.class)
@Import({SecurityConfig.class, AuthoritiesConverter.class})
class RecordedSalePriceSecurityTest {

    private static final String REFRESH = "/api/admin/market-evidence/recorded-sales/refresh";
    private static final String JOB_ID = "8a9f1b2c-3d4e-4f50-9a6b-7c8d9e0f1a2b";

    @Autowired
    MockMvc mockMvc;

    @MockBean
    IngestionLaunchService launchService;

    @MockBean
    JwtDecoder jwtDecoder;

    private static Jwt jwt(String token, List<String> roles) {
        return Jwt.withTokenValue(token).header("alg", "RS256").subject("user-" + token)
                .claim("realm_access", Map.of("roles", roles))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300)).build();
    }

    @BeforeEach
    void setUp() {
        when(jwtDecoder.decode("admin-token")).thenReturn(jwt("admin-token", List.of("default-roles-geozentra", "admin")));
        when(jwtDecoder.decode("user-token")).thenReturn(jwt("user-token", List.of("default-roles-geozentra")));
        ImportJobDTO queued = new ImportJobDTO();
        queued.setId(JOB_ID);
        when(launchService.startRecordedSalePrices(any(), any(), any())).thenReturn(queued);
    }

    @Test
    @DisplayName("Without a token, then 401; without the admin role, then 403; no job either way")
    void needsAdmin() throws Exception {
        mockMvc.perform(post(REFRESH).param("from", "2025-01")).andExpect(status().isUnauthorized());
        mockMvc.perform(post(REFRESH).param("from", "2025-01").header("Authorization", "Bearer user-token"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(launchService);
    }

    @Test
    @DisplayName("When an admin gives the months, then 202 with the job and its Location")
    void adminRefreshesMonths() throws Exception {
        mockMvc.perform(post(REFRESH).param("from", "2025-01").param("to", "2025-06")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Location", "/api/ingestion/jobs/" + JOB_ID))
                .andExpect(jsonPath("$.id").value(JOB_ID));
        verify(launchService).startRecordedSalePrices(YearMonth.of(2025, 1), YearMonth.of(2025, 6), "user-admin-token");
    }

    @Test
    @DisplayName("Without months, the backfill runs from 2015-01 to the current month")
    void defaultsToBackfill() throws Exception {
        mockMvc.perform(post(REFRESH).header("Authorization", "Bearer admin-token")).andExpect(status().isAccepted());
        verify(launchService).startRecordedSalePrices(YearMonth.of(2015, 1), YearMonth.now(RecordedSaleRules.ZONE),
                "user-admin-token");
    }

    @Test
    @DisplayName("A month that is not yyyy-MM is a 400")
    void badMonth() throws Exception {
        mockMvc.perform(post(REFRESH).param("from", "2025-1-01").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(launchService);
    }
}

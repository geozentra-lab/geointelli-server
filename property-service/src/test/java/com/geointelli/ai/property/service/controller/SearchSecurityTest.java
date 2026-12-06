package com.geointelli.ai.property.service.controller;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;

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
import com.geointelli.ai.property.service.service.SearchSuggestionService;

/**
 * Runs the real security filter chain (SecurityConfig + AuthoritiesConverter) in front of the unified map search of
 * SCRUM-219: any valid token may use it, none is refused. The JwtDecoder is mocked.
 */
@WebMvcTest(SearchController.class)
@Import({SecurityConfig.class, AuthoritiesConverter.class})
class SearchSecurityTest {

    @Autowired
    MockMvc mockMvc;

    @MockBean
    SearchSuggestionService service;

    @MockBean
    JwtDecoder jwtDecoder;

    private static Jwt jwt(String token) {
        return Jwt.withTokenValue(token).header("alg", "RS256").subject("user-" + token)
                .claim("realm_access", Map.of("roles", List.of("default-roles-geozentra")))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300)).build();
    }

    @Test
    @DisplayName("401 with an invalid token, without calling the service; 200 for a guest without a token (SCRUM-212)")
    void withoutValidToken() throws Exception {
        when(jwtDecoder.decode("bad-token")).thenThrow(new BadJwtException("invalid signature"));

        mockMvc.perform(get("/api/search/suggest").param("q", "mia").header("Authorization", "Bearer bad-token"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(service);

        when(service.suggest("mia")).thenReturn(SearchControllerTest.suggestions());
        mockMvc.perform(get("/api/search/suggest").param("q", "mia")).andExpect(status().isOk());
    }

    @Test
    @DisplayName("200 for any signed-in account, without a special role")
    void withToken() throws Exception {
        when(jwtDecoder.decode("user-token")).thenReturn(jwt("user-token"));
        when(service.suggest("mia")).thenReturn(SearchControllerTest.suggestions());

        mockMvc.perform(get("/api/search/suggest").param("q", "mia").header("Authorization", "Bearer user-token"))
                .andExpect(status().isOk());
    }
}

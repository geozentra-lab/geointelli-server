package com.geointelli.ai.property.service.controller;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.geointelli.ai.property.service.config.AuthoritiesConverter;
import com.geointelli.ai.property.service.config.CorsConfig;
import com.geointelli.ai.property.service.config.SecurityConfig;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;

/**
 * Real filter chain and JWT conversion; the probe isolates route policy from
 * business validation.
 */
@WebMvcTest(SecurityPolicyTest.Probe.class)
@Import({ SecurityConfig.class, AuthoritiesConverter.class, CorsConfig.class, SecurityPolicyTest.Probe.class })
class SecurityPolicyTest {
    @Autowired
    private MockMvc mvc;
    @MockBean
    private JwtDecoder decoder;

    @BeforeEach
    void tokens() {
        for (String role : List.of("user", "investor", "realtor", "lender", "admin")) {
            when(decoder.decode(role)).thenReturn(token(role, Map.of("realm_access", Map.of("roles", List.of(role)))));
        }
        when(decoder.decode("persona-only")).thenReturn(token("persona-only", Map.of("persona", "REALTOR",
                "resource_access", Map.of("client", Map.of("roles", List.of("admin", "realtor"))))));
        when(decoder.decode("malformed"))
                .thenReturn(token("malformed", Map.of("realm_access", Map.of("roles", "admin"))));
        when(decoder.decode("invalid")).thenThrow(new BadJwtException("Invalid token"));
        when(decoder.decode("expired")).thenThrow(new JwtValidationException("Jwt expired",
                List.of(new OAuth2Error("invalid_token", "Jwt expired", null))));
        when(decoder.decode("no-subject")).thenReturn(Jwt.withTokenValue("no-subject")
                .header("alg", "RS256").claim("realm_access", Map.of("roles", List.of("admin"))).build());
    }

    private Jwt token(String value, Map<String, Object> claims) {
        return Jwt.withTokenValue(value).header("alg", "RS256").subject("subject-" + value)
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300))
                .claims(existing -> existing.putAll(claims)).build();
    }

    @ParameterizedTest
    @ValueSource(strings = { "user", "investor", "realtor", "lender", "admin", "persona-only" })
    void everyAuthenticatedAccountKeepsBaselineFeatures(String token) throws Exception {
        mvc.perform(get("/api/properties/search").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mvc.perform(get("/api/users/me/entitlements").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mvc.perform(post("/api/calculations/mortgage").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mvc.perform(post("/api/properties/1/favorite").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mvc.perform(delete("/api/properties/1/favorite").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        // property reads added after SCRUM-94 branched: forecast, price divergence, risk section, market evidence
        for (String path : List.of("/api/properties/id/1/forecast", "/api/properties/id/1/price-divergence",
                "/api/properties/id/1/location-intelligence/risk", "/api/market-evidence",
                "/api/properties/id/1/listings")) {
            mvc.perform(get(path).header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        }
        // SCRUM-204: any account may request a role and follow its own requests
        mvc.perform(post("/api/users/me/role-requests").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mvc.perform(get("/api/users/me/role-requests").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mvc.perform(post("/api/users/me/role-requests/7/cancel").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mvc.perform(post("/api/users/me/onboarding/complete").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    @ParameterizedTest
    @CsvSource({ "GET,/api/clients,realtor", "POST,/api/clients,realtor", "GET,/api/tasks/7/activities,realtor",
            "GET,/api/dashboards/realtor/clients-leads,realtor",
            "GET,/api/dashboards/realtor/market-context,realtor", "GET,/api/lender/applications,lender",
            "POST,/api/lender/organizations,lender", "GET,/api/dashboards/lender/mortgage-context,lender",
            "GET,/api/portfolios,investor", "PATCH,/api/scenarios/7,investor", "GET,/api/opportunities,investor",
            "GET,/api/properties/id/7/opportunity-score,investor", "POST,/api/calculations/investment,investor",
            "GET,/api/dashboards/investor,investor", "GET,/api/dashboards/investor/opportunities,investor",
            "GET,/api/dashboards/investor/income-expenses-returns,investor", "POST,/api/scenarios/7/calculate,investor",
            "GET,/api/dashboards/lender/application-pipeline,lender",
            "GET,/api/lender/organizations/7/members/lookup?email=a@b.co,lender" })
    void professionalFeatureRequiresItsOwnRoleOrAdmin(String method, String path, String role) throws Exception {
        mvc.perform(request(HttpMethod.valueOf(method), path)).andExpect(status().isUnauthorized());
        mvc.perform(request(HttpMethod.valueOf(method), path).header("Authorization", "Bearer user"))
                .andExpect(status().isForbidden());
        mvc.perform(request(HttpMethod.valueOf(method), path).header("Authorization", "Bearer " + role))
                .andExpect(status().isOk());
        mvc.perform(request(HttpMethod.valueOf(method), path).header("Authorization", "Bearer admin"))
                .andExpect(status().isOk());
        String other = role.equals("realtor") ? "lender" : "realtor";
        mvc.perform(request(HttpMethod.valueOf(method), path).header("Authorization", "Bearer " + other))
                .andExpect(status().isForbidden());
    }

    @ParameterizedTest
    @CsvSource({ "POST,/api/ingestion/run", "GET,/api/ingestion/jobs/1", "POST,/api/images/import/csv",
            "POST,/api/properties/images/backfill", "GET,/api/properties/images/backfill/jobs/1",
            "POST,/api/property-school-analysis/calculate-all",
            "POST,/api/property-school-analysis/7/calculate-property-score",
            "POST,/api/property-transportation-analysis/calculate-all",
            "POST,/api/property-transportation-analysis/7/calculate-property-score",
            "GET,/api/admin/valuation-refresh-requests", "POST,/api/admin/opportunity-scores/refresh",
            "POST,/api/admin/amenity-index/refresh", "GET,/api/admin/amenity-index/status",
            "POST,/api/property-school-analysis/assign", "GET,/api/admin/coverage-health",
            "PATCH,/api/admin/data-quality/issues/DQ-1", "POST,/api/admin/market-evidence/import",
            "GET,/api/admin/realtor-license-verifications", "POST,/api/admin/realtor-license-verifications/7/approve",
            "GET,/api/admin/role-requests", "POST,/api/admin/role-requests/7/approve",
            "POST,/api/admin/role-requests/7/reject", "GET,/api/admin/users/7/role-grants",
            "GET,/api/admin/users/7/roles",
            "POST,/api/admin/users/7/roles/lender/revoke", "POST,/api/admin/role-grants/realtor-license-expiry",
            "GET,/api/admin/users?email=a@b.co", "GET,/api/admin/users/search?q=da" })
    void operationsRequireAdminIncludingLegacyRoutes(String method, String path) throws Exception {
        mvc.perform(request(HttpMethod.valueOf(method), path)).andExpect(status().isUnauthorized());
        for (String role : List.of("user", "investor", "realtor", "lender")) {
            mvc.perform(request(HttpMethod.valueOf(method), path).header("Authorization", "Bearer " + role))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(request(HttpMethod.valueOf(method), path).header("Authorization", "Bearer admin"))
                .andExpect(status().isOk());
    }

    /** A realtor's own service ZIPs and suggestions; admins and the other roles have none. */
    @ParameterizedTest
    @CsvSource({ "GET,/api/realtors/me/service-zips", "PUT,/api/realtors/me/service-zips",
        "GET,/api/realtors/me/service-zips/suggestions" })
    void serviceZipsAreForTheRealtorRoleOnly(String method, String path) throws Exception {
        mvc.perform(request(HttpMethod.valueOf(method), path)).andExpect(status().isUnauthorized());
        mvc.perform(request(HttpMethod.valueOf(method), path).header("Authorization", "Bearer realtor"))
                .andExpect(status().isOk());
        for (String token : List.of("user", "investor", "lender", "admin", "persona-only", "malformed")) {
            mvc.perform(request(HttpMethod.valueOf(method), path).header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void personaClientRolesAndMalformedClaimsCannotGrantPrivileges() throws Exception {
        for (String token : List.of("persona-only", "malformed")) {
            mvc.perform(get("/api/admin/import-jobs").header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden());
            mvc.perform(get("/api/clients").header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void readOnlyBulkLookupsRemainBaselineAndUnknownWritesAreDenied() throws Exception {
        mvc.perform(post("/api/property-school-analysis/bulk").header("Authorization", "Bearer user"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/property-transportation-analysis/bulk").header("Authorization", "Bearer user"))
                .andExpect(status().isOk());
        // reads stored predictions only, like GET /api/predictions/bypropertyid
        mvc.perform(post("/api/predictions/bulk").header("Authorization", "Bearer user"))
                .andExpect(status().isOk());
        // SCRUM-212: a read-only lookup, so a guest may call it too
        mvc.perform(post("/api/predictions/bulk")).andExpect(status().isOk());
        mvc.perform(delete("/api/properties/id/7").header("Authorization", "Bearer admin"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/new-unclassified-feature").header("Authorization", "Bearer admin"))
                .andExpect(status().isForbidden());
    }

    @Test
    void baselineRejectsInvalidBearerTokens() throws Exception {
        mvc.perform(get("/api/properties/search").header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/import-jobs").header("Authorization", "Bearer no-subject"))
                .andExpect(status().isUnauthorized());
    }

    /**
     * SCRUM-212: every guest route answers without a token, still answers a signed-in account, and rejects an
     * invalid, expired or subject-less token: a supplied token is never skipped.
     */
    @ParameterizedTest
    @CsvSource({ "GET,/api/properties/search", "GET,/api/properties/30-1234-000-0010?countyId=1",
            "GET,/api/properties/id/7", "GET,/api/properties/id/7/children", "GET,/api/properties/id/7/extra-features",
            "GET,/api/properties/id/7/valuation", "GET,/api/properties/id/7/valuations",
            "GET,/api/properties/id/7/forecast", "GET,/api/properties/id/7/price-divergence",
            "GET,/api/properties/id/7/comparables", "GET,/api/properties/id/7/comparables/candidates",
            "GET,/api/properties/id/7/location-intelligence", "GET,/api/properties/id/7/location-intelligence/schools",
            "GET,/api/properties/id/7/location-intelligence/transport",
            "GET,/api/properties/id/7/location-intelligence/risk", "GET,/api/properties/id/7/location-intelligence/crime",
            "GET,/api/properties/7/favorite", "GET,/api/images/property/7", "GET,/api/predictions/bypropertyid",
            "GET,/api/addresses/search", "GET,/api/addresses/suggest", "GET,/api/parcels", "GET,/api/parcels/byfolio",
            "GET,/api/locations/states", "GET,/api/locations/states/boundaries", "GET,/api/locations/counties",
            "GET,/api/locations/counties/boundaries", "GET,/api/locations/counties/crime-scores?stateId=1",
            "GET,/api/locations/counties/1/crime-score", "GET,/api/map/layers", "GET,/api/map/layers/parcels/features",
            "GET,/api/map/heatmap?county=12086", "GET,/api/search/suggest?q=mia", "GET,/api/market-evidence",
            "GET,/api/market-statistics/area-summary", "GET,/api/market-statistics/inventory-demand",
            "GET,/api/economic-indicators", "GET,/api/economic-indicators/POPULATION/observations",
            "GET,/api/rent-evidence",
            "POST,/api/properties/compare", "POST,/api/calculations/mortgage", "POST,/api/calculations/affordability",
            "POST,/api/property-school-analysis/bulk", "POST,/api/property-transportation-analysis/bulk",
            "POST,/api/predictions/bulk" })
    void guestRoutesNeedNoTokenButRejectABadOne(String method, String path) throws Exception {
        HttpMethod verb = HttpMethod.valueOf(method);
        mvc.perform(request(verb, path)).andExpect(status().isOk());
        mvc.perform(request(verb, path).header("Authorization", "Bearer user")).andExpect(status().isOk());
        for (String bad : List.of("invalid", "expired", "no-subject")) {
            mvc.perform(request(verb, path).header("Authorization", "Bearer " + bad))
                    .andExpect(status().isUnauthorized());
        }
    }

    /**
     * SCRUM-212: personal routes, including the ones sharing a path shape with guest reads, still need a signed-in
     * account; any account may use them.
     */
    @ParameterizedTest
    @CsvSource({ "GET,/api/properties/favorites", "GET,/api/properties/external/30-1234-000-0010",
            "POST,/api/properties/7/favorite", "DELETE,/api/properties/7/favorite", "GET,/api/users/me",
            "PATCH,/api/users/me", "GET,/api/users/me/preferences", "PUT,/api/users/me/preferences",
            "GET,/api/users/me/entitlements", "POST,/api/users/me/onboarding/complete",
            "POST,/api/users/me/realtor-license", "GET,/api/users/me/role-requests",
            "GET,/api/saved-searches", "POST,/api/saved-searches", "GET,/api/saved-searches/7/results",
            "PATCH,/api/saved-searches/7", "DELETE,/api/saved-searches/7", "GET,/api/alerts", "POST,/api/alerts",
            "GET,/api/alerts/7/monitoring", "POST,/api/alerts/7/evaluate", "GET,/api/contact-requests/professionals",
            "POST,/api/contact-requests", "GET,/api/contact-requests/7", "GET,/api/recommendations",
            "GET,/api/dashboards/user",
            "GET,/api/dashboards/user/favorites", "GET,/api/dashboards/user/activity",
            "GET,/api/dashboards/user/affordability", "GET,/api/dashboards/user/alerts",
            "GET,/api/dashboards/user/saved-searches", "GET,/api/dashboards/user/target-market",
            "GET,/api/markets/COUNTY-12086/summary", "GET,/api/properties/id/7/listings" })
    void personalRoutesStillNeedLogin(String method, String path) throws Exception {
        HttpMethod verb = HttpMethod.valueOf(method);
        mvc.perform(request(verb, path)).andExpect(status().isUnauthorized());
        mvc.perform(request(verb, path).header("Authorization", "Bearer invalid")).andExpect(status().isUnauthorized());
        mvc.perform(request(verb, path).header("Authorization", "Bearer user")).andExpect(status().isOk());
    }

    /** SCRUM-136: only the summary is opened under /api/markets; any other path there stays denied. */
    @Test
    void onlyTheMarketSummaryIsOpenUnderMarkets() throws Exception {
        mvc.perform(request(HttpMethod.GET, "/api/markets/COUNTY-12086/trends")).andExpect(status().isUnauthorized());
        mvc.perform(request(HttpMethod.GET, "/api/markets/COUNTY-12086/trends").header("Authorization", "Bearer user"))
                .andExpect(status().isForbidden());
        mvc.perform(request(HttpMethod.POST, "/api/markets/COUNTY-12086/summary")
                .header("Authorization", "Bearer user")).andExpect(status().isForbidden());
    }

    /** SCRUM-212: a guest gets no write on a guest path and no unclassified route. */
    @ParameterizedTest
    @CsvSource({ "POST,/api/properties/search", "PATCH,/api/properties/id/7", "DELETE,/api/properties/id/7",
            "POST,/api/locations/states", "PUT,/api/market-evidence", "DELETE,/api/map/layers",
            "GET,/api/new-unclassified-feature" })
    void guestsGetNoWritesAndNoUnclassifiedRoutes(String method, String path) throws Exception {
        mvc.perform(request(HttpMethod.valueOf(method), path)).andExpect(status().isUnauthorized());
    }

    /** SCRUM-207: crime scores of a state's counties, of one county and of a property's county; guests too (SCRUM-212). */
    @ParameterizedTest
    @ValueSource(strings = { "/api/locations/counties/crime-scores?stateId=1", "/api/locations/counties/1/crime-score",
            "/api/properties/id/1/location-intelligence/crime" })
    void crimeScoresAreOpenToEveryAccountAndGuests(String path) throws Exception {
        for (String token : List.of("user", "investor", "realtor", "lender", "admin", "persona-only")) {
            mvc.perform(get(path).header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        }
        mvc.perform(get(path)).andExpect(status().isOk());
        mvc.perform(get(path).header("Authorization", "Bearer invalid")).andExpect(status().isUnauthorized());
    }

    @Test
    void browserPreflightUsesConfiguredOrigins() throws Exception {
        mvc.perform(options("/api/users/me").header("Origin", "http://localhost:4200")
                .header("Access-Control-Request-Method", "PATCH")
                .header("Access-Control-Request-Headers", "Authorization,Content-Type"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:4200"));
        mvc.perform(options("/api/users/me").header("Origin", "https://untrusted.example")
                .header("Access-Control-Request-Method", "PATCH")).andExpect(status().isForbidden());
    }

    @Test
    void documentationAndHealthRemainPublicButOtherActuatorRoutesDoNot() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/swagger-ui.html")).andExpect(status().isOk());
        mvc.perform(get("/actuator/env").header("Authorization", "Bearer admin")).andExpect(status().isForbidden());
    }

    @Test
    void internalErrorsAreNotReplacedByAuthorizationErrors() throws Exception {
        mvc.perform(get("/error").with(request -> {
            request.setDispatcherType(DispatcherType.ERROR);
            return request;
        })
                .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 422)).andExpect(status().isUnprocessableEntity());
        mvc.perform(get("/error").header("Authorization", "Bearer admin")).andExpect(status().isForbidden());
    }

    @RestController
    static class Probe {
        @RequestMapping("/**")
        public ResponseEntity<Void> respond() {
            return ResponseEntity.ok().build();
        }
    }
}

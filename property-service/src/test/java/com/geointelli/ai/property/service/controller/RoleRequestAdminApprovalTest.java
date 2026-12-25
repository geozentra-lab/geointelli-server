package com.geointelli.ai.property.service.controller;

import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import com.geointelli.ai.property.service.config.AuthoritiesConverter;
import com.geointelli.ai.property.service.config.CorsConfig;
import com.geointelli.ai.property.service.config.OnboardingProperties;
import com.geointelli.ai.property.service.config.SecurityConfig;
import com.geointelli.ai.property.service.entity.RoleGrantSource;
import com.geointelli.ai.property.service.entity.RoleRequest;
import com.geointelli.ai.property.service.entity.RoleRequestStatus;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.repository.RoleRequestRepository;
import com.geointelli.ai.property.service.repository.UserRepository;
import com.geointelli.ai.property.service.service.CurrentUserService;
import com.geointelli.ai.property.service.service.LenderOrganizationService;
import com.geointelli.ai.property.service.service.OnboardingService;
import com.geointelli.ai.property.service.service.RoleGrantService;
import com.geointelli.ai.property.service.service.impl.RoleRequestServiceImpl;

/**
 * The applicant's request and the admin queue through the real filter chain, both controllers and the real
 * RoleRequestServiceImpl, bound to {@code onboarding.self-service-roles=} (blank, as on a server whose variable is
 * cleared). The role_requests table is an in-memory map behind the mocked repository; Keycloak (RoleGrantService)
 * is mocked.
 */
@WebMvcTest(controllers = {UserRoleRequestController.class, AdminRoleRequestController.class},
    properties = "onboarding.self-service-roles=")
@Import({SecurityConfig.class, AuthoritiesConverter.class, CorsConfig.class, OnboardingProperties.class,
    RoleRequestServiceImpl.class})
class RoleRequestAdminApprovalTest {

    private static final String REQUESTS = "/api/users/me/role-requests";
    private static final String QUEUE = "/api/admin/role-requests";
    private static final String INVESTOR = "{\"role\":\"investor\"}";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private OnboardingProperties onboarding;
    @MockBean
    private JwtDecoder decoder;
    @MockBean
    private RoleRequestRepository requests;
    @MockBean
    private UserRepository users;
    @MockBean
    private CurrentUserService currentUser;
    @MockBean
    private RoleGrantService roleGrants;
    @MockBean
    private OnboardingService accountRoles;
    @MockBean
    private LenderOrganizationService lenderOrganizations;

    /** role_requests, newest first. */
    private final Map<Long, RoleRequest> table = new TreeMap<>(Comparator.reverseOrder());
    private User applicant;

    @BeforeEach
    void setUp() {
        applicant = new User();
        applicant.setId(7L);
        applicant.setKeycloakUserId("kc-applicant");
        applicant.setEmail("applicant@test.invalid");
        when(currentUser.getCurrentUserEntity()).thenReturn(applicant);
        when(users.findAllById(any())).thenReturn(List.of(applicant));

        when(requests.saveAndFlush(any())).thenAnswer(invocation -> {
            RoleRequest row = invocation.getArgument(0);
            if (row.getId() == null) {
                row.setId(table.size() + 1L);
                row.setCreatedAt(Instant.parse("2026-12-20T10:00:00Z"));
            }
            table.put(row.getId(), row);
            return row;
        });
        when(requests.findAllByOrderByIdDesc(any())).thenAnswer(invocation ->
            page(new ArrayList<>(table.values()), invocation.getArgument(0)));
        when(requests.findByStatusOrderByIdDesc(any(), any())).thenAnswer(invocation -> {
            RoleRequestStatus status = invocation.getArgument(0);
            return page(table.values().stream().filter(row -> row.getStatus() == status).toList(),
                invocation.getArgument(1));
        });

        token("admin", null, "admin");
        token("unverified", false);
        token("no-claim", null);
        token("verified", true);
    }

    @AfterEach
    void restoreDefault() {
        // the context is shared between the tests: back to the blank setting it was started with
        onboarding.setSelfServiceRoles(new ArrayList<>());
        onboarding.validate();
    }

    private static PageImpl<RoleRequest> page(List<RoleRequest> rows, Pageable pageable) {
        return new PageImpl<>(rows, pageable, rows.size());
    }

    /** {@code emailVerified} null leaves the email_verified claim out. */
    private void token(String value, Boolean emailVerified, String... roles) {
        Map<String, Object> claims = new HashMap<>(Map.of("realm_access", Map.of("roles", List.of(roles))));
        if (emailVerified != null) {
            claims.put("email_verified", emailVerified);
        }
        when(decoder.decode(value)).thenReturn(Jwt.withTokenValue(value).header("alg", "RS256")
            .subject("subject-" + value).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300))
            .claims(existing -> existing.putAll(claims)).build());
    }

    private void selfService(String... roles) {
        onboarding.setSelfServiceRoles(new ArrayList<>(List.of(roles)));
        onboarding.validate();
    }

    @Test
    @DisplayName("Self-service roles blank: an investor request is 201 PENDING and is listed in the admin queue")
    void blankSettingWaitsForAdmin() throws Exception {
        mvc.perform(post(REQUESTS).header("Authorization", "Bearer verified")
                .contentType(MediaType.APPLICATION_JSON).content(INVESTOR))
            .andExpect(status().isCreated())
            .andExpect(header().string("Location", REQUESTS + "/1"))
            .andExpect(jsonPath("$.status").value("PENDING"))
            .andExpect(jsonPath("$.role").value("investor"))
            .andExpect(jsonPath("$.decisionReason").doesNotExist())
            .andExpect(jsonPath("$.decidedAt").doesNotExist());

        mvc.perform(get(QUEUE).param("status", "PENDING").header("Authorization", "Bearer admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.content", hasSize(1)))
            .andExpect(jsonPath("$.content[0].id").value(1))
            .andExpect(jsonPath("$.content[0].userId").value(7))
            .andExpect(jsonPath("$.content[0].applicantEmail").value("applicant@test.invalid"))
            .andExpect(jsonPath("$.content[0].role").value("investor"))
            .andExpect(jsonPath("$.content[0].status").value("PENDING"));
        verifyNoInteractions(roleGrants);
    }

    @Test
    @DisplayName("Self-service roles set: an unverified or missing e-mail claim is PENDING, says why and is queued")
    void unverifiedEmailWaitsForAdmin() throws Exception {
        selfService("investor", "lender");

        for (String token : List.of("unverified", "no-claim")) {
            table.clear();
            mvc.perform(post(REQUESTS).header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON).content(INVESTOR))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.decisionReason").value(
                    "Waiting for an admin's approval: the e-mail address of this account is not verified"))
                .andExpect(jsonPath("$.decidedAt").doesNotExist());

            mvc.perform(get(QUEUE).header("Authorization", "Bearer admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].status").value("PENDING"))
                .andExpect(jsonPath("$.content[0].applicantEmail").value("applicant@test.invalid"))
                .andExpect(jsonPath("$.content[0].decisionReason").value(
                    "Waiting for an admin's approval: the e-mail address of this account is not verified"));
        }
        verifyNoInteractions(roleGrants);
    }

    @Test
    @DisplayName("Self-service roles set and the e-mail verified: 201 APPROVED at once, nothing left in the queue")
    void verifiedEmailIsGrantedAtOnce() throws Exception {
        selfService("investor");

        mvc.perform(post(REQUESTS).header("Authorization", "Bearer verified")
                .contentType(MediaType.APPLICATION_JSON).content(INVESTOR))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.status").value("APPROVED"))
            .andExpect(jsonPath("$.decisionReason").value("Granted on request: self-service role"));

        mvc.perform(get(QUEUE).param("status", "PENDING").header("Authorization", "Bearer admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(0));
        verify(roleGrants).grant(eq(applicant), eq("investor"), eq(RoleGrantSource.SELF_SERVICE), eq(1L), any(),
            isNull());
    }

    @Test
    @DisplayName("The queue stays admin only: the applicant's own token is 403 there")
    void queueIsAdminOnly() throws Exception {
        mvc.perform(get(QUEUE).header("Authorization", "Bearer verified")).andExpect(status().isForbidden());
    }
}

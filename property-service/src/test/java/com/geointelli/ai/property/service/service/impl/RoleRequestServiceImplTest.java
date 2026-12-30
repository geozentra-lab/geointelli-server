package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;
import com.geointelli.ai.property.service.config.AuthoritiesConverter;
import com.geointelli.ai.property.service.config.OnboardingProperties;
import com.geointelli.ai.property.service.dto.RoleRequestCreateRequest;
import com.geointelli.ai.property.service.dto.RoleRequestDTO;
import com.geointelli.ai.property.service.entity.RealtorLicenseVerificationStatus;
import com.geointelli.ai.property.service.entity.RoleGrantAction;
import com.geointelli.ai.property.service.entity.RoleGrantEvent;
import com.geointelli.ai.property.service.entity.RoleGrantSource;
import com.geointelli.ai.property.service.entity.RoleRequest;
import com.geointelli.ai.property.service.entity.RoleRequestStatus;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.exception.KeycloakRoleException;
import com.geointelli.ai.property.service.repository.RealtorLicenseVerificationRepository;
import com.geointelli.ai.property.service.repository.RoleGrantEventRepository;
import com.geointelli.ai.property.service.repository.RoleRequestRepository;
import com.geointelli.ai.property.service.repository.UserRepository;
import com.geointelli.ai.property.service.service.CurrentUserService;
import com.geointelli.ai.property.service.service.LenderOrganizationService;
import com.geointelli.ai.property.service.service.RoleGrantService;

/** Role requests of SCRUM-204: what can be requested, and decisions that call Keycloak first. */
class RoleRequestServiceImplTest {

    private final RoleRequestRepository requests = mock(RoleRequestRepository.class);
    private final RoleGrantEventRepository events = mock(RoleGrantEventRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final CurrentUserService currentUser = mock(CurrentUserService.class);
    private final RoleGrantService roleGrants = mock(RoleGrantService.class);
    private final RealtorLicenseVerificationRepository licenses = mock(RealtorLicenseVerificationRepository.class);
    private final OnboardingProperties onboarding = new OnboardingProperties();
    private final OnboardingServiceImpl accountRoles =
        new OnboardingServiceImpl(events, requests, licenses, users, currentUser);
    private final LenderOrganizationService lenderOrganizations = mock(LenderOrganizationService.class);
    private final RoleRequestServiceImpl service = new RoleRequestServiceImpl(requests, users, currentUser,
        roleGrants, onboarding, accountRoles, lenderOrganizations);

    private User applicant;
    private User admin;

    @BeforeEach
    void setUp() {
        applicant = user(7L, "kc-applicant", "applicant@test.invalid");
        admin = user(1L, "kc-admin", "admin@test.invalid");
        when(currentUser.getCurrentUserEntity()).thenReturn(applicant);
        when(users.findById(7L)).thenReturn(Optional.of(applicant));
        when(events.findFirstByUserIdAndRoleOrderByIdDesc(any(), any())).thenReturn(Optional.empty());
        when(requests.saveAndFlush(any())).thenAnswer(invocation -> {
            RoleRequest row = invocation.getArgument(0);
            if (row.getId() == null) row.setId(50L);
            return row;
        });
        login();
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static User user(long id, String keycloakId, String email) {
        User user = new User();
        user.setId(id);
        user.setKeycloakUserId(keycloakId);
        user.setEmail(email);
        return user;
    }

    /** A token with a verified e-mail, as Keycloak issues once the account confirmed its address. */
    private void login(String... roles) {
        loginWithEmailVerified(true, roles);
    }

    /** {@code emailVerified} is the email_verified claim; null leaves the claim out. */
    private void loginWithEmailVerified(Object emailVerified, String... roles) {
        Map<String, Object> claims = new HashMap<>(Map.of("realm_access", Map.of("roles", List.of(roles))));
        if (emailVerified != null) {
            claims.put("email_verified", emailVerified);
        }
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "RS256").subject("kc-applicant")
            .claims(c -> c.putAll(claims)).build();
        SecurityContextHolder.getContext()
            .setAuthentication(new JwtAuthenticationToken(jwt, new AuthoritiesConverter().convert(claims)));
    }

    private RoleRequest pending(String role) {
        RoleRequest row = new RoleRequest();
        row.setId(50L);
        row.setUserId(7L);
        row.setRequestedRole(role);
        row.setOrganizationName("lender".equals(role) ? "Acme Mortgage" : null);
        when(requests.findByIdForUpdate(50L)).thenReturn(Optional.of(row));
        return row;
    }

    @Test
    @DisplayName("By default every request waits for an admin: PENDING, Keycloak not called")
    void adminApprovalByDefault() {
        RoleRequestDTO lender = service.create(new RoleRequestCreateRequest(" Lender ", " Acme Mortgage ", " Hi "));

        assertThat(lender.status()).isEqualTo(RoleRequestStatus.PENDING);
        assertThat(lender.role()).isEqualTo("lender");
        assertThat(lender.organizationName()).isEqualTo("Acme Mortgage");
        assertThat(lender.note()).isEqualTo("Hi");
        assertThat(lender.decidedAt()).isNull();
        assertThat(service.create(new RoleRequestCreateRequest("investor", null, null)).status())
            .isEqualTo(RoleRequestStatus.PENDING);
        verifyNoInteractions(roleGrants);
    }

    @Test
    @DisplayName("Lender listed as self-service: granted at once, the request APPROVED with its details")
    void lenderSelfService() {
        onboarding.setSelfServiceRoles(new java.util.ArrayList<>(List.of("lender")));
        RoleRequestDTO created = service.create(new RoleRequestCreateRequest(" Lender ", " Acme Mortgage ", " Hi "));

        assertThat(created.status()).isEqualTo(RoleRequestStatus.APPROVED);
        assertThat(created.role()).isEqualTo("lender");
        assertThat(created.organizationName()).isEqualTo("Acme Mortgage");
        assertThat(created.note()).isEqualTo("Hi");
        assertThat(created.decidedAt()).isNotNull();
        verify(roleGrants).grant(eq(applicant), eq("lender"), eq(RoleGrantSource.SELF_SERVICE), eq(50L), any(),
            isNull());
    }

    @Test
    @DisplayName("Realtor, admin and unknown roles are 400; a lender request needs no organization")
    void invalidRequests() {
        assertThatThrownBy(() -> service.create(new RoleRequestCreateRequest("realtor", null, null)))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("realtor-license");
        assertThatThrownBy(() -> service.create(new RoleRequestCreateRequest("admin", null, null)))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("investor or lender");
        verify(requests, never()).saveAndFlush(any());

        assertThat(service.create(new RoleRequestCreateRequest("lender", "  ", null)).organizationName()).isNull();
    }

    @Test
    @DisplayName("409 when the token already gives the feature, when admin, or when a grant is newer than the token")
    void alreadyHasAccess() {
        login("lender");
        assertConflict(() -> service.create(new RoleRequestCreateRequest("lender", "Acme", null)), "already have");
        login("admin");
        assertConflict(() -> service.create(new RoleRequestCreateRequest("investor", null, null)), "already have");

        login();
        RoleGrantEvent grant = new RoleGrantEvent();
        grant.setAction(RoleGrantAction.GRANT);
        when(events.findFirstByUserIdAndRoleOrderByIdDesc(7L, "investor")).thenReturn(Optional.of(grant));
        assertConflict(() -> service.create(new RoleRequestCreateRequest("investor", null, null)),
            "refresh your access token");
        verify(requests, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("One professional role per account: another held role, pending request or pending license gives 409")
    void oneProfessionalRole() {
        login("lender");
        assertConflict(() -> service.create(new RoleRequestCreateRequest("investor", null, null)),
            "already a lender account");

        login();
        when(requests.findRolesByUserIdAndStatus(7L, RoleRequestStatus.PENDING)).thenReturn(List.of("lender"));
        assertConflict(() -> service.create(new RoleRequestCreateRequest("investor", null, null)),
            "lender request is pending");

        when(requests.findRolesByUserIdAndStatus(7L, RoleRequestStatus.PENDING)).thenReturn(List.of());
        when(licenses.existsByUserIdAndStatusIn(7L, List.of(RealtorLicenseVerificationStatus.PENDING_REVIEW)))
            .thenReturn(true);
        assertConflict(() -> service.create(new RoleRequestCreateRequest("lender", null, null)),
            "realtor license is under review");
        verify(requests, never()).saveAndFlush(any());
        assertThat(applicant.getOnboardingCompletedAt()).isNull();
    }

    @Test
    @DisplayName("A role revoked since the token was issued no longer counts: the other role can be requested")
    void revokedRoleFreesTheAccount() {
        login("lender");
        RoleGrantEvent revoke = new RoleGrantEvent();
        revoke.setAction(RoleGrantAction.REVOKE);
        when(events.findFirstByUserIdAndRoleOrderByIdDesc(7L, "lender")).thenReturn(Optional.of(revoke));

        assertThat(service.create(new RoleRequestCreateRequest("investor", null, null)).status())
            .isEqualTo(RoleRequestStatus.PENDING);
    }

    @Test
    @DisplayName("Choosing investor or lender answers the onboarding page; the first time is kept")
    void requestCompletesOnboarding() {
        service.create(new RoleRequestCreateRequest("lender", null, null));
        Instant first = applicant.getOnboardingCompletedAt();
        assertThat(first).isNotNull();
        verify(users).save(applicant);

        accountRoles.markCompleted(applicant);
        assertThat(applicant.getOnboardingCompletedAt()).isEqualTo(first);
        verify(users, times(1)).save(applicant);
    }

    @Test
    @DisplayName("409 when a request for the role is already pending, also when a concurrent one wins the index")
    void onePendingPerRole() {
        when(requests.existsByUserIdAndRequestedRoleAndStatus(7L, "investor", RoleRequestStatus.PENDING))
            .thenReturn(true);
        assertConflict(() -> service.create(new RoleRequestCreateRequest("investor", null, null)), "already pending");

        when(requests.existsByUserIdAndRequestedRoleAndStatus(7L, "lender", RoleRequestStatus.PENDING))
            .thenReturn(false);
        doThrow(new DataIntegrityViolationException("ux_role_requests_one_pending")).when(requests).saveAndFlush(any());
        assertConflict(() -> service.create(new RoleRequestCreateRequest("lender", "Acme", null)), "already pending");
    }

    @Test
    @DisplayName("Investor listed as self-service: granted at once and APPROVED")
    void investorSelfService() {
        onboarding.setSelfServiceRoles(new java.util.ArrayList<>(List.of("investor")));
        RoleRequestDTO created = service.create(new RoleRequestCreateRequest("investor", null, null));

        assertThat(created.status()).isEqualTo(RoleRequestStatus.APPROVED);
        assertThat(created.decidedAt()).isNotNull();
        assertThat(created.decisionReason()).isEqualTo(RoleRequestServiceImpl.SELF_SERVICE_REASON);
        verify(roleGrants).grant(eq(applicant), eq("investor"), eq(RoleGrantSource.SELF_SERVICE), eq(50L), any(),
            isNull());
    }

    @ParameterizedTest(name = "email_verified {0}")
    @ValueSource(strings = {"false", "missing", "the string true"})
    @DisplayName("Self-service role without a verified e-mail: PENDING with the reason, Keycloak not called")
    void selfServiceNeedsVerifiedEmail(String claim) {
        onboarding.setSelfServiceRoles(new java.util.ArrayList<>(List.of("investor", "lender")));
        loginWithEmailVerified(switch (claim) {
            case "false" -> false;
            case "missing" -> null;
            default -> "true";
        });

        RoleRequestDTO created = service.create(new RoleRequestCreateRequest("investor", null, null));

        assertThat(created.status()).isEqualTo(RoleRequestStatus.PENDING);
        assertThat(created.decidedAt()).isNull();
        assertThat(created.decisionReason()).isEqualTo(RoleRequestServiceImpl.UNVERIFIED_EMAIL_REASON)
            .contains("not verified");
        verifyNoInteractions(roleGrants);
        // the request still answers the onboarding page
        assertThat(applicant.getOnboardingCompletedAt()).isNotNull();
    }

    @Test
    @DisplayName("A role that is not self-service waits without a reason, verified e-mail or not")
    void notSelfServiceHasNoReason() {
        loginWithEmailVerified(false);
        assertThat(service.create(new RoleRequestCreateRequest("investor", null, null)).decisionReason()).isNull();
        loginWithEmailVerified(true);
        assertThat(service.create(new RoleRequestCreateRequest("lender", null, null)).decisionReason()).isNull();
        verifyNoInteractions(roleGrants);
    }

    @Test
    @DisplayName("The admin sees why the request waits; approving it replaces the reason with the admin's")
    void unverifiedRequestInReviewQueue() {
        onboarding.setSelfServiceRoles(new java.util.ArrayList<>(List.of("investor")));
        loginWithEmailVerified(false);
        service.create(new RoleRequestCreateRequest("investor", null, null));
        ArgumentCaptor<RoleRequest> saved = ArgumentCaptor.forClass(RoleRequest.class);
        verify(requests).saveAndFlush(saved.capture());
        RoleRequest row = saved.getValue();
        when(requests.findByStatusOrderByIdDesc(eq(RoleRequestStatus.PENDING), any()))
            .thenReturn(new PageImpl<>(List.of(row)));
        when(users.findAllById(any())).thenReturn(List.of(applicant));

        var queue = service.list(RoleRequestStatus.PENDING, null, 0, 20).content();

        assertThat(queue).singleElement().satisfies(item -> {
            assertThat(item.id()).isEqualTo(50L);
            assertThat(item.applicantEmail()).isEqualTo("applicant@test.invalid");
            assertThat(item.decisionReason()).isEqualTo(RoleRequestServiceImpl.UNVERIFIED_EMAIL_REASON);
        });

        when(currentUser.getCurrentUserEntity()).thenReturn(admin);
        when(requests.findByIdForUpdate(50L)).thenReturn(Optional.of(row));
        var decided = service.approve(50L, null);
        assertThat(decided.status()).isEqualTo(RoleRequestStatus.APPROVED);
        assertThat(decided.decisionReason()).isNull();
        verify(roleGrants).grant(applicant, "investor", RoleGrantSource.ROLE_REQUEST, 50L,
            "Role request 50 approved", 1L);
    }

    @Test
    @DisplayName("Self-service with Keycloak down: the request stays PENDING for an admin")
    void selfServiceKeycloakDown() {
        onboarding.setSelfServiceRoles(new java.util.ArrayList<>(List.of("investor", "lender")));
        when(roleGrants.grant(any(), any(), any(), any(), any(), any()))
            .thenThrow(KeycloakRoleException.unavailable("Keycloak could not be reached; nothing was changed"));

        RoleRequestDTO created = service.create(new RoleRequestCreateRequest("lender", null, null));

        assertThat(created.status()).isEqualTo(RoleRequestStatus.PENDING);
        assertThat(created.decidedAt()).isNull();
    }

    @Test
    @DisplayName("A role removed from the self-service list waits for an admin")
    void notSelfServiceWaits() {
        onboarding.setSelfServiceRoles(new java.util.ArrayList<>(List.of("investor")));

        assertThat(service.create(new RoleRequestCreateRequest("lender", "Acme", null)).status())
            .isEqualTo(RoleRequestStatus.PENDING);
        verifyNoInteractions(roleGrants);
    }

    @Test
    @DisplayName("The self-service list refuses realtor and admin at startup")
    void selfServiceListValidated() {
        OnboardingProperties properties = new OnboardingProperties();
        properties.setSelfServiceRoles(new java.util.ArrayList<>(List.of(" Lender ", "INVESTOR")));
        properties.validate();
        assertThat(properties.getSelfServiceRoles()).containsExactly("lender", "investor");

        properties.setSelfServiceRoles(new java.util.ArrayList<>(List.of("realtor")));
        assertThatThrownBy(properties::validate).isInstanceOf(IllegalStateException.class);
        properties.setSelfServiceRoles(new java.util.ArrayList<>(List.of("admin")));
        assertThatThrownBy(properties::validate).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("Approval grants in Keycloak first, then records the decision with the admin")
    void approveGrantsThenDecides() {
        when(currentUser.getCurrentUserEntity()).thenReturn(admin);
        RoleRequest row = pending("lender");

        var decided = service.approve(50L, " Checked NMLS ");

        var order = inOrder(roleGrants, requests);
        order.verify(roleGrants).grant(applicant, "lender", RoleGrantSource.ROLE_REQUEST, 50L, "Checked NMLS", 1L);
        order.verify(requests).saveAndFlush(row);
        assertThat(decided.status()).isEqualTo(RoleRequestStatus.APPROVED);
        assertThat(decided.decidedByUserId()).isEqualTo(1L);
        assertThat(decided.decisionReason()).isEqualTo("Checked NMLS");
        assertThat(decided.applicantEmail()).isEqualTo("applicant@test.invalid");
        assertThat(decided.decidedByEmail()).isEqualTo("admin@test.invalid");
        verify(users, never()).findById(1L);
    }

    @Test
    @DisplayName("Approval with Keycloak down is 503 and the request stays PENDING")
    void approveKeycloakDown() {
        when(currentUser.getCurrentUserEntity()).thenReturn(admin);
        RoleRequest row = pending("lender");
        when(roleGrants.grant(any(), any(), any(), any(), any(), any()))
            .thenThrow(KeycloakRoleException.unavailable("Keycloak could not be reached; nothing was changed"));

        assertThatThrownBy(() -> service.approve(50L, null))
            .isInstanceOfSatisfying(KeycloakRoleException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        assertThat(row.getStatus()).isEqualTo(RoleRequestStatus.PENDING);
        verify(requests, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("A decided request cannot be decided or cancelled again (409); a missing one is 404")
    void decidedOnce() {
        when(currentUser.getCurrentUserEntity()).thenReturn(admin);
        RoleRequest row = pending("investor");
        row.setStatus(RoleRequestStatus.REJECTED);
        assertConflict(() -> service.approve(50L, null), "already decided");
        assertConflict(() -> service.reject(50L, "no"), "already decided");
        verifyNoInteractions(roleGrants);

        when(requests.findByIdForUpdate(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.approve(99L, null))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    @DisplayName("A rejection needs a reason and never calls Keycloak")
    void rejectNeedsReason() {
        when(currentUser.getCurrentUserEntity()).thenReturn(admin);
        pending("lender");
        assertThatThrownBy(() -> service.reject(50L, " ")).isInstanceOf(IllegalArgumentException.class);

        var decided = service.reject(50L, "Organization not found in NMLS");

        assertThat(decided.status()).isEqualTo(RoleRequestStatus.REJECTED);
        assertThat(decided.decisionReason()).isEqualTo("Organization not found in NMLS");
        assertThat(decided.decidedByUserId()).isEqualTo(1L);
        assertThat(decided.decidedByEmail()).isEqualTo("admin@test.invalid");
        verifyNoInteractions(roleGrants);
    }

    @Test
    @DisplayName("SCRUM-239: the review queue names applicants and deciders by e-mail, read in one query")
    void listNamesDecidersByEmail() {
        RoleRequest decided = request(51L, 7L, RoleRequestStatus.APPROVED, 1L);
        RoleRequest waiting = request(52L, 8L, RoleRequestStatus.PENDING, null);
        RoleRequest automatic = request(53L, 9L, RoleRequestStatus.APPROVED, null);
        RoleRequest unknownDecider = request(54L, 7L, RoleRequestStatus.REJECTED, 404L);
        when(requests.findAllByOrderByIdDesc(any())).thenReturn(
            new PageImpl<>(List.of(decided, waiting, automatic, unknownDecider), PageRequest.of(0, 20), 4));
        when(users.findAllById(any())).thenReturn(List.of(applicant, admin, user(8L, "kc-8", null)));

        var page = service.list(null, null, 0, 20);

        verify(users).findAllById(Set.of(7L, 8L, 9L, 1L, 404L));
        verify(users, never()).findById(any());
        assertThat(page.content()).extracting(r -> r.id(), r -> r.decidedByUserId(), r -> r.decidedByEmail())
            .containsExactly(
                tuple(51L, 1L, "admin@test.invalid"),
                tuple(52L, null, null),
                tuple(53L, null, null),
                tuple(54L, 404L, null));
        assertThat(page.content()).extracting(r -> r.applicantEmail())
            .containsExactly("applicant@test.invalid", null, null, "applicant@test.invalid");
    }

    @Test
    @DisplayName("SCRUM-239: one request names its applicant and decider in one query; a pending one has no decider")
    void getNamesDeciderByEmail() {
        when(requests.findById(51L)).thenReturn(Optional.of(request(51L, 7L, RoleRequestStatus.REJECTED, 1L)));
        when(requests.findById(52L)).thenReturn(Optional.of(request(52L, 7L, RoleRequestStatus.PENDING, null)));
        when(users.findAllById(Set.of(7L, 1L))).thenReturn(List.of(applicant, admin));
        when(users.findAllById(Set.of(7L))).thenReturn(List.of(applicant));

        var decided = service.get(51L);
        var waiting = service.get(52L);

        assertThat(decided.applicantEmail()).isEqualTo("applicant@test.invalid");
        assertThat(decided.decidedByEmail()).isEqualTo("admin@test.invalid");
        assertThat(waiting.applicantEmail()).isEqualTo("applicant@test.invalid");
        assertThat(waiting.decidedByEmail()).isNull();
        verify(users, never()).findById(any());
    }

    private static RoleRequest request(long id, long userId, RoleRequestStatus status, Long decidedBy) {
        RoleRequest row = new RoleRequest();
        row.setId(id);
        row.setUserId(userId);
        row.setRequestedRole("lender");
        row.setStatus(status);
        row.setDecidedByUserId(decidedBy);
        return row;
    }

    @Test
    @DisplayName("The applicant cancels a pending request, which drops the waiting reason; another user's is 404")
    void cancelOwnOnly() {
        RoleRequest row = pending("investor");
        row.setDecisionReason(RoleRequestServiceImpl.UNVERIFIED_EMAIL_REASON);
        RoleRequestDTO cancelled = service.cancelMine(50L);
        assertThat(cancelled.status()).isEqualTo(RoleRequestStatus.CANCELLED);
        assertThat(cancelled.decisionReason()).isNull();
        assertThat(row.getDecidedByUserId()).isEqualTo(7L);

        RoleRequest foreign = pending("investor");
        foreign.setUserId(8L);
        assertThatThrownBy(() -> service.cancelMine(50L))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    @DisplayName("A cancelled request names the applicant as the decider, by id and e-mail, in the admin views")
    void cancelledRequestNamesApplicantAsDecider() {
        RoleRequest row = pending("investor");
        service.cancelMine(50L);
        when(requests.findById(50L)).thenReturn(Optional.of(row));
        when(requests.findByStatusOrderByIdDesc(eq(RoleRequestStatus.CANCELLED), any()))
            .thenReturn(new PageImpl<>(List.of(row)));
        when(users.findAllById(Set.of(7L))).thenReturn(List.of(applicant));

        var read = service.get(50L);
        var listed = service.list(RoleRequestStatus.CANCELLED, null, 0, 20).content();

        assertThat(read.status()).isEqualTo(RoleRequestStatus.CANCELLED);
        assertThat(read.decidedByUserId()).isEqualTo(7L);
        assertThat(read.decidedByEmail()).isEqualTo("applicant@test.invalid");
        assertThat(read.applicantEmail()).isEqualTo("applicant@test.invalid");
        assertThat(listed).singleElement().satisfies(item -> {
            assertThat(item.decidedByUserId()).isEqualTo(7L);
            assertThat(item.decidedByEmail()).isEqualTo("applicant@test.invalid");
        });
        verify(users, times(2)).findAllById(Set.of(7L));
    }

    @Test
    @DisplayName("The review queue checks paging and the role filter")
    void listValidation() {
        assertThatThrownBy(() -> service.list(null, null, -1, 20)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.list(null, null, 0, 101)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.list(null, "realtor", 0, 20)).isInstanceOf(IllegalArgumentException.class);
    }

    private static void assertConflict(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String text) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ResponseStatusException.class, e -> {
            assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(e.getReason()).contains(text);
        });
    }

    @Test
    @DisplayName("SCRUM-241: approving a lender request creates the named organization after the Keycloak grant")
    void approvedLenderGetsTheOrganization() {
        when(currentUser.getCurrentUserEntity()).thenReturn(admin);
        RoleRequest row = pending("lender");

        service.approve(50L, null);

        var order = inOrder(roleGrants, lenderOrganizations, requests);
        order.verify(roleGrants).grant(any(), eq("lender"), any(), any(), any(), any());
        order.verify(lenderOrganizations).createForGrantedLender(7L, "Acme Mortgage");
        order.verify(requests).saveAndFlush(row);
    }

    @Test
    @DisplayName("SCRUM-241: an approved investor request creates no organization, even with a name")
    void approvedInvestorGetsNoOrganization() {
        when(currentUser.getCurrentUserEntity()).thenReturn(admin);
        pending("investor").setOrganizationName("Sara Invest");

        service.approve(50L, null);

        verifyNoInteractions(lenderOrganizations);
    }

    @Test
    @DisplayName("SCRUM-241: no organization when Keycloak refuses the approval, or when the request is rejected")
    void ungrantedLenderGetsNoOrganization() {
        when(currentUser.getCurrentUserEntity()).thenReturn(admin);
        pending("lender");
        when(roleGrants.grant(any(), any(), any(), any(), any(), any()))
            .thenThrow(KeycloakRoleException.unavailable("Keycloak could not be reached; nothing was changed"));
        assertThatThrownBy(() -> service.approve(50L, null)).isInstanceOf(KeycloakRoleException.class);

        service.reject(50L, "No NMLS number");

        verifyNoInteractions(lenderOrganizations);
    }

    @Test
    @DisplayName("SCRUM-241: a self-service lender gets the named organization once the role is granted")
    void selfServiceLenderGetsTheOrganization() {
        onboarding.setSelfServiceRoles(new java.util.ArrayList<>(List.of("lender")));

        RoleRequestDTO created = service.create(new RoleRequestCreateRequest("lender", " Acme Mortgage ", null));

        assertThat(created.status()).isEqualTo(RoleRequestStatus.APPROVED);
        var order = inOrder(roleGrants, lenderOrganizations);
        order.verify(roleGrants).grant(eq(applicant), eq("lender"), eq(RoleGrantSource.SELF_SERVICE), eq(50L), any(),
            isNull());
        order.verify(lenderOrganizations).createForGrantedLender(7L, "Acme Mortgage");
    }

    @Test
    @DisplayName("SCRUM-241: no organization while a lender request waits: admin queue, unverified e-mail, Keycloak down")
    void pendingLenderGetsNoOrganization() {
        service.create(new RoleRequestCreateRequest("lender", "Acme Mortgage", null));

        onboarding.setSelfServiceRoles(new java.util.ArrayList<>(List.of("lender")));
        loginWithEmailVerified(false);
        service.create(new RoleRequestCreateRequest("lender", "Acme Mortgage", null));

        login();
        when(roleGrants.grant(any(), any(), any(), any(), any(), any()))
            .thenThrow(KeycloakRoleException.unavailable("Keycloak could not be reached; nothing was changed"));
        assertThat(service.create(new RoleRequestCreateRequest("lender", "Acme Mortgage", null)).status())
            .isEqualTo(RoleRequestStatus.PENDING);

        verifyNoInteractions(lenderOrganizations);
    }
}

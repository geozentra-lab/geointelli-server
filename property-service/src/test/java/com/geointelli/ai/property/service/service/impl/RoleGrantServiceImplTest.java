package com.geointelli.ai.property.service.service.impl;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.server.ResponseStatusException;
import com.geointelli.ai.property.service.dto.HeldRoleDTO;
import com.geointelli.ai.property.service.dto.RealtorLicenseExpiryRunDTO;
import com.geointelli.ai.property.service.dto.RoleGrantEventDTO;
import com.geointelli.ai.property.service.entity.RoleGrantAction;
import com.geointelli.ai.property.service.entity.RoleGrantEvent;
import com.geointelli.ai.property.service.entity.RoleGrantSource;
import com.geointelli.ai.property.service.entity.RoleRequest;
import com.geointelli.ai.property.service.entity.RoleRequestStatus;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.exception.KeycloakRoleException;
import com.geointelli.ai.property.service.repository.RoleGrantEventRepository;
import com.geointelli.ai.property.service.repository.RoleRequestRepository;
import com.geointelli.ai.property.service.repository.UserRepository;
import com.geointelli.ai.property.service.service.AccountNotificationService;
import com.geointelli.ai.property.service.service.CurrentUserService;
import com.geointelli.ai.property.service.service.KeycloakRoleService;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/** Keycloak first, history second (SCRUM-204). */
class RoleGrantServiceImplTest {

    private final KeycloakRoleService keycloak = mock(KeycloakRoleService.class);
    private final RoleGrantEventRepository events = mock(RoleGrantEventRepository.class);
    private final RoleRequestRepository requests = mock(RoleRequestRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final CurrentUserService currentUser = mock(CurrentUserService.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final AccountNotificationService notices = mock(AccountNotificationService.class);
    private RoleGrantServiceImpl service;
    private User user;
    private User admin;

    @BeforeEach
    void setUp() {
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service = new RoleGrantServiceImpl(keycloak, events, requests, users, currentUser, notices, transactions);
        user = new User();
        user.setId(7L);
        user.setKeycloakUserId("kc-7");
        admin = new User();
        admin.setId(1L);
        admin.setEmail("admin@test.invalid");
        when(currentUser.getCurrentUserEntity()).thenReturn(admin);
        when(users.findById(7L)).thenReturn(Optional.of(user));
        when(events.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    @DisplayName("A grant calls Keycloak, then records who, which role, why, who decided")
    void grantRecordsAfterKeycloak() {
        RoleGrantEvent event = service.grant(user, "lender", RoleGrantSource.ROLE_REQUEST, 50L, "ok", 1L);

        var order = inOrder(keycloak, events);
        order.verify(keycloak).grantRealmRole("kc-7", "lender");
        order.verify(events).save(event);
        assertThat(event.getUserId()).isEqualTo(7L);
        assertThat(event.getAction()).isEqualTo(RoleGrantAction.GRANT);
        assertThat(event.getSource()).isEqualTo(RoleGrantSource.ROLE_REQUEST);
        assertThat(event.getSourceId()).isEqualTo(50L);
        assertThat(event.getDecidedByUserId()).isEqualTo(1L);
        verify(keycloak, never()).logoutUserSessions(any());
    }

    @Test
    @DisplayName("When Keycloak fails nothing is recorded")
    void keycloakFailureRecordsNothing() {
        doThrow(KeycloakRoleException.unavailable("down")).when(keycloak).grantRealmRole(any(), any());

        assertThatThrownBy(() -> service.grant(user, "lender", RoleGrantSource.ROLE_REQUEST, 50L, "ok", 1L))
            .isInstanceOf(KeycloakRoleException.class);
        verify(events, never()).save(any());
    }

    @Test
    @DisplayName("An admin revocation removes the role, records it and marks the approved request REVOKED")
    void adminRevocation() {
        RoleRequest approved = new RoleRequest();
        approved.setId(50L);
        approved.setStatus(RoleRequestStatus.APPROVED);
        when(requests.findFirstByUserIdAndRequestedRoleAndStatusOrderByIdDesc(7L, "lender", RoleRequestStatus.APPROVED))
            .thenReturn(Optional.of(approved));
        when(events.findFirstByUserIdAndRoleOrderByIdDesc(7L, "lender"))
            .thenReturn(Optional.of(event("lender", RoleGrantAction.GRANT, RoleGrantSource.ROLE_REQUEST)));

        var event = service.revokeByAdmin(7L, " Lender ", " Organization closed ");

        verify(keycloak).revokeRealmRole("kc-7", "lender");
        verify(keycloak).logoutUserSessions("kc-7");
        assertThat(event.action()).isEqualTo(RoleGrantAction.REVOKE);
        assertThat(event.source()).isEqualTo(RoleGrantSource.ADMIN_REVOCATION);
        assertThat(event.sourceId()).isEqualTo(50L);
        assertThat(event.reason()).isEqualTo("Organization closed");
        assertThat(event.decidedByUserId()).isEqualTo(1L);
        // SCRUM-239: the deciding admin is the current user, so their e-mail needs no lookup
        assertThat(event.decidedByEmail()).isEqualTo("admin@test.invalid");
        verify(users, never()).findAllById(any());
        assertThat(approved.getStatus()).isEqualTo(RoleRequestStatus.REVOKED);
    }

    @Test
    @DisplayName("SCRUM-239: the history names each deciding admin by e-mail in one query; automatic rows have none")
    void historyNamesDecidersByEmail() {
        User otherAdmin = new User();
        otherAdmin.setId(2L);
        when(events.findByUserIdOrderByIdDesc(7L)).thenReturn(List.of(
            event(13L, RoleGrantAction.REVOKE, RoleGrantSource.LICENSE_EXPIRY, null),
            event(12L, RoleGrantAction.REVOKE, RoleGrantSource.ADMIN_REVOCATION, 2L),
            event(11L, RoleGrantAction.GRANT, RoleGrantSource.ROLE_REQUEST, 1L),
            event(10L, RoleGrantAction.GRANT, RoleGrantSource.ROLE_REQUEST, 1L)));
        when(users.findAllById(any())).thenReturn(List.of(admin, otherAdmin));

        List<RoleGrantEventDTO> history = service.history(7L);

        verify(users).findAllById(Set.of(1L, 2L));
        assertThat(history).extracting(RoleGrantEventDTO::id, RoleGrantEventDTO::decidedByUserId,
                RoleGrantEventDTO::decidedByEmail)
            .containsExactly(
                tuple(13L, null, null),
                tuple(12L, 2L, null),
                tuple(11L, 1L, "admin@test.invalid"),
                tuple(10L, 1L, "admin@test.invalid"));
    }

    @Test
    @DisplayName("SCRUM-239: a history of automatic decisions only does not query users for e-mails")
    void historyWithoutDecidersSkipsLookup() {
        when(events.findByUserIdOrderByIdDesc(7L)).thenReturn(List.of(
            event(13L, RoleGrantAction.REVOKE, RoleGrantSource.LICENSE_EXPIRY, null)));

        assertThat(service.history(7L)).extracting(RoleGrantEventDTO::decidedByEmail).containsExactly((String) null);
        verify(users, never()).findAllById(any());
    }

    private static RoleGrantEvent event(long id, RoleGrantAction action, RoleGrantSource source, Long decidedBy) {
        RoleGrantEvent event = new RoleGrantEvent();
        event.setId(id);
        event.setUserId(7L);
        event.setRole("realtor");
        event.setAction(action);
        event.setSource(source);
        event.setDecidedByUserId(decidedBy);
        return event;
    }

    @Test
    @DisplayName("A role GeoZentra granted is revoked without asking Keycloak first, even if removed there by hand")
    void recordedGrantIsRevokedWithoutRoleLookup() {
        when(events.findFirstByUserIdAndRoleOrderByIdDesc(7L, "realtor"))
            .thenReturn(Optional.of(event("realtor", RoleGrantAction.GRANT, RoleGrantSource.REALTOR_LICENSE)));

        var event = service.revokeByAdmin(7L, "realtor", "License revoked by the state");

        verify(keycloak, never()).realmRoles(any());
        verify(keycloak).revokeRealmRole("kc-7", "realtor");
        assertThat(event.action()).isEqualTo(RoleGrantAction.REVOKE);
        assertThat(event.source()).isEqualTo(RoleGrantSource.ADMIN_REVOCATION);
    }

    @Test
    @DisplayName("A role assigned only in Keycloak (no grant record) is revoked there and the revocation recorded")
    void keycloakOnlyRoleIsRevokedAndRecorded() {
        when(keycloak.realmRoles("kc-7")).thenReturn(Set.of("lender", "default-roles-geozentra"));

        var event = service.revokeByAdmin(7L, "lender", " Assigned by mistake ");

        var order = inOrder(keycloak, events);
        order.verify(keycloak).realmRoles("kc-7");
        order.verify(keycloak).revokeRealmRole("kc-7", "lender");
        order.verify(events).save(any());
        assertThat(event.userId()).isEqualTo(7L);
        assertThat(event.role()).isEqualTo("lender");
        assertThat(event.action()).isEqualTo(RoleGrantAction.REVOKE);
        assertThat(event.source()).isEqualTo(RoleGrantSource.ADMIN_REVOCATION);
        assertThat(event.sourceId()).isNull();
        assertThat(event.reason()).isEqualTo("Assigned by mistake");
        assertThat(event.decidedByUserId()).isEqualTo(1L);
        assertThat(event.decidedByEmail()).isEqualTo("admin@test.invalid");
    }

    @Test
    @DisplayName("A role re-assigned in Keycloak after a recorded revocation is revoked again")
    void roleReassignedInKeycloakAfterRevocation() {
        when(events.findFirstByUserIdAndRoleOrderByIdDesc(7L, "investor"))
            .thenReturn(Optional.of(event("investor", RoleGrantAction.REVOKE, RoleGrantSource.ADMIN_REVOCATION)));
        when(keycloak.realmRoles("kc-7")).thenReturn(Set.of("investor"));

        var event = service.revokeByAdmin(7L, "investor", "Wrong account type");

        verify(keycloak).revokeRealmRole("kc-7", "investor");
        assertThat(event.action()).isEqualTo(RoleGrantAction.REVOKE);
    }

    @Test
    @DisplayName("Revoking a role held neither in Keycloak nor by a recorded grant is 409, changes nothing, ends no session")
    void roleNotHeldIsConflict() {
        when(events.findFirstByUserIdAndRoleOrderByIdDesc(7L, "lender"))
            .thenReturn(Optional.of(event("lender", RoleGrantAction.REVOKE, RoleGrantSource.ADMIN_REVOCATION)));
        when(keycloak.realmRoles("kc-7")).thenReturn(Set.of("investor", "admin"));

        assertThatThrownBy(() -> service.revokeByAdmin(7L, "lender", "x"))
            .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                assertThat(e.getReason()).contains("does not hold the lender role");
            });
        verify(keycloak, never()).revokeRealmRole(any(), any());
        verify(keycloak, never()).logoutUserSessions(any());
        verify(events, never()).save(any());
        verify(requests, never()).save(any());
    }

    @Test
    @DisplayName("Revocation with Keycloak down while checking the role is 503 and changes nothing")
    void roleLookupFailureChangesNothing() {
        when(keycloak.realmRoles("kc-7")).thenThrow(KeycloakRoleException.unavailable("down"));

        assertThatThrownBy(() -> service.revokeByAdmin(7L, "lender", "x"))
            .isInstanceOfSatisfying(KeycloakRoleException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        verify(keycloak, never()).revokeRealmRole(any(), any());
        verify(events, never()).save(any());
    }

    @Test
    @DisplayName("A revocation ends the user's Keycloak sessions after the role is removed and recorded")
    void revocationEndsSessionsAfterRemovalAndRecord() {
        RoleGrantEvent event = service.revoke(user, "investor", RoleGrantSource.ADMIN_REVOCATION, null, "x", 1L);

        var order = inOrder(keycloak, events);
        order.verify(keycloak).revokeRealmRole("kc-7", "investor");
        order.verify(events).save(event);
        order.verify(keycloak).logoutUserSessions("kc-7");
        assertThat(event.getAction()).isEqualTo(RoleGrantAction.REVOKE);
    }

    @Test
    @DisplayName("When ending the sessions fails the admin revocation still succeeds, is recorded and logged")
    void failedLogoutKeepsAdminRevocation() {
        RoleRequest approved = new RoleRequest();
        approved.setId(50L);
        approved.setStatus(RoleRequestStatus.APPROVED);
        when(requests.findFirstByUserIdAndRequestedRoleAndStatusOrderByIdDesc(
                7L, "investor", RoleRequestStatus.APPROVED))
            .thenReturn(Optional.of(approved));
        when(events.findFirstByUserIdAndRoleOrderByIdDesc(7L, "investor"))
            .thenReturn(Optional.of(event("investor", RoleGrantAction.GRANT, RoleGrantSource.ROLE_REQUEST)));
        doThrow(KeycloakRoleException.unavailable("Keycloak could not be reached to end the user's sessions"))
            .when(keycloak).logoutUserSessions("kc-7");
        Logger serviceLog = (Logger) LoggerFactory.getLogger(RoleGrantServiceImpl.class);
        ListAppender<ILoggingEvent> logged = new ListAppender<>();
        logged.start();
        serviceLog.addAppender(logged);
        try {
            var event = service.revokeByAdmin(7L, "investor", "Account closed");

            assertThat(event.action()).isEqualTo(RoleGrantAction.REVOKE);
            assertThat(event.role()).isEqualTo("investor");
            verify(keycloak).revokeRealmRole("kc-7", "investor");
            verify(events).save(any());
            verify(requests).save(approved);
            assertThat(approved.getStatus()).isEqualTo(RoleRequestStatus.REVOKED);
            assertThat(logged.list).singleElement().satisfies(line -> {
                assertThat(line.getLevel()).isEqualTo(Level.WARN);
                assertThat(line.getFormattedMessage())
                    .contains("investor", "user 7", "sessions were not ended", "could not be reached");
            });
        } finally {
            serviceLog.detachAppender(logged);
        }
    }

    @Test
    @DisplayName("An unexpected error while ending the sessions does not fail the revocation either")
    void unexpectedLogoutErrorKeepsRevocation() {
        doThrow(new IllegalStateException("boom")).when(keycloak).logoutUserSessions("kc-7");

        RoleGrantEvent event = service.revoke(user, "lender", RoleGrantSource.ADMIN_REVOCATION, null, "x", 1L);

        assertThat(event.getAction()).isEqualTo(RoleGrantAction.REVOKE);
        verify(events).save(event);
    }

    @Test
    @DisplayName("When removing the role fails no session is ended and nothing is recorded")
    void failedRevocationEndsNoSession() {
        when(events.findFirstByUserIdAndRoleOrderByIdDesc(7L, "lender"))
            .thenReturn(Optional.of(event("lender", RoleGrantAction.GRANT, RoleGrantSource.ROLE_REQUEST)));
        doThrow(KeycloakRoleException.unavailable("down")).when(keycloak).revokeRealmRole("kc-7", "lender");

        assertThatThrownBy(() -> service.revokeByAdmin(7L, "lender", "x")).isInstanceOf(KeycloakRoleException.class);
        verify(keycloak, never()).logoutUserSessions(any());
        verify(events, never()).save(any());
        verifyNoInteractions(notices);
    }

    @Test
    @DisplayName("A revocation tells the user, with the recorded revocation, after it is recorded and before logout")
    void revocationNotifiesUser() {
        when(events.findFirstByUserIdAndRoleOrderByIdDesc(7L, "lender"))
            .thenReturn(Optional.of(event("lender", RoleGrantAction.GRANT, RoleGrantSource.ROLE_REQUEST)));

        service.revokeByAdmin(7L, "lender", " Organization closed ");

        ArgumentCaptor<RoleGrantEvent> notified = ArgumentCaptor.forClass(RoleGrantEvent.class);
        var order = inOrder(events, notices, keycloak);
        order.verify(events).save(any());
        order.verify(notices).recordRoleRevoked(notified.capture(), eq(user));
        order.verify(keycloak).logoutUserSessions("kc-7");
        assertThat(notified.getValue().getAction()).isEqualTo(RoleGrantAction.REVOKE);
        assertThat(notified.getValue().getReason()).isEqualTo("Organization closed");
        assertThat(notified.getValue().getSource()).isEqualTo(RoleGrantSource.ADMIN_REVOCATION);
    }

    @Test
    @DisplayName("A grant writes no notice")
    void grantWritesNoNotice() {
        service.grant(user, "lender", RoleGrantSource.ROLE_REQUEST, 50L, "ok", 1L);

        verifyNoInteractions(notices);
    }

    @Test
    @DisplayName("Current roles: a managed role held only in Keycloak is KEYCLOAK; admin and default roles left out")
    void currentRolesHeldOnlyInKeycloak() {
        when(keycloak.realmRoles("kc-7")).thenReturn(Set.of("lender", "admin", "offline_access", "uma_authorization",
            "default-roles-geozentra"));
        when(events.findByUserIdOrderByIdDesc(7L)).thenReturn(List.of());

        assertThat(service.currentRoles(7L))
            .containsExactly(new HeldRoleDTO("lender", HeldRoleDTO.KEYCLOAK, null, null, null, null, null));
        verify(users, never()).findAllById(any());
    }

    @Test
    @DisplayName("Current roles: a recorded grant is shown with its source; a revocation then a Keycloak assignment is "
        + "KEYCLOAK; a granted role missing in Keycloak is not listed")
    void currentRolesWithGrantRecords() {
        Instant grantedAt = Instant.parse("2026-11-25T10:00:00Z");
        RoleGrantEvent investorGrant = event("investor", RoleGrantAction.GRANT, RoleGrantSource.ROLE_REQUEST);
        investorGrant.setSourceId(50L);
        investorGrant.setReason("NMLS checked");
        investorGrant.setDecidedByUserId(1L);
        investorGrant.setCreatedAt(grantedAt);
        RoleGrantEvent lenderRevoke = event("lender", RoleGrantAction.REVOKE, RoleGrantSource.ADMIN_REVOCATION);
        RoleGrantEvent lenderGrant = event("lender", RoleGrantAction.GRANT, RoleGrantSource.SELF_SERVICE);
        RoleGrantEvent realtorGrant = event("realtor", RoleGrantAction.GRANT, RoleGrantSource.REALTOR_LICENSE);
        when(keycloak.realmRoles("kc-7")).thenReturn(Set.of("lender", "investor"));
        when(events.findByUserIdOrderByIdDesc(7L))
            .thenReturn(List.of(lenderRevoke, investorGrant, realtorGrant, lenderGrant));
        when(users.findAllById(Set.of(1L))).thenReturn(List.of(admin));

        assertThat(service.currentRoles(7L)).containsExactly(
            new HeldRoleDTO("investor", "ROLE_REQUEST", 50L, "NMLS checked", 1L, "admin@test.invalid", grantedAt),
            new HeldRoleDTO("lender", HeldRoleDTO.KEYCLOAK, null, null, null, null, null));
    }

    @Test
    @DisplayName("Current roles name the admin who approved each grant by e-mail, read in one query; a self-service "
        + "grant and an admin without e-mail have none")
    void currentRolesNameApproversByEmail() {
        User otherAdmin = new User();
        otherAdmin.setId(2L);
        RoleGrantEvent investorGrant = event("investor", RoleGrantAction.GRANT, RoleGrantSource.ROLE_REQUEST);
        investorGrant.setDecidedByUserId(1L);
        RoleGrantEvent lenderGrant = event("lender", RoleGrantAction.GRANT, RoleGrantSource.SELF_SERVICE);
        RoleGrantEvent realtorGrant = event("realtor", RoleGrantAction.GRANT, RoleGrantSource.REALTOR_LICENSE);
        realtorGrant.setDecidedByUserId(2L);
        when(keycloak.realmRoles("kc-7")).thenReturn(Set.of("investor", "lender", "realtor"));
        when(events.findByUserIdOrderByIdDesc(7L)).thenReturn(List.of(realtorGrant, lenderGrant, investorGrant));
        when(users.findAllById(any())).thenReturn(List.of(admin, otherAdmin));

        List<HeldRoleDTO> held = service.currentRoles(7L);

        verify(users).findAllById(Set.of(1L, 2L));
        assertThat(held).extracting(HeldRoleDTO::role, HeldRoleDTO::grantedByUserId, HeldRoleDTO::grantedByEmail)
            .containsExactly(
                tuple("investor", 1L, "admin@test.invalid"),
                tuple("lender", null, null),
                tuple("realtor", 2L, null));
    }

    @Test
    @DisplayName("Current roles: an unknown user is 404 without calling Keycloak; a Keycloak failure is passed on")
    void currentRolesErrors() {
        when(users.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.currentRoles(99L))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        verifyNoInteractions(keycloak);

        when(keycloak.realmRoles("kc-7")).thenThrow(KeycloakRoleException.unavailable("down"));
        assertThatThrownBy(() -> service.currentRoles(7L))
            .isInstanceOfSatisfying(KeycloakRoleException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    private static RoleGrantEvent event(String role, RoleGrantAction action, RoleGrantSource source) {
        RoleGrantEvent event = new RoleGrantEvent();
        event.setUserId(7L);
        event.setRole(role);
        event.setAction(action);
        event.setSource(source);
        return event;
    }

    @Test
    @DisplayName("Revocation refuses admin and unknown roles (400), a missing reason (400) and unknown users (404)")
    void revocationValidation() {
        assertThatThrownBy(() -> service.revokeByAdmin(7L, "admin", "x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.revokeByAdmin(7L, "lender", " ")).isInstanceOf(IllegalArgumentException.class);
        when(users.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.revokeByAdmin(99L, "lender", "x"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("Expiry run revokes each candidate on its own; one Keycloak failure does not stop the others")
    void expiryRun() {
        User other = new User();
        other.setId(8L);
        other.setKeycloakUserId("kc-8");
        when(users.findById(8L)).thenReturn(Optional.of(other));
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        when(events.findRealtorGrantsWithoutValidLicense(today)).thenReturn(List.of(7L, 8L));
        doThrow(KeycloakRoleException.unavailable("down")).when(keycloak).revokeRealmRole("kc-8", "realtor");

        RealtorLicenseExpiryRunDTO run = service.revokeExpiredRealtorGrants();

        assertThat(run).isEqualTo(new RealtorLicenseExpiryRunDTO(today, 2, 1, 1));
        ArgumentCaptor<RoleGrantEvent> saved = ArgumentCaptor.forClass(RoleGrantEvent.class);
        verify(events).save(saved.capture());
        assertThat(saved.getValue().getUserId()).isEqualTo(7L);
        assertThat(saved.getValue().getSource()).isEqualTo(RoleGrantSource.LICENSE_EXPIRY);
        assertThat(saved.getValue().getDecidedByUserId()).isNull();
        assertThat(saved.getValue().getReason()).contains(today.toString());
        verify(keycloak).logoutUserSessions("kc-7");
        verify(keycloak, never()).logoutUserSessions("kc-8");
        // the realtor whose role was removed is told why; the one whose removal failed is not
        verify(notices).recordRoleRevoked(saved.getValue(), user);
        verify(notices).recordRoleRevoked(any(), any());
    }

    @Test
    @DisplayName("Expiry run: a user whose sessions could not be ended still counts as revoked")
    void expiryRunCountsRevokedWhenLogoutFails() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        when(events.findRealtorGrantsWithoutValidLicense(today)).thenReturn(List.of(7L));
        doThrow(KeycloakRoleException.unavailable("down")).when(keycloak).logoutUserSessions("kc-7");

        RealtorLicenseExpiryRunDTO run = service.revokeExpiredRealtorGrants();

        assertThat(run).isEqualTo(new RealtorLicenseExpiryRunDTO(today, 1, 1, 0));
        verify(keycloak).revokeRealmRole("kc-7", "realtor");
        verify(events).save(any());
    }
}

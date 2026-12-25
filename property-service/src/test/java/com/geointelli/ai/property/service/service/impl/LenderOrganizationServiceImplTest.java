package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import com.geointelli.ai.property.service.dto.LenderMemberDTO;
import com.geointelli.ai.property.service.dto.LenderOrganizationDTO;
import com.geointelli.ai.property.service.entity.LenderOrganization;
import com.geointelli.ai.property.service.entity.LenderOrganizationMember;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.exception.KeycloakRoleException;
import com.geointelli.ai.property.service.repository.LenderOrganizationMemberRepository;
import com.geointelli.ai.property.service.repository.LenderOrganizationRepository;
import com.geointelli.ai.property.service.repository.UserRepository;
import com.geointelli.ai.property.service.service.KeycloakRoleService;

/** Who may join a lender organization (only accounts that can use the lender routes) and how the team is listed. */
class LenderOrganizationServiceImplTest {
    private static final String NOT_A_LENDER = "This account is not a lender account.";

    private final LenderOrganizationRepository organizations = mock(LenderOrganizationRepository.class);
    private final LenderOrganizationMemberRepository members = mock(LenderOrganizationMemberRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final KeycloakRoleService keycloak = mock(KeycloakRoleService.class);
    private final LenderOrganizationServiceImpl service =
        new LenderOrganizationServiceImpl(organizations, members, users, keycloak);

    @BeforeEach
    void organization() {
        LenderOrganization organization = new LenderOrganization();
        organization.setId(3L);
        organization.setOwnerUserId(7L);
        when(organizations.findById(3L)).thenReturn(Optional.of(organization));
        when(organizations.lockById(3L)).thenReturn(Optional.of(organization));
    }

    private static User user(Long id, String keycloakUserId, String email, String firstName, String lastName) {
        User user = new User();
        user.setId(id);
        user.setKeycloakUserId(keycloakUserId);
        user.setEmail(email);
        user.setFirstName(firstName);
        user.setLastName(lastName);
        return user;
    }

    private void candidate(String keycloakUserId) {
        when(users.findById(95L))
            .thenReturn(Optional.of(user(95L, keycloakUserId, "investor@example.com", "Ivan", "Vest")));
    }

    private void refused(Long userId, HttpStatus status, String reason) {
        assertThatThrownBy(() -> service.addMember(7L, 3L, userId))
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> {
                assertThat(error.getStatusCode()).isEqualTo(status);
                assertThat(error.getReason()).isEqualTo(reason);
            });
        verify(members, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("A lender account is added; Keycloak is asked before the organization is locked")
    void lenderIsAdded() {
        candidate("kc-95");
        when(keycloak.realmRoles("kc-95")).thenReturn(Set.of("lender", "default-roles-geozentra"));

        service.addMember(7L, 3L, 95L);

        ArgumentCaptor<LenderOrganizationMember> saved = ArgumentCaptor.forClass(LenderOrganizationMember.class);
        verify(members).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getOrganizationId()).isEqualTo(3L);
        assertThat(saved.getValue().getUserId()).isEqualTo(95L);
        InOrder order = inOrder(keycloak, organizations, members);
        order.verify(keycloak).realmRoles("kc-95");
        order.verify(organizations).lockById(3L);
        order.verify(members).saveAndFlush(any());
    }

    @Test
    @DisplayName("An admin account is added too: the lender routes let admins in")
    void adminIsAdded() {
        candidate("kc-95");
        when(keycloak.realmRoles("kc-95")).thenReturn(Set.of("admin"));

        service.addMember(7L, 3L, 95L);

        verify(members).saveAndFlush(any());
    }

    @Test
    @DisplayName("An investor who is not a lender is refused with 409 and nothing is stored")
    void investorIsRefused() {
        candidate("kc-95");
        when(keycloak.realmRoles("kc-95")).thenReturn(Set.of("investor", "default-roles-geozentra", "offline_access"));

        refused(95L, HttpStatus.CONFLICT, NOT_A_LENDER);
        verify(organizations, never()).lockById(any());
    }

    @Test
    @DisplayName("An account without a Keycloak id is refused with 409 without asking Keycloak")
    void accountWithoutKeycloakIdIsRefused() {
        candidate("  ");

        refused(95L, HttpStatus.CONFLICT, NOT_A_LENDER);
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("An account deleted in Keycloak is refused with 409 like any account that is not a lender")
    void accountDeletedInKeycloakIsRefused() {
        candidate("kc-95");
        when(keycloak.realmRoles("kc-95"))
            .thenThrow(new KeycloakRoleException(HttpStatus.CONFLICT, "The user no longer exists in Keycloak"));

        refused(95L, HttpStatus.CONFLICT, NOT_A_LENDER);
    }

    @Test
    @DisplayName("Keycloak unreachable or role management off: 503, nobody added, no configuration detail shown")
    void keycloakDownIs503() {
        candidate("kc-95");
        when(keycloak.realmRoles("kc-95"))
            .thenThrow(KeycloakRoleException.unavailable("Keycloak could not be reached; the user's roles are unknown"))
            .thenThrow(KeycloakRoleException.unavailable(
                "Keycloak role management is not enabled (keycloak.role-admin.enabled); nothing was changed"));
        String reason = "The account's lender role cannot be checked right now; nobody was added. Try again later.";

        refused(95L, HttpStatus.SERVICE_UNAVAILABLE, reason);
        refused(95L, HttpStatus.SERVICE_UNAVAILABLE, reason);
        verify(organizations, never()).lockById(any());
    }

    @Test
    @DisplayName("The owner and an existing member are a no-op (204) without asking Keycloak")
    void ownerAndExistingMemberAreNoOps() {
        when(users.findById(7L)).thenReturn(Optional.of(user(7L, "kc-7", "owner@bank.example", "Olga", "Owner")));
        candidate("kc-95");
        when(members.existsByOrganizationIdAndUserId(3L, 95L)).thenReturn(true);

        service.addMember(7L, 3L, 7L);
        service.addMember(7L, 3L, 95L);

        verifyNoInteractions(keycloak);
        verify(members, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("A membership stored while Keycloak was asked is found under the lock and not stored twice")
    void concurrentGrantIsNotDuplicated() {
        candidate("kc-95");
        when(keycloak.realmRoles("kc-95")).thenReturn(Set.of("lender"));
        when(members.existsByOrganizationIdAndUserId(3L, 95L)).thenReturn(false, true);

        service.addMember(7L, 3L, 95L);

        verify(members, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("Unknown account 404, invalid id 400, member who is not the owner 403: Keycloak is never asked")
    void earlierChecksComeFirst() {
        when(users.findById(404L)).thenReturn(Optional.empty());
        when(members.existsByOrganizationIdAndUserId(3L, 8L)).thenReturn(true);

        refused(404L, HttpStatus.NOT_FOUND, "User not found");
        assertThatThrownBy(() -> service.addMember(7L, 3L, 0L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.addMember(8L, 3L, 95L))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.addMember(99L, 3L, 95L))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        verify(keycloak, never()).realmRoles(anyString());
        verify(users, never()).findById(95L);
    }

    @Test
    @DisplayName("Members list: the owner first, then the members by id, with email and names, read in one query")
    void membersListNamesEveryone() {
        LenderOrganizationMember colleague = new LenderOrganizationMember();
        colleague.setUserId(8L);
        LenderOrganizationMember noName = new LenderOrganizationMember();
        noName.setUserId(95L);
        when(members.findByOrganizationIdOrderByUserId(3L)).thenReturn(List.of(colleague, noName));
        when(members.existsByOrganizationIdAndUserId(3L, 8L)).thenReturn(true);
        when(users.findAllById(List.of(7L, 8L, 95L))).thenReturn(List.of(
            user(95L, "kc-95", null, null, null),
            user(8L, "kc-8", "colleague@bank.example", "Cleo", "Banks"),
            user(7L, "kc-7", "owner@bank.example", "Olga", "Owner")));

        List<LenderMemberDTO> team = service.members(8L, 3L);

        assertThat(team).containsExactly(
            new LenderMemberDTO(7L, "owner@bank.example", "Olga", "Owner", true),
            new LenderMemberDTO(8L, "colleague@bank.example", "Cleo", "Banks", false),
            new LenderMemberDTO(95L, null, null, null, false));
        verify(users).findAllById(List.of(7L, 8L, 95L));
        verifyNoMoreInteractions(users);
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("A team without members lists the owner alone")
    void ownerAlone() {
        when(members.findByOrganizationIdOrderByUserId(3L)).thenReturn(List.of());
        when(users.findAllById(List.of(7L)))
            .thenReturn(List.of(user(7L, "kc-7", "owner@bank.example", "Olga", "Owner")));

        assertThat(service.members(7L, 3L))
            .containsExactly(new LenderMemberDTO(7L, "owner@bank.example", "Olga", "Owner", true));
    }

    @Test
    @DisplayName("SCRUM-241: a granted lender without an organization gets the one named in the request, owned by them")
    void grantedLenderGetsTheNamedOrganization() {
        when(organizations.existsByOwnerUserId(96L)).thenReturn(false);
        when(organizations.saveAndFlush(any())).thenAnswer(call -> {
            LenderOrganization organization = call.getArgument(0);
            organization.setId(12L);
            return organization;
        });

        var created = service.createForGrantedLender(96L, "  Sunshine Lending ");

        assertThat(created).contains(new LenderOrganizationDTO(12L, "Sunshine Lending", 96L));
        ArgumentCaptor<LenderOrganization> saved = ArgumentCaptor.forClass(LenderOrganization.class);
        verify(organizations).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getName()).isEqualTo("Sunshine Lending");
        assertThat(saved.getValue().getOwnerUserId()).isEqualTo(96L);
    }

    @Test
    @DisplayName("SCRUM-241: nothing is created when the lender already owns an organization")
    void ownerKeepsTheirOrganization() {
        when(organizations.existsByOwnerUserId(7L)).thenReturn(true);

        assertThat(service.createForGrantedLender(7L, "Second Bank")).isEmpty();
        verify(organizations, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("SCRUM-241: a request without a name creates nothing and reads nothing")
    void noNameNoOrganization() {
        assertThat(service.createForGrantedLender(96L, null)).isEmpty();
        assertThat(service.createForGrantedLender(96L, "   ")).isEmpty();
        verifyNoInteractions(organizations);
    }
}

package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.repository.UserRepository;
import com.geointelli.ai.property.service.service.UserService;

/** Resolving the account of the bearer token, which nearly every signed-in request does first. */
class CurrentUserServiceImplTest {

    private final UserService users = mock(UserService.class);
    private final UserRepository userRepository = mock(UserRepository.class);
    private final CurrentUserServiceImpl current = new CurrentUserServiceImpl(users, userRepository);

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private static Jwt signedInAs(String subject) {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "RS256").subject(subject)
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        return jwt;
    }

    private static User account(long id, String keycloakId) {
        User user = new User();
        user.setId(id);
        user.setKeycloakUserId(keycloakId);
        return user;
    }

    @Test
    @DisplayName("An existing account is read with one lookup and is not provisioned again")
    void existingAccountIsReadOnce() {
        signedInAs("kc-existing");
        User existing = account(93L, "kc-existing");
        when(userRepository.findByKeycloakUserId("kc-existing")).thenReturn(Optional.of(existing));

        assertThat(current.getCurrentUserEntity()).isSameAs(existing);

        verify(userRepository, times(1)).findByKeycloakUserId("kc-existing");
        verifyNoInteractions(users);
    }

    @Test
    @DisplayName("The first request of a new account provisions it, then returns the stored row")
    void newAccountIsProvisionedThenRead() {
        Jwt jwt = signedInAs("kc-new");
        User created = account(120L, "kc-new");
        when(userRepository.findByKeycloakUserId("kc-new")).thenReturn(Optional.empty(), Optional.of(created));

        assertThat(current.getCurrentUserEntity()).isSameAs(created);

        InOrder order = inOrder(userRepository, users);
        order.verify(userRepository).findByKeycloakUserId("kc-new");
        order.verify(users).getOrCreateUser(jwt);
        order.verify(userRepository).findByKeycloakUserId("kc-new");
        order.verifyNoMoreInteractions();
    }

    @Test
    @DisplayName("An account still missing after provisioning is a server error, not a silent empty user")
    void accountMissingAfterProvisioningFails() {
        signedInAs("kc-lost");
        when(userRepository.findByKeycloakUserId("kc-lost")).thenReturn(Optional.empty());

        assertThatThrownBy(current::getCurrentUserEntity).isInstanceOf(IllegalStateException.class)
                .hasMessage("User provisioning failed");
    }
}

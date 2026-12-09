package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import com.geointelli.ai.property.service.dto.UserDTO;
import com.geointelli.ai.property.service.mapper.FavoriteMapper;
import com.geointelli.ai.property.service.repository.FavoriteRepository;
import com.geointelli.ai.property.service.repository.PropertyRepository;
import com.geointelli.ai.property.service.repository.UserRepository;
import com.geointelli.ai.property.service.service.UserService;

/**
 * SCRUM-212: the favorite flag of a guest, with the real {@link CurrentUserServiceImpl} so an account creation would
 * show as a call to {@link UserService#getOrCreateUser}.
 */
class FavoriteServiceImplTest {

    private final FavoriteRepository favorites = mock(FavoriteRepository.class);
    private final PropertyRepository properties = mock(PropertyRepository.class);
    private final UserService users = mock(UserService.class);
    private final UserRepository userRepository = mock(UserRepository.class);
    private final FavoriteServiceImpl service = new FavoriteServiceImpl(favorites, properties,
            mock(FavoriteMapper.class), new CurrentUserServiceImpl(users, userRepository));

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private static void signedInAs(String subject) {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "RS256").subject(subject)
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
    }

    private static void guestOnAPermittedRoute() {
        SecurityContextHolder.getContext().setAuthentication(new AnonymousAuthenticationToken("key", "anonymousUser",
                AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));
    }

    @Test
    @DisplayName("A guest (Spring's anonymous token, or no authentication) is not favoriting: false, no account "
            + "resolved or created, no favorite read")
    void whenGuest_thenFalseAndNothingCreated() {
        guestOnAPermittedRoute();
        assertThat(service.isFavorite(7L)).isFalse();

        SecurityContextHolder.clearContext();
        assertThat(service.isFavorite(7L)).isFalse();

        verifyNoInteractions(users, userRepository, favorites);
    }

    @Test
    @DisplayName("A signed-in caller keeps the stored per-user answer")
    void whenSignedIn_thenStoredAnswer() {
        signedInAs("kc-1");
        UserDTO user = new UserDTO();
        user.setId(41L);
        when(users.getOrCreateUser(any())).thenReturn(user);
        when(favorites.existsByUserIdAndPropertyId(41L, 7L)).thenReturn(true);
        when(favorites.existsByUserIdAndPropertyId(41L, 8L)).thenReturn(false);

        assertThat(service.isFavorite(7L)).isTrue();
        assertThat(service.isFavorite(8L)).isFalse();
    }

    @Test
    @DisplayName("A guest cannot add, remove or list favorites: 401 before anything is read or written")
    void whenGuestWrites_thenUnauthorized() {
        guestOnAPermittedRoute();

        assertThatThrownBy(() -> service.addFavorite(7L)).isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.UNAUTHORIZED));
        assertThatThrownBy(() -> service.removeFavorite(7L)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(service::getMyFavorites).isInstanceOf(ResponseStatusException.class);

        verifyNoInteractions(users, userRepository, favorites, properties);
    }

    @Test
    @DisplayName("isSignedIn: true only for a JWT with a subject; it never resolves the account")
    void isSignedIn() {
        CurrentUserServiceImpl current = new CurrentUserServiceImpl(users, userRepository);
        assertThat(current.isSignedIn()).isFalse();
        guestOnAPermittedRoute();
        assertThat(current.isSignedIn()).isFalse();
        signedInAs(" ");
        assertThat(current.isSignedIn()).isFalse();
        signedInAs("kc-1");
        assertThat(current.isSignedIn()).isTrue();
        verify(users, never()).getOrCreateUser(any());
        verify(userRepository, never()).findByKeycloakUserId(any());
    }
}

package com.geointelli.ai.property.service.service.impl;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.geointelli.ai.property.service.dto.UserDTO;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.repository.UserRepository;
import com.geointelli.ai.property.service.service.CurrentUserService;
import com.geointelli.ai.property.service.service.UserService;

import lombok.AllArgsConstructor;

@Service
@AllArgsConstructor
public class CurrentUserServiceImpl implements CurrentUserService {
    private final UserService userService;
    private final UserRepository userRepository;

    @Override
    public UserDTO getCurrentUser() {
        Jwt jwt = getCurrentJwt();
        return userService.getOrCreateUser(jwt);
    }

    @Override
    public String getCurrentKeycloakUserId() {
        return getCurrentJwt().getSubject();
    }

    /**
     * Requires an authenticated JWT with a subject before resolving any owned data.
     */
    public Jwt getCurrentJwt() {
        Jwt jwt = findCurrentJwt();
        if (jwt == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "A bearer token is required to identify the current user");
        }
        return jwt;
    }

    @Override
    public boolean isSignedIn() {
        return findCurrentJwt() != null;
    }

    /** The validated JWT with a subject, or null for a guest (no authentication or Spring's anonymous token). */
    private static Jwt findCurrentJwt() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof Jwt jwt)
                || jwt.getSubject() == null || jwt.getSubject().isBlank()) {
            return null;
        }
        return jwt;
    }

    /**
     * The account of the token's subject, read with one lookup. Only the first request of a new account provisions
     * it ({@link UserService#getOrCreateUser}: insert-if-absent, so simultaneous first requests all succeed) and
     * reads it back.
     */
    @Override
    public User getCurrentUserEntity() {
        Jwt jwt = getCurrentJwt();
        String keycloakId = jwt.getSubject();
        return userRepository.findByKeycloakUserId(keycloakId).orElseGet(() -> {
            userService.getOrCreateUser(jwt);
            return userRepository.findByKeycloakUserId(keycloakId)
                    .orElseThrow(() -> new IllegalStateException("User provisioning failed"));
        });
    }

}

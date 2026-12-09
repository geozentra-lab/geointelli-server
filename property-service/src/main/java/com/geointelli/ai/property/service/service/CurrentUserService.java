package com.geointelli.ai.property.service.service;

import com.geointelli.ai.property.service.dto.UserDTO;
import com.geointelli.ai.property.service.entity.User;

public interface CurrentUserService {
    UserDTO getCurrentUser();
    User getCurrentUserEntity();
    String getCurrentKeycloakUserId();

    /**
     * Whether the request carries a validated user token (a JWT with a subject). False for a guest (SCRUM-212):
     * a guest route asks this before {@link #getCurrentUser()}, which would otherwise answer 401 or, for a token,
     * create the account. Reads nothing and creates nothing.
     *
     * @return true for a signed-in caller, false for an anonymous one
     */
    boolean isSignedIn();
}

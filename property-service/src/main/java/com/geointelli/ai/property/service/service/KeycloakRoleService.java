package com.geointelli.ai.property.service.service;

import java.util.List;
import java.util.Set;
import com.geointelli.ai.property.service.config.ApplicationRoles;

/**
 * Grants and revokes the Keycloak realm roles that GeoZentra manages (SCRUM-204). Both operations are idempotent:
 * granting a role the user already has, or revoking one they do not have, succeeds without change. The user keeps
 * the old roles until their access token is refreshed.
 */
public interface KeycloakRoleService {

    /** The only realm roles GeoZentra may grant or revoke; admin is never managed by the application. */
    Set<String> MANAGED_ROLES = Set.of(ApplicationRoles.INVESTOR, ApplicationRoles.REALTOR, ApplicationRoles.LENDER);

    /**
     * Names of the realm roles mapped directly to a Keycloak user, whoever assigned them (GeoZentra or the Keycloak
     * console). Includes roles GeoZentra does not manage, such as admin and the realm's default roles. Roles the user
     * only gets through a group or a composite role are not included; they cannot be revoked here either.
     *
     * @param keycloakUserId Keycloak user id (the JWT subject)
     * @return the role names; empty when no realm role is mapped
     * @throws IllegalArgumentException if the user has no Keycloak id
     * @throws com.geointelli.ai.property.service.exception.KeycloakRoleException 503 when role management is off or
     *         Keycloak refuses or cannot be reached, 409 when the user no longer exists in Keycloak
     */
    Set<String> realmRoles(String keycloakUserId);

    /**
     * Adds a realm role to a Keycloak user.
     *
     * @param keycloakUserId Keycloak user id (the JWT subject)
     * @param role           one of {@link #MANAGED_ROLES}
     * @throws IllegalArgumentException if the role is not managed by GeoZentra
     * @throws com.geointelli.ai.property.service.exception.KeycloakRoleException 503 when role management is off or
     *         Keycloak cannot be reached, 409 when the user no longer exists in Keycloak
     */
    void grantRealmRole(String keycloakUserId, String role);

    /**
     * Removes a realm role from a Keycloak user.
     *
     * @param keycloakUserId Keycloak user id (the JWT subject)
     * @param role           one of {@link #MANAGED_ROLES}
     * @throws IllegalArgumentException if the role is not managed by GeoZentra
     * @throws com.geointelli.ai.property.service.exception.KeycloakRoleException same cases as granting
     */
    void revokeRealmRole(String keycloakUserId, String role);

    /**
     * Ends every Keycloak session of a user, on every device and client: Keycloak then refuses the refresh and offline
     * tokens issued so far, so the user has to sign in again. Access tokens already issued are not affected here (this
     * service checks them by signature): they keep working until they expire. Idempotent: a user without a session
     * succeeds without change.
     *
     * @param keycloakUserId Keycloak user id (the JWT subject)
     * @throws IllegalArgumentException if the id is missing
     * @throws com.geointelli.ai.property.service.exception.KeycloakRoleException 503 when role management is off or
     *         Keycloak refused or cannot be reached, 409 when the user no longer exists in Keycloak
     */
    void logoutUserSessions(String keycloakUserId);

    /**
     * Keycloak IDs of the enabled users the realm role is mapped to directly, for example every admin. Like
     * {@link #realmRoles(String)}, a user who gets the role only through a group or a composite role is not included.
     *
     * @param role realm role name, which GeoZentra does not need to manage (admin is allowed)
     * @return the Keycloak user ids, without repeats; empty when nobody has the role
     * @throws IllegalArgumentException if the role is blank
     * @throws com.geointelli.ai.property.service.exception.KeycloakRoleException 503 when role management is off,
     *         the role does not exist, or Keycloak refuses or cannot be reached
     */
    List<String> usersWithRealmRole(String role);
}

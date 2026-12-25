package com.geointelli.ai.property.service.service;

import java.util.List;
import com.geointelli.ai.property.service.dto.HeldRoleDTO;
import com.geointelli.ai.property.service.dto.RealtorLicenseExpiryRunDTO;
import com.geointelli.ai.property.service.dto.RoleGrantEventDTO;
import com.geointelli.ai.property.service.entity.RoleGrantEvent;
import com.geointelli.ai.property.service.entity.RoleGrantSource;
import com.geointelli.ai.property.service.entity.User;

/**
 * Changes Keycloak realm roles for GeoZentra decisions and records each change (SCRUM-204). Keycloak is called first;
 * the history row is written only when Keycloak accepted the change, so a failure leaves no trace and changes nothing.
 */
public interface RoleGrantService {

    /**
     * Grants a realm role in Keycloak, then records it.
     *
     * @param user            the user receiving the role
     * @param role            investor, realtor or lender
     * @param source          what decided it
     * @param sourceId        id of the deciding record, or null
     * @param reason          why, or null
     * @param decidedByUserId deciding admin, or null for automatic decisions
     * @return the recorded event
     * @throws com.geointelli.ai.property.service.exception.KeycloakRoleException when Keycloak refused or is unreachable
     */
    RoleGrantEvent grant(User user, String role, RoleGrantSource source, Long sourceId, String reason,
                         Long decidedByUserId);

    /**
     * Revokes a realm role in Keycloak, records it, then ends all of the user's Keycloak sessions so their refresh
     * token is refused; an access token issued before keeps working until it expires. Same parameters and failures as
     * {@link #grant}. Ending the sessions comes after the role is removed and recorded: when it fails the revocation
     * still succeeds and the failure is only logged.
     *
     * @return the recorded event
     */
    RoleGrantEvent revoke(User user, String role, RoleGrantSource source, Long sourceId, String reason,
                          Long decidedByUserId);

    /**
     * Grant and revocation history of a user, newest first.
     *
     * @param userId the user
     * @return the events; empty when GeoZentra never changed a role of this user
     * @throws org.springframework.web.server.ResponseStatusException 404 when the user does not exist
     */
    List<RoleGrantEventDTO> history(Long userId);

    /**
     * The roles GeoZentra manages (investor, realtor, lender) that the user holds in Keycloak now, by name. Each comes
     * with the grant GeoZentra recorded for it when the latest record of that role is a grant, or with the source
     * {@link HeldRoleDTO#KEYCLOAK} otherwise (no record, or a revocation followed by an assignment in the Keycloak
     * console). A grant names the admin who approved it by id and account e-mail; the e-mails of all listed grants are
     * read in one query. Other realm roles (admin, the realm's default roles) are left out.
     *
     * @param userId the user
     * @return the held roles; empty when the user holds none of them
     * @throws org.springframework.web.server.ResponseStatusException 404 when the user does not exist
     * @throws com.geointelli.ai.property.service.exception.KeycloakRoleException 503 when role management is off or
     *         Keycloak refuses or cannot be reached, 409 when the user no longer exists in Keycloak
     */
    List<HeldRoleDTO> currentRoles(Long userId);

    /**
     * Revokes a realm role on an admin's decision; the admin is the user behind the bearer token. The newest
     * approved role request of that user and role, if any, becomes REVOKED. A role assigned in the Keycloak console,
     * without a grant record, is revoked and recorded the same way. The user's Keycloak sessions are ended as in
     * {@link #revoke}.
     *
     * @param userId the user losing the role
     * @param role   investor, realtor or lender
     * @param reason why; required
     * @return the recorded event
     * @throws IllegalArgumentException if the role is not managed by GeoZentra or the reason is missing
     * @throws org.springframework.web.server.ResponseStatusException 404 when the user does not exist, 409 when the
     *         user holds the role neither in Keycloak nor by a grant GeoZentra recorded (nothing is changed)
     */
    RoleGrantEventDTO revokeByAdmin(Long userId, String role, String reason);

    /**
     * Revokes the realtor role GeoZentra granted to users who no longer have a verified license valid today (UTC).
     * Each user is handled in its own transaction: one Keycloak failure does not stop the others. Each revoked user's
     * Keycloak sessions are ended as in {@link #revoke}; a user whose sessions could not be ended counts as revoked.
     *
     * @return how many users were checked, revoked and failed
     */
    RealtorLicenseExpiryRunDTO revokeExpiredRealtorGrants();
}

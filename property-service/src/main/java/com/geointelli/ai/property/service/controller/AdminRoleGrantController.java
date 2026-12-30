package com.geointelli.ai.property.service.controller;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.geointelli.ai.property.service.dto.HeldRoleDTO;
import com.geointelli.ai.property.service.dto.RealtorLicenseExpiryRunDTO;
import com.geointelli.ai.property.service.dto.RoleGrantEventDTO;
import com.geointelli.ai.property.service.dto.RoleRevokeRequest;
import com.geointelli.ai.property.service.service.RoleGrantService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * Investor, realtor and lender realm roles of a user: the ones held now, the history of what GeoZentra granted, admin
 * revocation and the realtor license expiry run. Under /api/admin: bearer token with the realm role admin required.
 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Admin role grants", description = "The investor, realtor and lender realm roles a user holds now "
    + "(granted by GeoZentra or assigned in the Keycloak console), the history of grants and revocations done by "
    + "GeoZentra, and revocation. Requires the realm role admin. Keycloak is read or changed first; 503 when it "
    + "refuses or cannot be reached (nothing changed).")
public class AdminRoleGrantController {

    private final RoleGrantService roleGrants;

    @GetMapping("/users/{userId}/roles")
    @Operation(summary = "Roles a user holds now", description = "The investor, realtor and lender realm roles "
        + "mapped to the user in Keycloak now, ordered by role: role, source (ROLE_REQUEST, SELF_SERVICE or "
        + "REALTOR_LICENSE from the grant GeoZentra recorded, or KEYCLOAK when the role was assigned in the Keycloak "
        + "console and GeoZentra has no current grant record) and, for a recorded grant, sourceId, reason, "
        + "grantedByUserId, grantedByEmail and grantedAt. Each listed role can be revoked. admin and the realm's "
        + "default roles are left out; an empty array when the user holds none. 404 unknown user, 409 the user no "
        + "longer exists in Keycloak, 503 role management off, or Keycloak refuses or cannot be reached.")
    public List<HeldRoleDTO> currentRoles(@PathVariable Long userId) {
        return roleGrants.currentRoles(userId);
    }

    @GetMapping("/users/{userId}/role-grants")
    @Operation(summary = "Role grant history of a user", description = "Every grant and revocation GeoZentra did for "
        + "this user, newest first: role, action, source (ROLE_REQUEST, SELF_SERVICE, REALTOR_LICENSE, "
        + "ADMIN_REVOCATION, LICENSE_EXPIRY), reason, deciding admin (id and e-mail) and time. Roles assigned by hand "
        + "in the Keycloak console are not listed (GET /api/admin/users/{userId}/roles lists them). 404 when the "
        + "user is unknown.")
    public List<RoleGrantEventDTO> history(@PathVariable Long userId) {
        return roleGrants.history(userId);
    }

    @PostMapping("/users/{userId}/roles/{role}/revoke")
    @Operation(summary = "Revoke a realm role", description = "role: investor, realtor or lender (admin is never "
        + "managed here). Body: reason (required, max 500). Removes the role in Keycloak, records the revocation, "
        + "marks the user's approved request for that role REVOKED and ends all of the user's Keycloak sessions (every "
        + "device): their refresh token is refused and they have to sign in again. A role assigned in the Keycloak "
        + "console, without a grant record, is revoked and recorded the same way. An access token issued before keeps "
        + "the role until it expires (the realm's access token lifespan). When only ending the sessions fails, the "
        + "revocation still answers 200 with the recorded event and the failure is logged. 400 unknown role or missing "
        + "reason, 404 unknown user, 409 the user holds the role neither in Keycloak nor by a grant GeoZentra recorded "
        + "(nothing changed, no session ended), 503 Keycloak (nothing changed).")
    public RoleGrantEventDTO revoke(@PathVariable Long userId, @PathVariable String role,
                                    @Valid @RequestBody RoleRevokeRequest request) {
        return roleGrants.revokeByAdmin(userId, role, request.reason());
    }

    @PostMapping("/role-grants/realtor-license-expiry")
    @Operation(summary = "Run the realtor license expiry now", description = "Revokes the realtor role GeoZentra "
        + "granted to users who no longer have a verified license valid today (UTC). The same run is scheduled daily "
        + "when role-grants.realtor-license-expiry.enabled is true. Each revoked user's Keycloak sessions are ended, "
        + "as for an admin revocation. Returns the counts; failed revocations are retried by the next run.")
    public RealtorLicenseExpiryRunDTO runRealtorLicenseExpiry() {
        return roleGrants.revokeExpiredRealtorGrants();
    }
}

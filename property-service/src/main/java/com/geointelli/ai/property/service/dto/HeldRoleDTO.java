package com.geointelli.ai.property.service.dto;

import java.time.Instant;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A realm role managed by GeoZentra that a user holds in Keycloak now, and where it came from. Every listed role can
 * be revoked with {@code POST /api/admin/users/{userId}/roles/{role}/revoke}.
 *
 * @param role            investor, realtor or lender
 * @param source          source of the grant GeoZentra recorded for the role, or {@link #KEYCLOAK} when the latest
 *                        record of the role is not a grant (none, or a revocation): the role was assigned in Keycloak
 * @param sourceId        id of the deciding record of that grant (role request or realtor license); null for KEYCLOAK
 * @param reason          reason recorded with that grant; null for KEYCLOAK
 * @param grantedByUserId admin who approved that grant; null for KEYCLOAK and for automatic grants
 * @param grantedByEmail  account e-mail of that admin; null when grantedByUserId is null or the account has none
 * @param grantedAt       when GeoZentra granted the role in Keycloak; null for KEYCLOAK
 */
@Schema(description = "A realm role managed by GeoZentra (investor, realtor or lender) that the user holds in "
    + "Keycloak now, with where it came from")
public record HeldRoleDTO(
    @Schema(description = "Realm role", example = "lender", allowableValues = {"investor", "realtor", "lender"})
    String role,
    @Schema(description = "Where the role came from: the source of the grant GeoZentra recorded for it (ROLE_REQUEST, "
        + "SELF_SERVICE, REALTOR_LICENSE), or KEYCLOAK when GeoZentra has no current grant record for it because it "
        + "was assigned in the Keycloak console. The grant fields below are null for KEYCLOAK.", example = "KEYCLOAK",
        allowableValues = {"ROLE_REQUEST", "SELF_SERVICE", "REALTOR_LICENSE", "KEYCLOAK"})
    String source,
    @Schema(description = "Id of the role request or realtor license that led to the grant; null for KEYCLOAK",
        nullable = true, example = "12")
    Long sourceId,
    @Schema(description = "Reason recorded with the grant; null for KEYCLOAK", nullable = true,
        example = "NMLS license checked")
    String reason,
    @Schema(description = "User id of the admin who approved the grant; null for KEYCLOAK and for automatic grants "
        + "(self-service)", nullable = true, example = "1")
    Long grantedByUserId,
    @Schema(description = "Account e-mail of the admin in grantedByUserId; null when grantedByUserId is null or the "
        + "account has no e-mail", nullable = true, example = "admin@example.test")
    String grantedByEmail,
    @Schema(description = "When GeoZentra granted the role in Keycloak; null for KEYCLOAK", nullable = true,
        example = "2026-11-25T10:00:00Z")
    Instant grantedAt) {

    /** Source of a role GeoZentra has no current grant record for: it was assigned in the Keycloak console. */
    public static final String KEYCLOAK = "KEYCLOAK";
}

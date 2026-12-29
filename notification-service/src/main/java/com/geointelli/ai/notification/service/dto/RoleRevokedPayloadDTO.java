package com.geointelli.ai.notification.service.dto;

import java.time.Instant;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Payload of a ROLE_REVOKED v1 event: the user lost a role. It never carries the revoking admin.
 *
 * @param roleGrantEventId ID of the revocation in property-service's role history
 * @param role             investor, realtor or lender
 * @param reason           the admin's reason, or why the license expiry check removed it
 * @param source           ADMIN_REVOCATION or LICENSE_EXPIRY
 * @param revokedAt        when it was revoked
 * @param recipientEmail   account email of the user; null when it has none (in-app notice only)
 * @param link             the settings page
 */
public record RoleRevokedPayloadDTO(@NotNull @Positive Long roleGrantEventId,
        @NotBlank @Pattern(regexp = "investor|realtor|lender") String role,
        @NotBlank @Size(max = 500) String reason,
        @NotBlank @Pattern(regexp = "[A-Z_]{1,30}") String source,
        @NotNull Instant revokedAt,
        @Email @Size(max = 254) String recipientEmail,
        @NotNull @Valid NotificationLinkDTO link) implements AccountNoticePayloadDTO {

    @Override
    public Long subjectId() {
        return roleGrantEventId;
    }

    @Override
    public Instant changedAt() {
        return revokedAt;
    }
}

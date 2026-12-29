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
 * Payload of a ROLE_REQUEST_PENDING v1 event: a role request waiting for an admin's decision, sent to each admin.
 * In-app only, never emailed.
 *
 * @param roleRequestId    ID of the role request in property-service
 * @param applicantEmail   account email of the applicant; null when it has none
 * @param role             investor or lender
 * @param organizationName organization named in the request; null when none
 * @param requestedAt      when it was requested
 * @param waitingReason    why a self-service role was not granted at once; null otherwise
 * @param link             the role request queue
 */
public record RoleRequestPendingPayloadDTO(@NotNull @Positive Long roleRequestId,
        @Email @Size(max = 254) String applicantEmail,
        @NotBlank @Pattern(regexp = "investor|lender") String role,
        @Size(max = 160) String organizationName,
        @NotNull Instant requestedAt,
        @Size(max = 500) String waitingReason,
        @NotNull @Valid NotificationLinkDTO link) implements AccountNoticePayloadDTO {

    @Override
    public Long subjectId() {
        return roleRequestId;
    }

    @Override
    public Instant changedAt() {
        return requestedAt;
    }
}

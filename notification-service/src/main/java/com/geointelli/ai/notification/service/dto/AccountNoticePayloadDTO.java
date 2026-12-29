package com.geointelli.ai.notification.service.dto;

import java.time.Instant;

/**
 * Payload of an account notice v1: a realtor license submitted or rejected, a role revoked, or a role request waiting
 * for an admin. Each is about one change in property-service, named by {@link #subjectId()}.
 */
public sealed interface AccountNoticePayloadDTO permits RealtorLicenseSubmittedPayloadDTO,
        RealtorLicenseRejectedPayloadDTO, RoleRevokedPayloadDTO, RoleRequestPendingPayloadDTO {

    /** ID of the license submission, role history record or role request the notice is about. */
    Long subjectId();

    /** When the change happened; never after the event's occurredAt. */
    Instant changedAt();

    /** Page the notification opens. */
    NotificationLinkDTO link();

    /** Account email to send the notice to as well, or null for an in-app notice only. */
    default String recipientEmail() {
        return null;
    }
}

package com.geointelli.ai.property.service.dto;

import java.time.Instant;
import java.util.Map;

/**
 * Account notice v1 sent to the notification service: REALTOR_LICENSE_SUBMITTED, REALTOR_LICENSE_REJECTED,
 * ROLE_REVOKED or ROLE_REQUEST_PENDING. Same envelope as the other events on the geozentra.alerts exchange, shared by
 * value, not by a Java dependency; alertRuleId, savedSearchId and propertyId are always null. See
 * docs/account-notifications.md.
 *
 * @param eventId        derived from the change, for example {@code role-revoked:{roleGrantEventId}}; a notice to the
 *                       admins adds {@code :} and the admin's Keycloak ID
 * @param source         always {@code property-service}
 * @param eventVersion   always 1
 * @param eventType      the notice type
 * @param userId         Keycloak ID of the recipient; null in the outbox row of a notice to the admins
 * @param alertRuleId    always null
 * @param savedSearchId  always null
 * @param propertyId     always null
 * @param sourceChangeId the change the notice is about, for example {@code role-request:{roleRequestId}}
 * @param occurredAt     when the change happened
 * @param payload        one of the payload records below
 */
public record AccountNotificationEventDTO(String eventId, String source, int eventVersion, String eventType,
        String userId, Long alertRuleId, Long savedSearchId, Long propertyId, String sourceChangeId,
        Instant occurredAt, Object payload) {

    /**
     * Frontend page the notification opens.
     *
     * @param path  route of the page, for example {@code /admin/realtor-licenses}
     * @param query query parameters of the page, for example {@code status=PENDING_REVIEW}; empty when none
     */
    public record Link(String path, Map<String, String> query) {
    }

    /**
     * A realtor license waiting for review, sent to every admin.
     *
     * @param verificationId    ID of the license submission
     * @param applicantEmail    account email of the applicant; null when it has none
     * @param licenseHolderName name on the license
     * @param licensingState    two-letter code of the state that issued the license
     * @param licenseNumber     license number as submitted
     * @param submittedAt       when it was submitted
     * @param link              the review queue, filtered on pending submissions
     */
    public record LicenseSubmitted(Long verificationId, String applicantEmail, String licenseHolderName,
            String licensingState, String licenseNumber, Instant submittedAt, Link link) {
    }

    /**
     * A rejected realtor license, sent to the applicant. The reviewing admin and the registry used are never sent.
     *
     * @param verificationId  ID of the license submission
     * @param licensingState  two-letter code of the state that issued the license
     * @param licenseNumber   license number as submitted
     * @param decidedAt       when it was rejected
     * @param rejectionReason the reason the admin gave, which the applicant already sees in the app
     * @param recipientEmail  account email of the applicant; null when it has none (in-app notice only)
     * @param link            the settings page, where a new license can be submitted
     */
    public record LicenseRejected(Long verificationId, String licensingState, String licenseNumber,
            Instant decidedAt, String rejectionReason, String recipientEmail, Link link) {
    }

    /**
     * A revoked role, sent to the user who lost it. The revoking admin is never sent.
     *
     * @param roleGrantEventId ID of the revocation in the role history
     * @param role             investor, realtor or lender
     * @param reason           the admin's reason, or why the license expiry check removed it
     * @param source           ADMIN_REVOCATION or LICENSE_EXPIRY
     * @param revokedAt        when it was revoked
     * @param recipientEmail   account email of the user; null when it has none (in-app notice only)
     * @param link             the settings page, which shows the account type
     */
    public record RoleRevoked(Long roleGrantEventId, String role, String reason, String source, Instant revokedAt,
            String recipientEmail, Link link) {
    }

    /**
     * A role request waiting for an admin's decision, sent to every admin.
     *
     * @param roleRequestId    ID of the role request
     * @param applicantEmail   account email of the applicant; null when it has none
     * @param role             investor or lender
     * @param organizationName organization named in the request; null when none
     * @param requestedAt      when it was requested
     * @param waitingReason    why a self-service role was not granted at once; null otherwise
     * @param link             the role request queue, filtered on pending requests for this role
     */
    public record RoleRequestPending(Long roleRequestId, String applicantEmail, String role, String organizationName,
            Instant requestedAt, String waitingReason, Link link) {
    }
}

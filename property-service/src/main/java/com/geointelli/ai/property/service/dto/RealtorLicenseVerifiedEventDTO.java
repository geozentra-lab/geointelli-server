package com.geointelli.ai.property.service.dto;

import java.time.Instant;

/**
 * REALTOR_LICENSE_VERIFIED v1 event sent to the notification service (SCRUM-222). Same envelope as the other events
 * on the geozentra.alerts exchange, shared by value, not by a Java dependency; alertRuleId, savedSearchId and
 * propertyId are always null. See docs/realtor-license-notifications.md.
 *
 * @param eventId        {@code realtor-license-verified:{verificationId}}, the same on every retry
 * @param source         always {@code property-service}
 * @param eventVersion   always 1
 * @param eventType      always {@code REALTOR_LICENSE_VERIFIED}
 * @param userId         Keycloak ID of the applicant, who receives the notification
 * @param alertRuleId    always null
 * @param savedSearchId  always null
 * @param propertyId     always null
 * @param sourceChangeId {@code realtor-license:{verificationId}}
 * @param occurredAt     when the submission was approved
 * @param payload        what the notification and the email show
 */
public record RealtorLicenseVerifiedEventDTO(String eventId, String source, int eventVersion, String eventType,
        String userId, Long alertRuleId, Long savedSearchId, Long propertyId, String sourceChangeId,
        Instant occurredAt, Payload payload) {

    /**
     * Details of the verified license. The reviewing admin, the registry used and any review note are never sent.
     *
     * @param verificationId ID of the license submission
     * @param licensingState two-letter state that issued the license
     * @param licenseNumber  license number as submitted
     * @param decidedAt      when the submission was approved
     * @param recipientEmail email address of the applicant's account; null when the account has none (in-app only)
     */
    public record Payload(Long verificationId, String licensingState, String licenseNumber, Instant decidedAt,
            String recipientEmail) {
    }
}

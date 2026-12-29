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
 * Payload of a REALTOR_LICENSE_REJECTED v1 event: the applicant's license was not verified. It never carries the
 * reviewing admin or the registry used.
 *
 * @param verificationId  ID of the license submission in property-service
 * @param licensingState  two-letter state that issued the license
 * @param licenseNumber   license number as submitted
 * @param decidedAt       when it was rejected
 * @param rejectionReason the reason the admin gave
 * @param recipientEmail  account email of the applicant; null when it has none (in-app notice only)
 * @param link            the settings page, where a new license can be submitted
 */
public record RealtorLicenseRejectedPayloadDTO(@NotNull @Positive Long verificationId,
        @NotBlank @Pattern(regexp = "[A-Z]{2}") String licensingState,
        @NotBlank @Size(max = 40) String licenseNumber,
        @NotNull Instant decidedAt,
        @NotBlank @Size(max = 500) String rejectionReason,
        @Email @Size(max = 254) String recipientEmail,
        @NotNull @Valid NotificationLinkDTO link) implements AccountNoticePayloadDTO {

    @Override
    public Long subjectId() {
        return verificationId;
    }

    @Override
    public Instant changedAt() {
        return decidedAt;
    }
}

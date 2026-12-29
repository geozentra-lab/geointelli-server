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
 * Payload of a REALTOR_LICENSE_SUBMITTED v1 event: a realtor license waiting for review, sent to each admin. In-app
 * only, never emailed.
 *
 * @param verificationId    ID of the license submission in property-service
 * @param applicantEmail    account email of the applicant; null when it has none
 * @param licenseHolderName name on the license
 * @param licensingState    two-letter state that issued the license
 * @param licenseNumber     license number as submitted
 * @param submittedAt       when it was submitted
 * @param link              the review queue
 */
public record RealtorLicenseSubmittedPayloadDTO(@NotNull @Positive Long verificationId,
        @Email @Size(max = 254) String applicantEmail,
        @NotBlank @Size(max = 160) String licenseHolderName,
        @NotBlank @Pattern(regexp = "[A-Z]{2}") String licensingState,
        @NotBlank @Size(max = 40) String licenseNumber,
        @NotNull Instant submittedAt,
        @NotNull @Valid NotificationLinkDTO link) implements AccountNoticePayloadDTO {

    @Override
    public Long subjectId() {
        return verificationId;
    }

    @Override
    public Instant changedAt() {
        return submittedAt;
    }
}

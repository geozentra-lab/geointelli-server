package com.geointelli.ai.notification.service.dto;

import java.time.Instant;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Payload of a REALTOR_LICENSE_VERIFIED v1 event (SCRUM-222): the license an admin verified, and the account email
 * the notice is sent to. It never carries the reviewing admin, the registry used or a review note.
 *
 * @param verificationId ID of the license submission in property-service
 * @param licensingState two-letter state that issued the license
 * @param licenseNumber  license number as submitted
 * @param decidedAt      when the submission was approved
 * @param recipientEmail email of the applicant's account; null when the account has none (in-app notice only)
 */
public record RealtorLicenseVerifiedPayloadDTO(@NotNull @Positive Long verificationId,
        @NotBlank @Pattern(regexp = "[A-Z]{2}") String licensingState,
        @NotBlank @Size(max = 40) String licenseNumber,
        @NotNull Instant decidedAt,
        @Email @Size(max = 254) String recipientEmail) {
}

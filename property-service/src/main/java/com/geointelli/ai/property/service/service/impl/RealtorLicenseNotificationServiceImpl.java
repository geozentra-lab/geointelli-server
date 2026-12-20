package com.geointelli.ai.property.service.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import com.geointelli.ai.property.service.dto.RealtorLicenseVerifiedEventDTO;
import com.geointelli.ai.property.service.entity.RealtorLicenseNotificationOutbox;
import com.geointelli.ai.property.service.entity.RealtorLicenseVerification;
import com.geointelli.ai.property.service.entity.RealtorLicenseVerificationStatus;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.repository.RealtorLicenseNotificationOutboxRepository;
import com.geointelli.ai.property.service.service.RealtorLicenseNotificationService;
import lombok.RequiredArgsConstructor;

/**
 * Writes the REALTOR_LICENSE_VERIFIED event to the outbox (V67) inside the approval transaction: if the approval rolls
 * back, so does the event, and nothing reaches RabbitMQ before the approval is committed. The event ID depends only on
 * the submission, and the outbox allows one row per submission, so an approval can never produce two events.
 */
@Service
@RequiredArgsConstructor
public class RealtorLicenseNotificationServiceImpl implements RealtorLicenseNotificationService {
    static final String EVENT_TYPE = "REALTOR_LICENSE_VERIFIED";
    private static final int MAX_EMAIL_LENGTH = 254;

    private final RealtorLicenseNotificationOutboxRepository outbox;
    private final ObjectMapper json;

    /** {@inheritDoc} */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordVerified(RealtorLicenseVerification verification, User applicant) {
        if (verification.getStatus() != RealtorLicenseVerificationStatus.VERIFIED || verification.getDecidedAt() == null)
            throw new IllegalStateException("Submission " + verification.getId() + " is not verified");
        if (outbox.existsByVerificationId(verification.getId())) return;
        String eventId = "realtor-license-verified:" + verification.getId();
        var payload = new RealtorLicenseVerifiedEventDTO.Payload(verification.getId(),
            verification.getLicensingState(), verification.getLicenseNumber(), verification.getDecidedAt(),
            accountEmail(applicant));
        var event = new RealtorLicenseVerifiedEventDTO(eventId, "property-service", 1, EVENT_TYPE,
            applicant.getKeycloakUserId(), null, null, null, "realtor-license:" + verification.getId(),
            verification.getDecidedAt(), payload);
        RealtorLicenseNotificationOutbox row = new RealtorLicenseNotificationOutbox();
        row.setVerificationId(verification.getId());
        row.setEventId(eventId);
        try {
            row.setEventJson(json.writeValueAsString(event));
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Could not prepare the license notification", error);
        }
        row.setNextAttemptAt(verification.getDecidedAt());
        row.setCreatedAt(verification.getDecidedAt());
        outbox.saveAndFlush(row);
    }

    /**
     * The account email to write to, trimmed, or null when the account has none that can receive mail: the applicant
     * then gets the in-app notification only.
     */
    private static String accountEmail(User applicant) {
        String email = applicant.getEmail() == null ? "" : applicant.getEmail().trim();
        int at = email.indexOf('@');
        if (email.isEmpty() || email.length() > MAX_EMAIL_LENGTH || at <= 0 || at == email.length() - 1
                || email.chars().anyMatch(Character::isWhitespace))
            return null;
        return email;
    }
}

package com.geointelli.ai.property.service.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.geointelli.ai.property.service.dto.AccountNotificationEventDTO;
import com.geointelli.ai.property.service.dto.AccountNotificationEventDTO.Link;
import com.geointelli.ai.property.service.entity.AccountNotificationOutbox;
import com.geointelli.ai.property.service.entity.AccountNotificationOutbox.Audience;
import com.geointelli.ai.property.service.entity.RealtorLicenseVerification;
import com.geointelli.ai.property.service.entity.RealtorLicenseVerificationStatus;
import com.geointelli.ai.property.service.entity.RoleGrantAction;
import com.geointelli.ai.property.service.entity.RoleGrantEvent;
import com.geointelli.ai.property.service.entity.RoleRequest;
import com.geointelli.ai.property.service.entity.RoleRequestStatus;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.repository.AccountNotificationOutboxRepository;
import com.geointelli.ai.property.service.service.AccountNotificationService;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes the account notices to the outbox (V78) inside the transaction of the change. The event ID depends only on
 * the change and is unique in the outbox, so one change never produces two notices. A notice to the admins names no
 * recipient yet: {@link AccountNotificationOutboxServiceImpl} addresses one copy to each admin when publishing it.
 */
@Service
@RequiredArgsConstructor
public class AccountNotificationServiceImpl implements AccountNotificationService {
    static final String LICENSE_SUBMITTED = "REALTOR_LICENSE_SUBMITTED";
    static final String LICENSE_REJECTED = "REALTOR_LICENSE_REJECTED";
    static final String ROLE_REVOKED = "ROLE_REVOKED";
    static final String ROLE_REQUEST_PENDING = "ROLE_REQUEST_PENDING";

    /** The review queue of the admin console, showing the submissions that wait. */
    static final Link LICENSE_QUEUE = new Link("/admin/realtor-licenses", query("status", "PENDING_REVIEW"));
    /** The settings page: account type, and the license form of a realtor. */
    static final Link SETTINGS = new Link("/settings", query());

    private final AccountNotificationOutboxRepository outbox;
    private final ObjectMapper json;

    /** {@inheritDoc} */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordLicenseSubmitted(RealtorLicenseVerification verification, User applicant) {
        if (verification.getStatus() != RealtorLicenseVerificationStatus.PENDING_REVIEW)
            throw new IllegalStateException("Submission " + verification.getId() + " is not pending");
        var payload = new AccountNotificationEventDTO.LicenseSubmitted(verification.getId(),
            RealtorLicenseNotificationServiceImpl.accountEmail(applicant), verification.getLicenseHolderName(),
            verification.getLicensingState(), verification.getLicenseNumber(), verification.getSubmittedAt(),
            LICENSE_QUEUE);
        write("realtor-license-submitted:" + verification.getId(), LICENSE_SUBMITTED, Audience.ADMINS, null,
            "realtor-license:" + verification.getId(), verification.getSubmittedAt(), payload);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordLicenseRejected(RealtorLicenseVerification verification, User applicant) {
        if (verification.getStatus() != RealtorLicenseVerificationStatus.REJECTED
                || verification.getDecidedAt() == null)
            throw new IllegalStateException("Submission " + verification.getId() + " is not rejected");
        var payload = new AccountNotificationEventDTO.LicenseRejected(verification.getId(),
            verification.getLicensingState(), verification.getLicenseNumber(), verification.getDecidedAt(),
            verification.getRejectionReason(), RealtorLicenseNotificationServiceImpl.accountEmail(applicant),
            SETTINGS);
        write("realtor-license-rejected:" + verification.getId(), LICENSE_REJECTED, Audience.USER,
            applicant.getKeycloakUserId(),
            "realtor-license:" + verification.getId(), verification.getDecidedAt(), payload);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordRoleRevoked(RoleGrantEvent revocation, User user) {
        if (revocation.getAction() != RoleGrantAction.REVOKE || revocation.getId() == null)
            throw new IllegalStateException("Role history record " + revocation.getId() + " is not a revocation");
        var payload = new AccountNotificationEventDTO.RoleRevoked(revocation.getId(), revocation.getRole(),
            revocation.getReason(), revocation.getSource().name(), revocation.getCreatedAt(),
            RealtorLicenseNotificationServiceImpl.accountEmail(user), SETTINGS);
        write("role-revoked:" + revocation.getId(), ROLE_REVOKED, Audience.USER, user.getKeycloakUserId(),
            "role-grant-event:" + revocation.getId(), revocation.getCreatedAt(), payload);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordRoleRequestPending(RoleRequest request, User applicant) {
        if (request.getStatus() != RoleRequestStatus.PENDING || request.getId() == null)
            throw new IllegalStateException("Role request " + request.getId() + " is not pending");
        var link = new Link("/admin/role-requests", query("status", "PENDING", "role", request.getRequestedRole()));
        var payload = new AccountNotificationEventDTO.RoleRequestPending(request.getId(),
            RealtorLicenseNotificationServiceImpl.accountEmail(applicant), request.getRequestedRole(),
            request.getOrganizationName(), request.getCreatedAt(), request.getDecisionReason(), link);
        write("role-request-pending:" + request.getId(), ROLE_REQUEST_PENDING, Audience.ADMINS, null,
            "role-request:" + request.getId(), request.getCreatedAt(), payload);
    }

    /**
     * Writes the notice unless the change already has one.
     *
     * @param recipient Keycloak ID of the recipient of a {@link Audience#USER} notice; null for the admins
     */
    private void write(String eventId, String eventType, Audience audience, String recipient, String sourceChangeId,
                       Instant occurredAt, Object payload) {
        if (outbox.existsByEventId(eventId)) return;
        if (occurredAt == null) throw new IllegalStateException("The change of " + eventId + " has no time");
        if ((audience == Audience.USER) == (recipient == null || recipient.isBlank()))
            throw new IllegalStateException("The notice " + eventId + " has no single recipient");
        var event = new AccountNotificationEventDTO(eventId, "property-service", 1, eventType, recipient, null, null,
            null, sourceChangeId, occurredAt, payload);
        AccountNotificationOutbox row = new AccountNotificationOutbox();
        row.setEventId(eventId);
        row.setEventType(eventType);
        row.setAudience(audience);
        row.setRecipientKeycloakId(recipient);
        try {
            row.setEventJson(json.writeValueAsString(event));
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Could not prepare the account notice " + eventId, error);
        }
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        row.setNextAttemptAt(now);
        row.setCreatedAt(now);
        outbox.saveAndFlush(row);
    }

    /** Query parameters in the given order, so the stored JSON reads the same way every time. */
    private static Map<String, String> query(String... keysAndValues) {
        Map<String, String> query = new LinkedHashMap<>();
        for (int index = 0; index + 1 < keysAndValues.length; index += 2)
            query.put(keysAndValues[index], keysAndValues[index + 1]);
        return Collections.unmodifiableMap(query);
    }
}

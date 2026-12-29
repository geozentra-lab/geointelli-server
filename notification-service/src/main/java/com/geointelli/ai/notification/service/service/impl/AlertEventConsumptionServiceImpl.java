package com.geointelli.ai.notification.service.service.impl;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.geointelli.ai.notification.service.dto.AccountNoticePayloadDTO;
import com.geointelli.ai.notification.service.dto.AlertEventEnvelopeDTO;
import com.geointelli.ai.notification.service.dto.DecodedAlertEventDTO;
import com.geointelli.ai.notification.service.dto.RealtorLicenseVerifiedPayloadDTO;
import com.geointelli.ai.notification.service.entity.ConsumedAlertEvent;
import com.geointelli.ai.notification.service.entity.Notification;
import com.geointelli.ai.notification.service.exception.InvalidAlertEventException;
import com.geointelli.ai.notification.service.repository.ConsumedAlertEventRepository;
import com.geointelli.ai.notification.service.repository.NotificationRepository;
import com.geointelli.ai.notification.service.service.AccountNoticeEmailService;
import com.geointelli.ai.notification.service.service.AlertEventConsumptionService;
import com.geointelli.ai.notification.service.service.NotificationPreferenceService;
import com.geointelli.ai.notification.service.repository.EmailQueueRepository;

/**
 * Receipt and notification commit together before listener success allows the
 * RabbitMQ acknowledgement.
 */
@Service
public class AlertEventConsumptionServiceImpl implements AlertEventConsumptionService {
    private final ConsumedAlertEventRepository receipts;
    private final NotificationRepository notifications;
    private final Clock clock;
    private final NotificationPreferenceService preferences;
    private final EmailQueueRepository emailQueue;
    private final AccountNoticeEmailService accountNotices;

    /** Date and time of a verification as shown to the realtor, for example "11 December 2026, 10:15 UTC". */
    private static final DateTimeFormatter VERIFIED_ON =
            DateTimeFormatter.ofPattern("d MMMM yyyy, HH:mm 'UTC'", Locale.ENGLISH).withZone(ZoneOffset.UTC);

    public AlertEventConsumptionServiceImpl(ConsumedAlertEventRepository receipts, NotificationRepository notifications,
            @Qualifier("notificationClock") Clock clock, NotificationPreferenceService preferences,
            EmailQueueRepository emailQueue, AccountNoticeEmailService accountNotices) {
        this.receipts = receipts;
        this.notifications = notifications;
        this.clock = clock;
        this.preferences = preferences;
        this.emailQueue = emailQueue;
        this.accountNotices = accountNotices;
    }

    @Override
    @Transactional
    public boolean consume(DecodedAlertEventDTO decoded) {
        AlertEventEnvelopeDTO event = decoded.envelope();
        Instant receivedAt = clock.instant();
        int claimed = receipts.claim(event.eventId(), event.source(), decoded.fingerprint(), receivedAt);
        if (claimed == 0) {
            ConsumedAlertEvent existing = receipts.findById(event.eventId()).orElseThrow();
            if (!decoded.fingerprint().equals(existing.getFingerprint()))
                throw new InvalidAlertEventException("EVENT_ID_COLLISION");
            return false;
        }
        if (decoded.licensePayload() != null) {
            consumeLicenseVerified(decoded, receivedAt);
            return true;
        }
        if (decoded.accountNotice() != null) {
            consumeAccountNotice(decoded, receivedAt);
            return true;
        }
        var preference = preferences.lockForRecipient(event.userId());
        boolean contact = decoded.contactPayload() != null;
        boolean valuation = decoded.valuationPayload() != null;
        if ((contact ? !preference.isContactRequestEnabled()
                : valuation ? !preference.isValuationChangedEnabled() : !preference.isNewMatchEnabled())
                || (!preference.isInAppEnabled() && !preference.isEmailEnabled()))
            return true;
        Notification notification = new Notification();
        notification.setInAppVisible(preference.isInAppEnabled());
        notification.setEventId(event.eventId());
        notification.setRecipientKeycloakId(event.userId());
        notification.setEventType(event.eventType());
        notification.setAlertRuleId(event.alertRuleId());
        notification.setSavedSearchId(event.savedSearchId());
        notification.setPropertyId(event.propertyId());
        notification.setSourceChangeId(event.sourceChangeId());
        notification.setOccurredAt(event.occurredAt());
        notification.setCreatedAt(receivedAt);
        notification.setPayload(event.payload().toString());
        if (contact) {
            notification.setTitle("New property contact request");
            notification.setMessage(ContactRequestNotificationText.message(event.propertyId(),
                    decoded.contactPayload()));
        } else if (valuation) {
            var payload = decoded.valuationPayload();
            notification.setTitle("Property valuation changed");
            notification.setMessage("The estimated value of property " + event.propertyId() + " "
                    + ("INCREASE".equals(payload.direction()) ? "increased" : "decreased")
                    + " from USD " + payload.oldValuation().value().toPlainString() + " to USD "
                    + payload.newValuation().value().toPlainString() + " ("
                    + payload.changePercent().abs().stripTrailingZeros().toPlainString() + "%). "
                    + "This is a model estimate, not a sale price."
                    + ("limited".equals(payload.newValuation().status()) ? " The new estimate has limited support."
                            : ""));
        } else {
            long count = decoded.payload().newMatchCount();
            notification.setTitle("New matching properties");
            notification.setMessage(count == 1 ? "1 property now matches your saved search."
                    : count + " properties now match your saved search.");
        }
        notifications.saveAndFlush(notification);
        if (preference.isEmailEnabled())
            emailQueue.enqueue(notification.getId(), event.userId(), receivedAt);
        return true;
    }

    /**
     * REALTOR_LICENSE_VERIFIED (SCRUM-222) is an account notice, not an alert: the preference switches do not apply.
     * The notification is always shown in the app, and the email goes at once to the account email of the event,
     * even when the recipient turned email notifications off or set no email address there. Without an account
     * email, only the in-app notification is created.
     */
    private void consumeLicenseVerified(DecodedAlertEventDTO decoded, Instant receivedAt) {
        AlertEventEnvelopeDTO event = decoded.envelope();
        RealtorLicenseVerifiedPayloadDTO payload = decoded.licensePayload();
        // The email delivery and queue rows reference the recipient's preference row, so it must exist
        preferences.lockForRecipient(event.userId());
        String verifiedOn = VERIFIED_ON.format(payload.decidedAt());
        Notification notification = new Notification();
        notification.setInAppVisible(true);
        notification.setEventId(event.eventId());
        notification.setRecipientKeycloakId(event.userId());
        notification.setEventType(event.eventType());
        notification.setSourceChangeId(event.sourceChangeId());
        notification.setOccurredAt(event.occurredAt());
        notification.setCreatedAt(receivedAt);
        notification.setPayload(event.payload().toString());
        notification.setTitle("Your realtor license is verified");
        notification.setMessage("Your " + payload.licensingState() + " realtor license " + payload.licenseNumber()
                + " was verified on " + verifiedOn + ". You can now use the GeoZentra realtor features.");
        notifications.saveAndFlush(notification);
        if (payload.recipientEmail() == null || payload.recipientEmail().isBlank())
            return;
        String body = "Your realtor license is verified.\n\n"
                + "Licensing state: " + payload.licensingState() + "\n"
                + "License number: " + payload.licenseNumber() + "\n"
                + "Verified on: " + verifiedOn + "\n\n"
                + "You can now use the GeoZentra realtor features, such as the realtor dashboard and your clients, "
                + "leads, tasks and transactions. If GeoZentra is open, sign out and sign in again to see them.\n";
        accountNotices.queue(notification, payload.recipientEmail(), "Your GeoZentra realtor license is verified",
                body, receivedAt);
    }

    /**
     * An account notice (a license submitted or rejected, a role revoked, a role request waiting). Like a verified
     * license, the preference switches do not apply: it is always shown in the app. A notice about the recipient's
     * own account (rejected license, revoked role) is also emailed at once to the account email of the event; a notice
     * to an admin is in-app only.
     */
    private void consumeAccountNotice(DecodedAlertEventDTO decoded, Instant receivedAt) {
        AlertEventEnvelopeDTO event = decoded.envelope();
        AccountNoticePayloadDTO notice = decoded.accountNotice();
        AccountNoticeText text = AccountNoticeText.of(notice);
        boolean email = text.emailSubject() != null && notice.recipientEmail() != null
                && !notice.recipientEmail().isBlank();
        if (email)
            // the email delivery and queue rows reference the recipient's preference row, so it must exist
            preferences.lockForRecipient(event.userId());
        Notification notification = new Notification();
        notification.setInAppVisible(true);
        notification.setEventId(event.eventId());
        notification.setRecipientKeycloakId(event.userId());
        notification.setEventType(event.eventType());
        notification.setSourceChangeId(event.sourceChangeId());
        notification.setOccurredAt(event.occurredAt());
        notification.setCreatedAt(receivedAt);
        notification.setPayload(event.payload().toString());
        notification.setTitle(text.title());
        notification.setMessage(text.message());
        notifications.saveAndFlush(notification);
        if (email)
            accountNotices.queue(notification, notice.recipientEmail(), text.emailSubject(), text.emailBody(),
                    receivedAt);
    }
}

package com.geointelli.ai.notification.service.service.impl;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import com.geointelli.ai.notification.service.entity.EmailDelivery;
import com.geointelli.ai.notification.service.entity.Notification;
import com.geointelli.ai.notification.service.repository.EmailDeliveryRepository;
import com.geointelli.ai.notification.service.repository.EmailQueueRepository;
import com.geointelli.ai.notification.service.service.AccountNoticeEmailService;

/**
 * Writes the account notice as a QUEUED delivery with cadence ACCOUNT (V5), linked to its notification through the
 * email queue. {@link EmailDeliveryStateServiceImpl} sends these before the alert emails, without reading the
 * recipient's preferences.
 */
@Service
public class AccountNoticeEmailServiceImpl implements AccountNoticeEmailService {
    private final EmailDeliveryRepository deliveries;
    private final EmailQueueRepository queue;

    public AccountNoticeEmailServiceImpl(EmailDeliveryRepository deliveries, EmailQueueRepository queue) {
        this.deliveries = deliveries;
        this.queue = queue;
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void queue(Notification notification, String recipientEmail, String subject, String body, Instant now) {
        Instant at = now.truncatedTo(ChronoUnit.MICROS);
        EmailDelivery delivery = new EmailDelivery();
        delivery.setRecipientKeycloakId(notification.getRecipientKeycloakId());
        delivery.setRecipientEmail(recipientEmail);
        delivery.setCadence(EmailDeliveryRepository.ACCOUNT_CADENCE);
        delivery.setSubject(subject);
        delivery.setBody(body);
        delivery.setStatus("QUEUED");
        delivery.setAttempts(0);
        delivery.setCreatedAt(at);
        delivery.setNextAttemptAt(at);
        deliveries.saveAndFlush(delivery);
        queue.recordAssigned(notification.getId(), notification.getRecipientKeycloakId(), delivery.getId(), at);
    }
}

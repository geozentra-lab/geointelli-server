package com.geointelli.ai.property.service.service.impl;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.geointelli.ai.property.service.config.RealtorLicenseNotificationProperties;
import com.geointelli.ai.property.service.repository.RealtorLicenseNotificationOutboxRepository;
import com.geointelli.ai.property.service.service.RealtorLicenseEventPublisher;
import com.geointelli.ai.property.service.service.RealtorLicenseNotificationOutboxService;
import lombok.RequiredArgsConstructor;

/**
 * At-least-once delivery: the row stays locked while the broker confirms, and SENT is committed only after the
 * confirm. A crash between the two sends the event again; the notification service ignores a repeated event ID.
 */
@Service
@RequiredArgsConstructor
public class RealtorLicenseNotificationOutboxServiceImpl implements RealtorLicenseNotificationOutboxService {
    private final RealtorLicenseNotificationOutboxRepository outbox;
    private final RealtorLicenseEventPublisher publisher;
    private final RealtorLicenseNotificationProperties settings;

    /** {@inheritDoc} */
    @Override
    @Transactional(timeout = 45)
    public boolean processNext() {
        if (!settings.isPublisherEnabled()) return false;
        var row = outbox.lockNext(Instant.now()).orElse(null);
        if (row == null) return false;
        try {
            publisher.publish(row.getEventId(), row.getEventJson());
            row.setStatus("SENT");
            row.setSentAt(Instant.now().truncatedTo(ChronoUnit.MICROS));
            row.setLastErrorCode(null);
        } catch (Exception failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            row.setAttempts(row.getAttempts() + 1);
            row.setLastErrorCode("BROKER_DELIVERY_FAILED");
            row.setStatus(row.getAttempts() >= settings.getMaxAttempts() ? "FAILED" : "PENDING");
            long delay = Math.min(3600L, settings.getRetryBaseSeconds() * (1L << Math.min(10, row.getAttempts() - 1)));
            row.setNextAttemptAt(Instant.now().plusSeconds(delay).truncatedTo(ChronoUnit.MICROS));
        }
        return true;
    }
}

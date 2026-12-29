package com.geointelli.ai.property.service.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.geointelli.ai.property.service.config.ApplicationRoles;
import com.geointelli.ai.property.service.config.RealtorLicenseNotificationProperties;
import com.geointelli.ai.property.service.entity.AccountNotificationOutbox;
import com.geointelli.ai.property.service.entity.AccountNotificationOutbox.Audience;
import com.geointelli.ai.property.service.exception.KeycloakRoleException;
import com.geointelli.ai.property.service.repository.AccountNotificationOutboxRepository;
import com.geointelli.ai.property.service.service.AccountNotificationOutboxService;
import com.geointelli.ai.property.service.service.KeycloakRoleService;
import com.geointelli.ai.property.service.service.RealtorLicenseEventPublisher;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * At-least-once delivery of the account notices, with the settings, exchange and routing key of the license-verified
 * events. The row stays locked while the broker confirms, and SENT is committed only after every confirm. A crash or
 * a failure part way sends the notice again; the notification service ignores an event ID it already has.
 *
 * <p>A notice to the admins is addressed when it is published: one copy to each enabled Keycloak user with the admin
 * realm role at that moment, with the event ID followed by ':' and the admin's Keycloak ID. When Keycloak cannot say
 * who the admins are, the notice is retried like a broker failure. With no admin at all it is marked SENT, with the
 * code NO_ADMINS, because nobody could read it.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountNotificationOutboxServiceImpl implements AccountNotificationOutboxService {
    /** Longest event ID the notification service accepts. */
    static final int MAX_EVENT_ID_LENGTH = 128;

    private final AccountNotificationOutboxRepository outbox;
    private final RealtorLicenseEventPublisher publisher;
    private final RealtorLicenseNotificationProperties settings;
    private final KeycloakRoleService keycloak;
    private final ObjectMapper json;

    /** {@inheritDoc} */
    @Override
    @Transactional(timeout = 120)
    public boolean processNext() {
        if (!settings.isPublisherEnabled()) return false;
        var row = outbox.lockNext(Instant.now()).orElse(null);
        if (row == null) return false;
        String failure;
        try {
            String note = row.getAudience() == Audience.ADMINS ? publishToAdmins(row) : publishToUser(row);
            row.setStatus("SENT");
            row.setSentAt(Instant.now().truncatedTo(ChronoUnit.MICROS));
            row.setLastErrorCode(note);
            return true;
        } catch (KeycloakRoleException unknownAdmins) {
            failure = "ADMIN_LOOKUP_FAILED";
        } catch (Exception brokerFailure) {
            if (brokerFailure instanceof InterruptedException) Thread.currentThread().interrupt();
            failure = "BROKER_DELIVERY_FAILED";
        }
        row.setAttempts(row.getAttempts() + 1);
        row.setLastErrorCode(failure);
        row.setStatus(row.getAttempts() >= settings.getMaxAttempts() ? "FAILED" : "PENDING");
        long delay = Math.min(3600L, settings.getRetryBaseSeconds() * (1L << Math.min(10, row.getAttempts() - 1)));
        row.setNextAttemptAt(Instant.now().plusSeconds(delay).truncatedTo(ChronoUnit.MICROS));
        return true;
    }

    private String publishToUser(AccountNotificationOutbox row) throws Exception {
        publisher.publish(row.getEventId(), row.getEventType(), row.getEventJson());
        return null;
    }

    /**
     * Sends one copy per admin, each a complete event of its own.
     *
     * @return NO_ADMINS when nobody has the admin role, otherwise null
     */
    private String publishToAdmins(AccountNotificationOutbox row) throws Exception {
        List<String> admins = keycloak.usersWithRealmRole(ApplicationRoles.ADMIN);
        if (admins.isEmpty()) {
            log.warn("Account notice {} not sent: no enabled user has the admin role in Keycloak", row.getEventId());
            return "NO_ADMINS";
        }
        ObjectNode template = (ObjectNode) json.readTree(row.getEventJson());
        for (String admin : admins) {
            String eventId = row.getEventId() + ":" + admin;
            if (eventId.length() > MAX_EVENT_ID_LENGTH) {
                log.warn("Account notice {} not sent to admin {}: the event ID would be too long", row.getEventId(),
                    admin);
                continue;
            }
            ObjectNode copy = template.deepCopy();
            copy.put("eventId", eventId);
            copy.put("userId", admin);
            publisher.publish(eventId, row.getEventType(), json.writeValueAsString(copy));
        }
        return null;
    }
}

package com.geointelli.ai.property.service.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/**
 * One account notice waiting to be sent to the notification service (table account_notification_outbox, V78): a
 * license submitted or rejected, a role revoked, or a role request waiting for an admin. Written in the transaction of
 * the change with its final JSON, then published by
 * {@link com.geointelli.ai.property.service.service.AccountNotificationOutboxService}; retries resend the same JSON, so
 * the notification service recognises a repeat.
 */
@Entity
@Table(name = "account_notification_outbox")
@Getter
@Setter
public class AccountNotificationOutbox {

    /** Who receives the notice. */
    public enum Audience {
        /** One user: {@link #recipientKeycloakId}. */
        USER,
        /** Every enabled admin in Keycloak when the notice is published, each with their own copy. */
        ADMINS
    }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    /** Derived from the change; an ADMINS copy adds ':' and the admin's Keycloak ID. */
    @Column(nullable = false, unique = true, length = 80, updatable = false) private String eventId;
    @Column(nullable = false, length = 40, updatable = false) private String eventType;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10, updatable = false) private Audience audience;
    /** Keycloak ID of the recipient; null for {@link Audience#ADMINS}. */
    @Column(length = 255, updatable = false) private String recipientKeycloakId;
    /** The event; for {@link Audience#ADMINS} its eventId and userId are set per admin when publishing. */
    @Column(nullable = false, columnDefinition = "text", updatable = false) private String eventJson;
    @Column(nullable = false, length = 20) private String status = "PENDING";
    private int attempts;
    @Column(nullable = false) private Instant nextAttemptAt;
    @Column(length = 80) private String lastErrorCode;
    private Instant sentAt;
    @Column(nullable = false, updatable = false) private Instant createdAt;
}

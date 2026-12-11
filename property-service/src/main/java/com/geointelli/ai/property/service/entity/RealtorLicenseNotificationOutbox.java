package com.geointelli.ai.property.service.entity;

import java.time.Instant;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * REALTOR_LICENSE_VERIFIED event of one approved license submission (SCRUM-222, V67). Written in the approval
 * transaction with its final JSON and a stable event ID, then published to RabbitMQ by
 * {@link com.geointelli.ai.property.service.service.RealtorLicenseNotificationOutboxService}; retries resend the same
 * bytes, so the notification service can recognise a repeat.
 */
@Entity
@Table(name = "realtor_license_notification_outbox")
@Getter
@Setter
public class RealtorLicenseNotificationOutbox {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(nullable = false, unique = true, updatable = false) private Long verificationId;
    @Column(nullable = false, unique = true, length = 128, updatable = false) private String eventId;
    @Column(nullable = false, columnDefinition = "text", updatable = false) private String eventJson;
    @Column(nullable = false, length = 20) private String status = "PENDING";
    private int attempts;
    @Column(nullable = false) private Instant nextAttemptAt;
    @Column(length = 80) private String lastErrorCode;
    private Instant sentAt;
    @Column(nullable = false, updatable = false) private Instant createdAt;
}

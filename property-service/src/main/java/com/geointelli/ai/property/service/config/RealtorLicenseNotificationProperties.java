package com.geointelli.ai.property.service.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;

/**
 * Publishing of the license-verified events (SCRUM-222), prefix {@code realtor-license-notifications}. The events are
 * always written to the outbox on approval; this only decides whether this instance sends them to RabbitMQ. Off by
 * default, like the contact requests, and on by default wherever contact requests are published (application.yml).
 */
@Component
@ConfigurationProperties(prefix = "realtor-license-notifications")
@Validated
@Getter
@Setter
public class RealtorLicenseNotificationProperties {
    /** Whether this instance publishes the outbox to RabbitMQ. */
    private boolean publisherEnabled;
    /** Events published per poll at most. */
    @Min(1) @Max(100) private int batchSize = 20;
    /** Failed publications of one event before it is left as FAILED. */
    @Min(1) @Max(100) private int maxAttempts = 10;
    /** Seconds to wait for the broker confirm of one publication. */
    @Min(1) @Max(30) private int confirmTimeoutSeconds = 10;
    /** First retry delay; it doubles after each failure, up to one hour. */
    @Min(1) @Max(3600) private int retryBaseSeconds = 30;
    /** Topic exchange shared with the alert and contact-request events. */
    @NotBlank private String exchange = "geozentra.alerts";
    /** Queue the notification service consumes. */
    @NotBlank private String queue = "geozentra.notifications.alerts";
    /** Routing key of the account notices; the notification service binds it to the same queue. */
    @NotBlank private String routingKey = "accounts.v1";
}

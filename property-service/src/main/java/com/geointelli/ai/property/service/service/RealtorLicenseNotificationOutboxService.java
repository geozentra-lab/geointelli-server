package com.geointelli.ai.property.service.service;

/** Publishes the license-verified events of the outbox to RabbitMQ, one per call (SCRUM-222). */
public interface RealtorLicenseNotificationOutboxService {

    /**
     * Publishes the oldest due event. On success it becomes SENT; on failure it is retried later with the same event
     * ID and bytes, and becomes FAILED after the configured number of attempts.
     *
     * @return true when an event was handled (sent or rescheduled), false when none was due or publishing is off
     */
    boolean processNext();
}

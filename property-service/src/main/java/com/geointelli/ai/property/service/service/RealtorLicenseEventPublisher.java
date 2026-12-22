package com.geointelli.ai.property.service.service;

/** Sends one license-verified event to RabbitMQ (SCRUM-222). */
public interface RealtorLicenseEventPublisher {

    /**
     * Publishes the event as persistent JSON and returns only once the broker confirmed it and routed it to a queue.
     *
     * @param eventId   stable event ID, sent as the message ID
     * @param eventJson the event exactly as written to the outbox
     * @throws Exception when the broker refuses, cannot route or does not confirm the message in time
     */
    void publish(String eventId, String eventJson) throws Exception;
}

package com.geointelli.ai.property.service.service;

/**
 * Sends one account event to RabbitMQ on the account-notice routing key: the license-verified events of
 * realtor_license_notification_outbox and the other account notices of account_notification_outbox.
 */
public interface RealtorLicenseEventPublisher {

    /**
     * Publishes the event as persistent JSON and returns only once the broker confirmed it and routed it to a queue.
     *
     * @param eventId   stable event ID, sent as the message ID
     * @param eventJson the event exactly as written to the outbox
     * @throws Exception when the broker refuses, cannot route or does not confirm the message in time
     */
    void publish(String eventId, String eventJson) throws Exception;

    /**
     * Same as {@link #publish(String, String)} for an event of another type: the type is sent as the message type.
     *
     * @param eventId   stable event ID, sent as the message ID
     * @param eventType event type, for example ROLE_REVOKED
     * @param eventJson the event exactly as it is to be delivered
     * @throws Exception when the broker refuses, cannot route or does not confirm the message in time
     */
    void publish(String eventId, String eventType, String eventJson) throws Exception;
}

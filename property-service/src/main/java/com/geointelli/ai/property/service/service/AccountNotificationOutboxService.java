package com.geointelli.ai.property.service.service;

/** Publishes the account notices of the outbox (V78) to RabbitMQ. */
public interface AccountNotificationOutboxService {

    /**
     * Publishes the oldest due notice: as it is to its user, or one copy to each admin.
     *
     * @return true when a row was processed (sent, or scheduled for a retry); false when publishing is off or nothing
     *         is due
     */
    boolean processNext();
}

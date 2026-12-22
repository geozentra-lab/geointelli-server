package com.geointelli.ai.notification.service.repository;

import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import com.geointelli.ai.notification.service.entity.EmailDelivery;

/**
 * Provider acceptance is durable; expired in-flight attempts are never automatically resent. Account notices
 * (cadence {@value #ACCOUNT_CADENCE}, SCRUM-222) are sent and retried on their own, whatever the recipient's email
 * preferences, so the preference-driven queries below leave them out.
 */
public interface EmailDeliveryRepository extends JpaRepository<EmailDelivery,Long> {
    /** Cadence of the account notices: sent at once, outside the recipient's alert emails and digests. */
    String ACCOUNT_CADENCE = "ACCOUNT";

    /** Oldest alert or digest delivery of the recipient in this status and due; account notices are left out. */
    @Query(value = "SELECT * FROM notification_email_deliveries WHERE recipient_keycloak_id=:recipient "
            + "AND status=:status AND next_attempt_at<=:now AND cadence<>'ACCOUNT' ORDER BY id LIMIT 1",
            nativeQuery = true)
    Optional<EmailDelivery> findFirstByRecipientKeycloakIdAndStatusAndNextAttemptAtLessThanEqualOrderByIdAsc(
        @Param("recipient") String recipientKeycloakId, @Param("status") String status, @Param("now") Instant now);

    /**
     * Locks the oldest account notice that is due (QUEUED, or RETRY after a retryable rejection), skipping rows
     * another instance is sending.
     *
     * @param now current time
     * @return the locked delivery, or empty when none is due
     */
    @Query(value = "SELECT * FROM notification_email_deliveries WHERE cadence='ACCOUNT' "
            + "AND status IN ('QUEUED','RETRY') AND next_attempt_at<=:now "
            + "ORDER BY next_attempt_at,id LIMIT 1 FOR UPDATE SKIP LOCKED", nativeQuery = true)
    Optional<EmailDelivery> lockNextAccountNotice(@Param("now") Instant now);

    @Modifying
    @Query("UPDATE EmailDelivery d SET d.status='UNKNOWN',d.lastErrorCode='WORKER_LEASE_EXPIRED' WHERE d.status='SENDING' AND d.leaseExpiresAt<=:now")
    int recoverExpired(@Param("now") Instant now);

    /** Stops the pending alert retries of a recipient who changed their preferences; account notices are kept. */
    @Modifying
    @Query("UPDATE EmailDelivery d SET d.status='SUPPRESSED',d.lastErrorCode='PREFERENCES_CHANGED' WHERE d.recipientKeycloakId=:recipient AND d.status='RETRY' AND d.cadence<>'ACCOUNT'")
    int suppressRetries(@Param("recipient") String recipient);
}

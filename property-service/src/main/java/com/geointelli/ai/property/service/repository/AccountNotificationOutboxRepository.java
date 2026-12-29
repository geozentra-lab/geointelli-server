package com.geointelli.ai.property.service.repository;

import com.geointelli.ai.property.service.entity.AccountNotificationOutbox;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Outbox of the account notices (V78). SKIP LOCKED lets several instances publish different rows. */
public interface AccountNotificationOutboxRepository extends JpaRepository<AccountNotificationOutbox, Long> {

    /**
     * Whether the notice of this change was already written.
     *
     * @param eventId event ID derived from the change
     * @return true when the notice exists
     */
    boolean existsByEventId(String eventId);

    /**
     * Locks the oldest notice that is due, skipping rows another instance is publishing.
     *
     * @param now current time; rows whose next attempt is later are left for later
     * @return the locked row, or empty when nothing is due
     */
    @Query(value = """
        SELECT * FROM account_notification_outbox
        WHERE status = 'PENDING' AND next_attempt_at <= :now
        ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED
        """, nativeQuery = true)
    Optional<AccountNotificationOutbox> lockNext(@Param("now") Instant now);
}

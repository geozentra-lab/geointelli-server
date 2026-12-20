package com.geointelli.ai.property.service.repository;

import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import com.geointelli.ai.property.service.entity.RealtorLicenseNotificationOutbox;

/** Outbox of the license-verified events (V67). SKIP LOCKED lets several instances publish different rows. */
public interface RealtorLicenseNotificationOutboxRepository
        extends JpaRepository<RealtorLicenseNotificationOutbox, Long> {

    /**
     * Whether the event of this submission was already written.
     *
     * @param verificationId ID of the license submission
     * @return true when the submission already has its event
     */
    boolean existsByVerificationId(Long verificationId);

    /**
     * Locks the oldest event that is due, skipping rows another instance is publishing.
     *
     * @param now current time; rows whose next attempt is later are left for later
     * @return the locked row, or empty when nothing is due
     */
    @Query(value = """
        SELECT * FROM realtor_license_notification_outbox
        WHERE status = 'PENDING' AND next_attempt_at <= :now
        ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED
        """, nativeQuery = true)
    Optional<RealtorLicenseNotificationOutbox> lockNext(@Param("now") Instant now);
}

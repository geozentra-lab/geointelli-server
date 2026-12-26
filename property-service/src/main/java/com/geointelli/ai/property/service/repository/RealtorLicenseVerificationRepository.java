package com.geointelli.ai.property.service.repository;

import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;
import com.geointelli.ai.property.service.entity.RealtorLicenseVerification;
import com.geointelli.ai.property.service.entity.RealtorLicenseVerificationStatus;

/** Realtor license submissions; owner-facing queries always filter by the authenticated user's ID. */
public interface RealtorLicenseVerificationRepository extends JpaRepository<RealtorLicenseVerification, Long> {
    /** Newest submission of the owner, the one whose status the profile shows. */
    Optional<RealtorLicenseVerification> findFirstByUserIdOrderByIdDesc(Long userId);

    /** All submissions of the owner, newest first; rejected rows are kept as history. */
    List<RealtorLicenseVerification> findByUserIdOrderByIdDesc(Long userId);

    /** True when the owner already has a row in one of the given statuses. */
    boolean existsByUserIdAndStatusIn(Long userId, List<RealtorLicenseVerificationStatus> statuses);

    /**
     * True when a new submission of the owner is blocked: a submission is pending, or a verified license is still
     * valid on {@code today} (no expiration date, or expiring today or later). Since SCRUM-204 an expired verified
     * license no longer blocks, so the realtor can submit the renewed one after the realtor role was revoked.
     */
    @Query("""
            SELECT COUNT(v) > 0 FROM RealtorLicenseVerification v
            WHERE v.userId = :userId
              AND (v.status = :pending
                   OR (v.status = :verified
                       AND (v.licenseExpirationDate IS NULL OR v.licenseExpirationDate >= :today)))
            """)
    boolean existsBlockingSubmission(@Param("userId") Long userId,
                                     @Param("pending") RealtorLicenseVerificationStatus pending,
                                     @Param("verified") RealtorLicenseVerificationStatus verified,
                                     @Param("today") java.time.LocalDate today);

    /** Admin listing by status, newest first (SCRUM-199). */
    Page<RealtorLicenseVerification> findByStatusOrderByIdDesc(RealtorLicenseVerificationStatus status, Pageable pageable);

    /** Admin listing of every submission whatever its status, newest first (SCRUM-199). */
    Page<RealtorLicenseVerification> findAllByOrderByIdDesc(Pageable pageable);

    /**
     * Loads one submission and locks its row until the current transaction ends (SELECT ... FOR UPDATE), so two
     * admins deciding the same request at the same time are serialised: the second one sees the row already
     * decided and is refused (SCRUM-199, "a decision only once per pending submission").
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT v FROM RealtorLicenseVerification v WHERE v.id = :id")
    Optional<RealtorLicenseVerification> findByIdForUpdate(@Param("id") Long id);

    /**
     * Verified licenses of these users that are valid on {@code today} (no expiration date, or expiring today or
     * later), for the professionals list (SCRUM-240): one query per page instead of one per realtor.
     *
     * @param userIds  the realtors on the page
     * @param verified {@link RealtorLicenseVerificationStatus#VERIFIED}
     * @param today    the day the license must still be valid on
     * @return the shown values of the matching licenses, in no particular order
     */
    @Query("""
            SELECT new com.geointelli.ai.property.service.repository.ValidRealtorLicense(
                       v.id, v.userId, v.licensingState, v.licenseExpirationDate, v.brokerageName)
            FROM RealtorLicenseVerification v
            WHERE v.userId IN :userIds AND v.status = :verified
              AND (v.licenseExpirationDate IS NULL OR v.licenseExpirationDate >= :today)
            """)
    List<ValidRealtorLicense> findValidLicenses(@Param("userIds") java.util.Collection<Long> userIds,
                                                      @Param("verified") RealtorLicenseVerificationStatus verified,
                                                      @Param("today") java.time.LocalDate today);
}

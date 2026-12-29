package com.geointelli.ai.property.service.service;

import com.geointelli.ai.property.service.entity.RealtorLicenseVerification;
import com.geointelli.ai.property.service.entity.RoleGrantEvent;
import com.geointelli.ai.property.service.entity.RoleRequest;
import com.geointelli.ai.property.service.entity.User;

/**
 * Writes account notices to the outbox (V78) in the caller's transaction: if the change rolls back, so does its
 * notice, and nothing reaches RabbitMQ before the change is committed. Each change gets at most one notice.
 */
public interface AccountNotificationService {

    /**
     * Tells every admin that a realtor license waits for review.
     *
     * @param verification the saved submission, still PENDING_REVIEW
     * @param applicant    the user who submitted it
     * @throws IllegalStateException if the submission is not pending
     */
    void recordLicenseSubmitted(RealtorLicenseVerification verification, User applicant);

    /**
     * Tells the applicant that their license was rejected, with the admin's reason.
     *
     * @param verification the saved submission, REJECTED with its decision time and reason
     * @param applicant    the user who submitted it
     * @throws IllegalStateException if the submission is not rejected
     */
    void recordLicenseRejected(RealtorLicenseVerification verification, User applicant);

    /**
     * Tells the user that a role was taken away, with the reason.
     *
     * @param revocation the saved REVOKE record of the role history
     * @param user       the user who lost the role
     * @throws IllegalStateException if the record is not a revocation
     */
    void recordRoleRevoked(RoleGrantEvent revocation, User user);

    /**
     * Tells every admin that a role request waits for a decision.
     *
     * @param request   the saved request, still PENDING
     * @param applicant the user who asked
     * @throws IllegalStateException if the request is not pending
     */
    void recordRoleRequestPending(RoleRequest request, User applicant);
}

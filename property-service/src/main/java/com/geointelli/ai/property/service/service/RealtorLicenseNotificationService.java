package com.geointelli.ai.property.service.service;

import com.geointelli.ai.property.service.entity.RealtorLicenseVerification;
import com.geointelli.ai.property.service.entity.User;

/**
 * Tells the applicant that their realtor license was verified (SCRUM-222): writes the REALTOR_LICENSE_VERIFIED event
 * of the submission to the outbox, in the caller's transaction. Nothing is sent from here: the event leaves only after
 * the approval commits, and a rolled-back approval leaves no event.
 */
public interface RealtorLicenseNotificationService {

    /**
     * Records the event of a submission that has just become VERIFIED. Every code path that sets a submission to
     * VERIFIED must call this (today only the manual approval does). A submission gets at most one event: a second
     * call for the same submission writes nothing.
     *
     * @param verification the submission, already VERIFIED, with its decision time
     * @param applicant    the account that submitted it; its Keycloak ID receives the notification and its email the
     *                     email
     * @throws IllegalStateException if the submission is not VERIFIED, has no decision time, or the event cannot be
     *                               written as JSON
     */
    void recordVerified(RealtorLicenseVerification verification, User applicant);
}

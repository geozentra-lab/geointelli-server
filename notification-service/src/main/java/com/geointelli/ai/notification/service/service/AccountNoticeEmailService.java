package com.geointelli.ai.notification.service.service;

import java.time.Instant;
import com.geointelli.ai.notification.service.entity.Notification;

/**
 * Emails about the recipient's own account, such as a verified realtor license (SCRUM-222). Unlike alert emails they
 * do not depend on the recipient's email preferences: they go to the given address at once, never in a digest, and
 * the recipient cannot turn them off.
 */
public interface AccountNoticeEmailService {

    /**
     * Queues the email of an account notice in the caller's transaction, so it exists only if the notification is
     * saved. The email worker sends it at its next poll and retries it on a retryable rejection; its result is
     * recorded like any other notification email.
     *
     * @param notification the saved notification the email is about
     * @param recipientEmail address to send to, already validated
     * @param subject        email subject, at most 160 characters
     * @param body           plain-text email body
     * @param now            when the notice was received
     */
    void queue(Notification notification, String recipientEmail, String subject, String body, Instant now);
}
